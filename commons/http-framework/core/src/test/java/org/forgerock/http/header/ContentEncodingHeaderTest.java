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
 * Copyright 2014-2015 ForgeRock AS.
 * Portions Copyright 2026 3A Systems, LLC.
 */

package org.forgerock.http.header;

import static org.assertj.core.api.Assertions.*;
import static org.forgerock.http.header.ContentEncodingHeader.*;
import static org.forgerock.util.Utils.closeSilently;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.io.UnsupportedEncodingException;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import org.forgerock.http.io.IO;
import org.forgerock.http.protocol.Request;
import org.forgerock.http.protocol.Response;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * This class is unit testing the content encoding class.
 * See <a href="http://www.ietf.org/rfc/rfc2616.txt">RFC 2616</a>
 * §14.11
 * Header field example :
 * <pre>
 * Content-Encoding: gzip
 * </pre>
 */
@SuppressWarnings("javadoc")
public class ContentEncodingHeaderTest {

    private static final String STRING_TO_DECODE = "People have forgotten this truth, the fox said."
            + " But you mustn't forget it. You become responsible forever for what you've tamed.";

    /**
     * See <a href="http://en.wikipedia.org/wiki/HTTP_compression">List of content encoding</a>
     */
    @DataProvider
    private Object[][] contentEncodingHeaders() {
        return new Object[][] {
            { "gzip" },
            { "deflate" },
            { "identity" },
            { "pack200-gzip" },
            { "compress" } };
    }

    @Test(dataProvider = "nullOrEmptyDataProvider", dataProviderClass = StaticProvider.class)
    public void testContentEncodingHeaderAllowsNullOrEmptyString(final String cheader) {
        final ContentEncodingHeader ceh = ContentEncodingHeader.valueOf(cheader);
        assertThat(ceh.getValues()).isNullOrEmpty();
    }

    @Test(dataProvider = "contentEncodingHeaders")
    public void testContentEncodingHeaderFromMessageResponse(final String cheader) throws Exception {
        final Response response = new Response();
        assertThat(response.getHeaders().get(NAME)).isNull();
        response.getHeaders().put(NAME, cheader);

        final ContentEncodingHeader ceh = ContentEncodingHeader.valueOf(response);
        assertThat(ceh.getName()).isEqualTo(NAME);
        assertThat(ceh.getCodings().size()).isEqualTo(1);
        assertThat(ceh.getCodings().get(0)).isEqualTo(cheader);
    }

    @Test(dataProvider = "contentEncodingHeaders")
    public void testContentEncodingHeaderFromMessageRequest(final String cheader) {
        final Request request = new Request();
        assertThat(request.getHeaders().get(NAME)).isNull();
        request.getHeaders().put(NAME, cheader);

        final ContentEncodingHeader ceh = ContentEncodingHeader.valueOf(request);
        assertThat(ceh.getCodings().size()).isEqualTo(1);
        assertThat(ceh.getCodings().get(0)).isEqualTo(cheader);
    }

    @Test
    public void testContentEncodingHeaderFromEmptyMessage() {
        final Response response = new Response();
        assertThat(response.getHeaders().get(NAME)).isNull();

        final ContentEncodingHeader ch = ContentEncodingHeader.valueOf(response);
        assertThat(ch.getCodings()).isEmpty();
        assertThat(ch.getCodings().size()).isEqualTo(0);
    }

    @Test(dataProvider = "contentEncodingHeaders")
    public void testContentEncodingHeaderToMessageRequest(final String cheader) {
        final Request request = new Request();
        assertThat(request.getHeaders().get(NAME)).isNull();
        final ContentEncodingHeader ceh = ContentEncodingHeader.valueOf(cheader);
        request.getHeaders().add(ceh);

        assertThat(request.getHeaders().get(NAME).getValues()).containsOnly(cheader);
    }

    @Test(dataProvider = "nullOrEmptyDataProvider", dataProviderClass = StaticProvider.class)
    public void testContentEncodingHeaderToMessageNullOrEmptyDoesNothing(final String cheader) {
        final Response response = new Response();
        assertThat(response.getHeaders().get(NAME)).isNull();

        final ContentEncodingHeader ceh = ContentEncodingHeader.valueOf(cheader);
        response.getHeaders().add(ceh);

        assertThat(response.getHeaders().get(NAME)).isNull();
    }

    @Test(dataProvider = "nullOrEmptyDataProvider", dataProviderClass = StaticProvider.class)
    public void testDecodeWithNullOrEmptyDecoderHasNoEffectOnInputStream(final String cheader) throws Exception {
        final ContentEncodingHeader ceh = ContentEncodingHeader.valueOf(cheader);
        try (InputStream in = new ByteArrayInputStream(getStringToDecodeToCompressedBytes());
             InputStream out = ceh.decode(in)) {
            // The decode has no effects.
            assertThat(in).isEqualTo(out);
        }
    }

    @Test
    public void testDecodeSucceedEncodingGzipHeader() throws Exception {
        byte[] compressedBytes = getStringToDecodeToCompressedBytes();

        final ContentEncodingHeader ceh = ContentEncodingHeader.valueOf("gzip");
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                ceh.decode(new ByteArrayInputStream(compressedBytes))))) {
            String line;
            while ((line = br.readLine()) != null) {
                assertThat(line).isEqualTo(STRING_TO_DECODE);
            }
        }
    }

    @Test
    public void rejectsTooManyCodingsBeforeReadingTheEntity() throws Exception {
        String property = "org.openidentityplatform.http.maxContentEncodingLayers";
        String previous = System.setProperty(property, "1");
        try (InputStream raw = new ByteArrayInputStream(new byte[0])) {
            assertThatThrownBy(() -> ContentEncodingHeader.valueOf("gzip, deflate").decode(raw))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("Too many content encodings");
        } finally {
            restoreProperty(property, previous);
        }
    }

    @Test
    public void readsAnEntityAtTheDecodedByteLimit() throws Exception {
        String property = "org.openidentityplatform.http.maxDecodedContentBytes";
        String previous = System.setProperty(property, "5");
        try (Request request = new Request()) {
            request.setEntity(gzip(new byte[] { 'h', 'e', 'l', 'l', 'o' }));
            request.getHeaders().put(NAME, "gzip");

            assertThat(request.getEntity().getString()).isEqualTo("hello");
        } finally {
            restoreProperty(property, previous);
        }
    }

    @Test
    public void rejectsAnEntityExceedingTheDecodedByteLimit() throws Exception {
        String property = "org.openidentityplatform.http.maxDecodedContentBytes";
        String previous = System.setProperty(property, "4");
        try (Request request = new Request()) {
            byte[] encoded = gzip(new byte[] { 'h', 'e', 'l', 'l', 'o' });
            request.setEntity(IO.newBranchingInputStream(new ByteArrayInputStream(encoded),
                    () -> IO.newMemoryBuffer(64, 4096)));
            request.getHeaders().put(NAME, "gzip");

            assertThatThrownBy(() -> request.getEntity().getBytes())
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("Decoded content exceeds");
            assertThat(request.getEntity().getRawContentInputStream().readAllBytes()).isEqualTo(encoded);
        } finally {
            restoreProperty(property, previous);
        }
    }

    @Test
    public void rejectsStackedRequestCodingsBeforeReading() throws IOException {
        ReadCountingInputStream body = new ReadCountingInputStream(gzip(deflate(new byte[] { 1 })));
        try (Request request = new Request()) {
            request.setEntity(IO.newBranchingInputStream(body, () -> IO.newMemoryBuffer(64, 4096)));
            request.getHeaders().add(NAME, "deflate");
            request.getHeaders().add(NAME, "gzip");
            assertThatThrownBy(() -> request.getEntity().getBytes())
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("Maximum is 1 for requests");
            assertThat(body.reads).isZero();
        }
    }

    @Test
    public void stackedGzipResponseReturnsFirstByteBeforeReadingNextChunk() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] first;
        try (GZIPOutputStream outer = new GZIPOutputStream(bytes, true);
             GZIPOutputStream inner = new GZIPOutputStream(outer, true)) {
            inner.write('a');
            inner.flush();
            first = bytes.toByteArray();
            bytes.reset();
            inner.write('b');
        }

        ReadCountingInputStream second = new ReadCountingInputStream(bytes.toByteArray());
        try (Response response = new Response()) {
            InputStream body = new SequenceInputStream(new ByteArrayInputStream(first), second);
            response.setEntity(IO.newBranchingInputStream(body, () -> IO.newMemoryBuffer(64, 4096)));
            response.getHeaders().put(NAME, "gzip, gzip");
            try (InputStream decoded = response.getEntity().newDecodedContentInputStream()) {
                assertThat(decoded.read()).isEqualTo((int) 'a');
                assertThat(second.reads).isZero();
                assertThat(decoded.readAllBytes()).containsExactly((byte) 'b');
            }
        }
    }

    @DataProvider
    private Object[][] gzipPadding() {
        return new Object[][] {
            { new byte[] { 0 } },
            { new byte[] { 0, 0, 0 } },
            { new byte[1024] },
            { new byte[] { '\r', '\n' } }
        };
    }

    @Test(dataProvider = "gzipPadding")
    public void acceptsTrailingGzipPaddingOnlyOnResponses(byte[] padding) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(gzip(new byte[] { 1 }));
        body.write(padding);
        try (Request request = new Request(); Response response = new Response()) {
            request.setEntity(body.toByteArray());
            request.getHeaders().put(NAME, "gzip");
            assertThatThrownBy(() -> request.getEntity().getBytes()).isInstanceOf(IOException.class);

            response.setEntity(body.toByteArray());
            response.getHeaders().put(NAME, "gzip");
            assertThat(response.getEntity().getBytes()).containsExactly(1);
        }
    }

    @DataProvider
    private Object[][] invalidGzipSuffixes() {
        return new Object[][] {
            { new byte[] { 0, 'x' } },
            { new byte[1025] },
            { new byte[] { '\r' } },
            { new byte[] { '\r', '\n', 'x' } },
            { new byte[] { 0x1f, (byte) 0x8b } }
        };
    }

    @Test(dataProvider = "invalidGzipSuffixes")
    public void rejectsInvalidDataAfterGzipResponse(byte[] suffix) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(gzip(new byte[] { 1 }));
        body.write(suffix);
        try (InputStream in = valueOf("gzip").decode(new ByteArrayInputStream(body.toByteArray()))) {
            assertThatThrownBy(in::readAllBytes).isInstanceOf(IOException.class);
        }
    }

    @Test
    public void countsGzipPaddingTowardEncodedResponseLimit() throws IOException {
        String property = "org.openidentityplatform.http.maxEncodedContentBytes";
        byte[] member = gzip(new byte[] { 1 });
        byte[] padded = Arrays.copyOf(member, member.length + 2);
        String previous = System.setProperty(property, Integer.toString(padded.length - 1));
        try (InputStream in = valueOf("gzip").decode(new ByteArrayInputStream(padded))) {
            assertThatThrownBy(in::readAllBytes).isInstanceOf(IOException.class)
                    .hasMessageContaining("Encoded content exceeds");
        } finally {
            restoreProperty(property, previous);
        }
    }

    @Test
    public void limitsEncodedBytesIndependentlyOfDecodedBytes() throws IOException {
        String property = "org.openidentityplatform.http.maxEncodedContentBytes";
        byte[] encoded = gzip(new byte[0]);
        String previous = System.setProperty(property, Integer.toString(encoded.length));
        try (Request request = new Request()) {
            request.setEntity(encoded);
            request.getHeaders().put(NAME, "gzip");
            assertThat(request.getEntity().getBytes()).isEmpty();
            System.setProperty(property, Integer.toString(encoded.length - 1));
            assertThatThrownBy(() -> request.getEntity().getBytes())
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("Encoded content exceeds");
        } finally {
            restoreProperty(property, previous);
        }
    }

    @Test
    public void checksOptionalFieldsAndHeaderChecksumOnEveryMember() throws IOException {
        byte[] first = gzip(new byte[] { 1 });
        byte[] second = gzipWithMetadata(8192);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(first);
        body.write(second);
        try (InputStream in = valueOf("gzip").decode(new ByteArrayInputStream(body.toByteArray()))) {
            assertThat(in.readAllBytes()).containsExactly(1, 2);
        }

        second[8191] ^= 1;
        assertThatThrownBy(() -> valueOf("gzip").decode(new ByteArrayInputStream(second)))
                .isInstanceOf(IOException.class).hasMessageContaining("header checksum");

        body.reset();
        body.write(first);
        body.write(gzipWithMetadata(8193));
        try (InputStream in = valueOf("gzip").decode(new ByteArrayInputStream(body.toByteArray()))) {
            assertThatThrownBy(in::readAllBytes).isInstanceOf(IOException.class)
                    .hasMessageContaining("Gzip header exceeds");
        }
    }

    private static byte[] gzipWithMetadata(int headerLength) throws IOException {
        byte[] member = gzip(new byte[] { 2 });
        member[3] = 0x1e; // FEXTRA, FNAME, FCOMMENT and FHCRC
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(member, 0, 10);
        data.write(new byte[] { 1, 0, 42, 'n', 0 });
        while (data.size() < headerLength - 3) {
            data.write('c');
        }
        data.write(0);
        CRC32 crc = new CRC32();
        crc.update(data.toByteArray());
        data.write((int) crc.getValue());
        data.write((int) (crc.getValue() >>> 8));
        data.write(member, 10, member.length - 10);
        return data.toByteArray();
    }

    @Test
    public void boundsConcatenatedMembersIncludingEmptyOnes() throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] empty = gzip(new byte[0]);
        for (int i = 0; i < 16; i++) {
            body.write(empty);
        }
        try (InputStream in = valueOf("gzip").decode(new ByteArrayInputStream(body.toByteArray()))) {
            assertThat(in.read()).isEqualTo(-1);
        }
        byte[] padded = Arrays.copyOf(body.toByteArray(), body.size() + 1);
        try (InputStream in = valueOf("gzip").decode(new ByteArrayInputStream(padded))) {
            assertThat(in.read()).isEqualTo(-1);
        }
        body.write(empty);
        try (InputStream in = valueOf("gzip").decode(new ByteArrayInputStream(body.toByteArray()))) {
            assertThatThrownBy(in::read).isInstanceOf(IOException.class).hasMessageContaining("Too many gzip members");
            assertThatThrownBy(in::read).isInstanceOf(IOException.class).hasMessageContaining("Too many gzip members");
        }
    }

    @Test
    public void checksGzipTrailerChecksumAndSize() throws IOException {
        for (int distance : new int[] { 8, 4 }) {
            byte[] body = gzip(new byte[] { 1, 2, 3 });
            body[body.length - distance] ^= 1;
            try (InputStream in = valueOf("gzip").decode(new ByteArrayInputStream(body))) {
                assertThatThrownBy(in::readAllBytes).isInstanceOf(IOException.class).hasMessageContaining("trailer");
            }
        }
    }

    @Test
    public void limitsIntermediateOutputEvenWhenTheFinalBodyFits() throws Exception {
        String property = "org.openidentityplatform.http.maxDecodedContentBytes";
        String previous = System.setProperty(property, "5");
        try (Response response = new Response()) {
            byte[] gzippedText = gzip(new byte[] { 'h', 'e', 'l', 'l', 'o' });
            response.setEntity(deflate(gzippedText));
            response.getHeaders().put(NAME, "gzip, deflate");

            assertThatThrownBy(() -> response.getEntity().getBytes())
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("Decoded content exceeds");
        } finally {
            restoreProperty(property, previous);
        }
    }

    private static void restoreProperty(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }

    private byte[] getStringToDecodeToCompressedBytes() throws Exception {
        final ByteArrayOutputStream baostream = new ByteArrayOutputStream();
        final OutputStream outStream = new GZIPOutputStream(baostream);
        try {
            outStream.write(STRING_TO_DECODE.getBytes("UTF-8"));
            outStream.close();
            return baostream.toByteArray();
        } finally {
            closeSilently(baostream, outStream);
        }
    }

    @Test(expectedExceptions = UnsupportedEncodingException.class)
    public void testDecodeDoesNotSupportCompressContentEncoding() throws Exception {

        final String toDecode = "The 'compress' content encoding header is not supported.";
        final InputStream is = new ByteArrayInputStream(toDecode.getBytes());
        ContentEncodingHeader.valueOf("compress").decode(is);
    }

    @DataProvider
    public Object[][] failingDecoderChains() throws IOException {
        byte[] plain = "not a gzip stream".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return new Object[][] {
            { "gzip, gzip", gzip(plain) },
            { "gzip, gzip, gzip", gzip(gzip(plain)) },
            { "unsupported, gzip", gzip(plain) },
            { "gzip, deflate", deflate(plain) },
            { "unsupported, deflate", deflate(plain) }
        };
    }

    @Test(dataProvider = "failingDecoderChains")
    public void failedDecodeClosesConstructedWrappers(String codings, byte[] body) throws IOException {
        CloseTrackingInputStream source = new CloseTrackingInputStream(body);
        assertThatThrownBy(() -> valueOf(codings).decode(source)).isInstanceOf(IOException.class);
        assertThat(source.closes).isEqualTo(1);
    }

    @DataProvider
    public Object[][] failuresBeforeAnyWrapper() {
        return new Object[][] { { "gzip" }, { "unsupported" } };
    }

    @Test(dataProvider = "failuresBeforeAnyWrapper")
    public void failedDecodeWithoutWrapperLeavesSourceOpen(String coding) {
        CloseTrackingInputStream source = new CloseTrackingInputStream(new byte[0]);
        assertThatThrownBy(() -> valueOf(coding).decode(source)).isInstanceOf(IOException.class);
        assertThat(source.closes).isZero();
    }

    @DataProvider
    public Object[][] decodingAndClosingFailures() {
        return new Object[][] {
            { false, false, false }, { false, true, false }, { true, false, false }, { true, true, false },
            { false, false, true }, { true, true, true }
        };
    }

    @Test(dataProvider = "decodingAndClosingFailures")
    public void cleanupPreservesOriginalFailure(boolean runtimeRead, boolean runtimeClose, boolean sameFailure)
            throws IOException {
        Exception readFailure = runtimeRead ? new IllegalStateException("read failed") : new IOException("read failed");
        Exception closeFailure = sameFailure ? readFailure : runtimeClose ? new IllegalStateException("close failed")
                : new IOException("close failed");
        CloseTrackingInputStream source = new CloseTrackingInputStream(gzip(new byte[0])) {
            private int headerRemaining = 10;

            @Override
            public int read() throws IOException {
                int next = super.read();
                if (next != -1 && headerRemaining > 0) {
                    headerRemaining--;
                }
                return next;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                // Let the first decoder consume its fixed header before failing in its payload.
                if (headerRemaining > 0) {
                    int count = super.read(bytes, offset, Math.min(length, headerRemaining));
                    headerRemaining -= count;
                    return count;
                }
                throwFailure(readFailure);
                return -1;
            }

            @Override
            public void close() throws IOException {
                super.close();
                throwFailure(closeFailure);
            }
        };
        if (sameFailure) {
            assertThatThrownBy(() -> valueOf("gzip, gzip").decode(source)).isSameAs(readFailure)
                    .hasNoSuppressedExceptions();
        } else {
            assertThatThrownBy(() -> valueOf("gzip, gzip").decode(source)).isSameAs(readFailure)
                    .hasSuppressedException(closeFailure);
        }
        assertThat(source.closes).isEqualTo(1);
    }

    @Test
    public void successfulDecodeTransfersOwnershipToCaller() throws IOException {
        CloseTrackingInputStream source = new CloseTrackingInputStream(gzip(new byte[0]));
        try (InputStream decoded = valueOf("gzip").decode(source)) {
            assertThat(source.closes).isZero();
            assertThat(decoded.read()).isEqualTo(-1);
            assertThat(source.closes).isZero();
        }
        assertThat(source.closes).isEqualTo(1);
    }

    @DataProvider
    public Object[][] invalidInnerDeflateHeaders() {
        return new Object[][] { { new byte[] { 0x78 } }, { new byte[] { 0x78, 0x20 } } };
    }

    @Test(dataProvider = "invalidInnerDeflateHeaders")
    public void failedLazyDeflateReadStillClosesGzip(byte[] header) throws IOException {
        CloseTrackingInputStream source = new CloseTrackingInputStream(gzip(header));
        try (InputStream decoded = valueOf("deflate, gzip").decode(source)) {
            assertThat(source.closes).isZero();
            assertThatThrownBy(decoded::read).isInstanceOf(IOException.class);
        }
        assertThat(source.closes).isEqualTo(1);
    }

    private static byte[] gzip(byte[] body) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(body);
        }
        return bytes.toByteArray();
    }

    private static byte[] deflate(byte[] body) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DeflaterOutputStream out = new DeflaterOutputStream(bytes)) {
            out.write(body);
        }
        return bytes.toByteArray();
    }

    private static void throwFailure(Exception failure) throws IOException {
        if (failure instanceof IOException) {
            throw (IOException) failure;
        }
        throw (RuntimeException) failure;
    }

    private static final class ReadCountingInputStream extends ByteArrayInputStream {
        int reads;

        ReadCountingInputStream(byte[] body) {
            super(body);
        }

        @Override
        public int read() {
            reads++;
            return super.read();
        }

        @Override
        public int read(byte[] bytes, int offset, int length) {
            reads++;
            return super.read(bytes, offset, length);
        }
    }

    private static class CloseTrackingInputStream extends FilterInputStream {
        int closes;

        CloseTrackingInputStream(byte[] body) {
            super(new ByteArrayInputStream(body));
        }

        @Override
        public void close() throws IOException {
            closes++;
            super.close();
        }
    }
}
