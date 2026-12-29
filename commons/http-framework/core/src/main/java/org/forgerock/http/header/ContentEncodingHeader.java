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

package org.forgerock.http.header;

import static java.util.Collections.*;
import static org.forgerock.http.header.HeaderUtil.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.ListIterator;

import org.forgerock.http.decoder.ContentDecodingLimits;
import org.forgerock.http.decoder.Decoder;
import org.forgerock.http.protocol.Header;
import org.forgerock.http.protocol.Message;
import org.forgerock.http.protocol.Request;

/**
 * Processes the <strong>{@code Content-Encoding}</strong> message header. For
 * more information, see <a href="http://www.ietf.org/rfc/rfc2616.txt">RFC
 * 2616</a> §14.11.
 */
public class ContentEncodingHeader extends Header {
    /** The name of this header. */
    public static final String NAME = "Content-Encoding";

    /** The content coding, in the order they are applied to the entity. */
    private final List<String> codings;
    private final boolean request;

    /**
     * Constructs a new empty header.
     */
    public ContentEncodingHeader() {
        this(new ArrayList<String>(1));
    }

    /**
     * Constructs a new header with the provided content encodings.
     *
     * @param codings
     *            The content encodings.
     */
    public ContentEncodingHeader(final List<String> codings) {
        this(codings, false);
    }

    private ContentEncodingHeader(List<String> codings, boolean request) {
        this.codings = codings;
        this.request = request;
    }

    /**
     * Constructs a new header, initialized from the specified message.
     *
     * @param message
     *            The message to initialize the header from.
     * @return The parsed header.
     */
    public static ContentEncodingHeader valueOf(final Message message) {
        return new ContentEncodingHeader(parseMultiValuedHeader(message, NAME), message instanceof Request);
    }

    /**
     * Constructs a new header, initialized from the specified string value.
     *
     * @param string
     *            The value to initialize the header from.
     * @return The parsed header.
     */
    public static ContentEncodingHeader valueOf(final String string) {
        return new ContentEncodingHeader(parseMultiValuedHeader(string));
    }

    /**
     * Returns an input stream that decodes the specified input stream, given
     * the content-codings that are specified in the {@code codings} list.
     * The caller must close the returned stream, which also closes {@code in}.
     * If constructing the decoder chain fails after a wrapper has been created,
     * the wrappers and {@code in} are closed. If no wrapper has been created,
     * {@code in} remains the caller's responsibility. Failures during cleanup
     * are suppressed on the original exception.
     * The number of codings and the input and output of each decoder are subject to
     * the limits in {@link ContentDecodingLimits}.
     *
     * @param in
     *            the input stream to decode.
     * @return an input stream that provides the decoded content.
     * @throws IOException
     *             if an I/O exception occurs.
     * @throws UnsupportedEncodingException
     *             if an unsupported content-encoding is specified.
     */
    public InputStream decode(InputStream in) throws IOException {
        if (codings.isEmpty()) {
            return in;
        }
        if (request && codings.size() > 1) {
            throw new IOException("Too many content encodings. Maximum is 1 for requests");
        }
        ContentDecodingLimits.checkLayerCount(codings.size());

        InputStream decoded = in;
        try {
            // decode in the reverse order that encoding was applied
            for (ListIterator<String> i = codings.listIterator(codings.size()); i.hasPrevious();) {
                String name = i.previous();
                Decoder decoder = Decoder.SERVICES.get(name);
                if (decoder == null) {
                    throw new UnsupportedEncodingException(name);
                }
                InputStream encoded = ContentDecodingLimits.limitEncodedStream(decoded, request);
                decoded = ContentDecodingLimits.limitDecodedStream(
                        request ? decoder.decode(encoded) : decoder.decodeResponse(encoded));
                if (request) {
                    decoded = ContentDecodingLimits.limitRequestContent(decoded);
                }
            }
            return decoded;
        } catch (IOException | RuntimeException e) {
            if (decoded != in) {
                try {
                    decoded.close();
                } catch (IOException | RuntimeException closeFailure) {
                    if (closeFailure != e) {
                        e.addSuppressed(closeFailure);
                    }
                }
            }
            throw e;
        }
    }

    /**
     * Returns the list of content codings.
     *
     * @return The list of content codings.
     */
    public List<String> getCodings() {
        return codings;
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public List<String> getValues() {
        // will return null if empty
        final String joined = HeaderUtil.join(codings, ',');
        return joined == null ? Collections.<String>emptyList() : singletonList(joined);
    }

    static class Factory extends HeaderFactory<ContentEncodingHeader> {

        @Override
        public ContentEncodingHeader parse(String value) {
            return valueOf(value);
        }

        @Override
        public ContentEncodingHeader parse(List<String> values) {
            return valueOf(join(values, ','));
        }
    }
}
