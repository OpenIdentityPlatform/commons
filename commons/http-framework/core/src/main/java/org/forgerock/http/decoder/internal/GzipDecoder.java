/*
 * The contents of this file are subject to the terms of the Common Development and
 * Distribution License (the License). You may not use this file except in compliance with the
 * License.
 *
 * You can obtain a copy of the License at legal/CDDLv1.0.txt. See the License for the
 * specific language governing permission and limitations under the License.
 *
 * When distributing Covered Software, include this CDDL Header Notice in each file and include
 * the License file at legal/CDDLv1.0.txt. If applicable, add the following below the CDDL
 * Header, with the fields enclosed by brackets [] replaced by your own identifying
 * information: "Portions Copyright [year] [name of copyright owner]".
 *
 * Copyright 2010–2011 ApexIdentity Inc.
 * Portions Copyright 2011-2015 ForgeRock AS.
 * Portions Copyright 2026 3A Systems, LLC.
 */

package org.forgerock.http.decoder.internal;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipException;

import org.forgerock.http.decoder.ContentDecodingLimits;
import org.forgerock.http.decoder.Decoder;

/**
 * Decodes an entity encoded with <strong>{@code gzip}</strong> encoding. See
 * <a href="https://www.rfc-editor.org/rfc/rfc1952">RFC 1952</a>. At most 16 members are
 * accepted, with up to 8 KiB per header including all optional fields.
 */
public class GzipDecoder implements Decoder {

    private static final int BUFFER_SIZE = 8192;
    private static final int MAX_MEMBERS = 16;
    private static final int MAX_GZIP_PADDING_BYTES = 1024;
    private static final int FHCRC = 2;
    private static final int FEXTRA = 4;
    private static final int FNAME = 8;
    private static final int FCOMMENT = 16;

    @Override
    public String getKey() {
        return "gzip";
    }

    @Override
    public InputStream decode(InputStream in) throws IOException {
        return decode(in, false);
    }

    @Override
    public InputStream decodeResponse(InputStream in) throws IOException {
        return decode(in, true);
    }

    private static InputStream decode(InputStream in, boolean allowPadding) throws IOException {
        // An upstream inflater reports available() == 1 even when its next read would block.
        // Let BufferedInputStream return a short read instead of waiting for another chunk.
        InputStream source = new FilterInputStream(in) {
            @Override
            public int available() {
                return 0;
            }
        };
        PushbackInputStream input = new PushbackInputStream(new BufferedInputStream(source), BUFFER_SIZE);
        // Validate the first header before allocating the native inflater or taking ownership of in.
        readHeader(input);
        return new GzipStream(input, allowPadding);
    }

    // RFC 1952. The JDK gzip reader handles subsequent headers internally, so a limit
    // around its constructor alone would only protect the first member.
    private static void readHeader(InputStream input) throws IOException {
        CRC32 crc = new CRC32();
        DataInputStream header = new DataInputStream(new CheckedInputStream(
                ContentDecodingLimits.limitGzipHeader(input), crc));
        if (header.readUnsignedShort() != 0x1f8b || header.readUnsignedByte() != 8) {
            throw new ZipException("Invalid gzip header");
        }
        int flags = header.readUnsignedByte();
        if ((flags & 0xe0) != 0) {
            throw new ZipException("Reserved gzip flags");
        }
        header.readFully(new byte[6]); // MTIME, XFL and OS
        if ((flags & FEXTRA) != 0) {
            int length = Short.toUnsignedInt(Short.reverseBytes(header.readShort()));
            if (header.skipBytes(length) != length) {
                throw new ZipException("Truncated gzip extra field");
            }
        }
        if ((flags & FNAME) != 0) {
            skipString(header);
        }
        if ((flags & FCOMMENT) != 0) {
            skipString(header);
        }
        if ((flags & FHCRC) != 0) {
            short expected = (short) crc.getValue();
            if (Short.reverseBytes(header.readShort()) != expected) {
                throw new ZipException("Invalid gzip header checksum");
            }
        }
    }

    private static void skipString(DataInputStream header) throws IOException {
        while (header.readUnsignedByte() != 0) {
            // NUL-terminated string within the shared header budget.
        }
    }

    private static final class GzipStream extends InflaterInputStream {
        private final PushbackInputStream input;
        private final boolean allowPadding;
        private final CRC32 crc = new CRC32();
        private int members = 1;
        private IOException failure;
        private boolean done;
        private boolean closed;

        GzipStream(PushbackInputStream input, boolean allowPadding) {
            super(input, new Inflater(true), BUFFER_SIZE);
            this.input = input;
            this.allowPadding = allowPadding;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (closed) {
                throw new IOException("Stream closed");
            }
            if (length == 0) {
                return 0;
            }
            if (failure != null) {
                throw failure;
            }
            try {
                while (!done) {
                    int count = super.read(bytes, offset, length);
                    if (count != -1) {
                        crc.update(bytes, offset, count);
                        return count;
                    }
                    done = !nextMember();
                }
                return -1;
            } catch (IOException e) {
                // A failed trailer or header read may have consumed part of the next member.
                failure = e;
                throw e;
            }
        }

        private boolean nextMember() throws IOException {
            // Restore any trailer and next-member bytes read ahead by the inflater.
            int remaining = inf.getRemaining();
            input.unread(buf, len - remaining, remaining);
            DataInputStream trailer = new DataInputStream(input);
            if (Integer.reverseBytes(trailer.readInt()) != (int) crc.getValue()
                    || Integer.reverseBytes(trailer.readInt()) != (int) inf.getBytesWritten()) {
                throw new ZipException("Invalid gzip trailer");
            }
            int next = input.read();
            if (next == -1) {
                return false;
            }
            if (allowPadding && (next == 0 || next == '\r')) {
                checkTrailingPadding(next);
                return false;
            }
            if (++members > MAX_MEMBERS) {
                throw new ZipException("Too many gzip members");
            }
            input.unread(next);
            readHeader(input);
            inf.reset();
            crc.reset();
            return true;
        }

        // Some servers append NUL padding or a single CRLF after the last gzip member.
        private void checkTrailingPadding(int next) throws IOException {
            if (next == '\r') {
                if (input.read() != '\n') {
                    throw new ZipException("Invalid gzip padding");
                }
                next = input.read();
            } else {
                int paddingBytes = 0;
                while (next == 0) {
                    if (++paddingBytes > MAX_GZIP_PADDING_BYTES) {
                        throw new ZipException("Gzip padding exceeds " + MAX_GZIP_PADDING_BYTES + " bytes");
                    }
                    next = input.read();
                }
            }
            if (next != -1) {
                throw new ZipException("Invalid gzip padding");
            }
        }

        @Override
        public int available() throws IOException {
            if (closed) {
                throw new IOException("Stream closed");
            }
            return done ? 0 : 1;
        }

        @Override
        public void close() throws IOException {
            if (!closed) {
                closed = true;
                try {
                    super.close();
                } finally {
                    inf.end();
                }
            }
        }
    }
}
