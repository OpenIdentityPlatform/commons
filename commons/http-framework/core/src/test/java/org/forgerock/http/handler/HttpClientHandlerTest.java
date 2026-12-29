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
 * information: "Portions copyright [year] [name of copyright owner]".
 *
 * Copyright 2026 3A Systems, LLC.
 */

package org.forgerock.http.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.forgerock.http.handler.HttpClientHandler.OPTION_HOSTNAME_VERIFIER;
import static org.forgerock.http.handler.HttpClientHandler.OPTION_LOADER;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.forgerock.http.handler.HttpClientHandler.HostnameVerifier;
import org.forgerock.http.spi.HttpClient;
import org.forgerock.http.spi.HttpClientProvider;
import org.forgerock.http.spi.Loader;
import org.forgerock.util.Options;
import org.testng.annotations.Test;

@SuppressWarnings("javadoc")
public final class HttpClientHandlerTest {

    @Test
    public void verifiesHostnamesByDefault() throws Exception {
        assertPolicyAndWarnings(Options.defaultOptions(), HostnameVerifier.STRICT, 0);
    }

    @Test
    public void explicitStrictPolicyDoesNotWarn() throws Exception {
        assertPolicyAndWarnings(Options.defaultOptions().set(OPTION_HOSTNAME_VERIFIER, HostnameVerifier.STRICT),
                HostnameVerifier.STRICT, 0);
    }

    @Test
    public void explicitOptOutWarnsOnceOnConstruction() throws Exception {
        assertPolicyAndWarnings(Options.defaultOptions().set(OPTION_HOSTNAME_VERIFIER, HostnameVerifier.ALLOW_ALL),
                HostnameVerifier.ALLOW_ALL, 1);
    }

    private static void assertPolicyAndWarnings(Options options, HostnameVerifier expected, int expectedWarnings)
            throws Exception {
        Loader loader = mock(Loader.class);
        options.set(OPTION_LOADER, loader);
        HttpClientProvider provider = clientOptions -> {
            assertThat(clientOptions.get(OPTION_HOSTNAME_VERIFIER)).isEqualTo(expected);
            return mock(HttpClient.class);
        };
        when(loader.load(HttpClientProvider.class, options)).thenReturn(provider);

        // slf4j-simple writes to System.err. Capture only the constructor's output.
        PrintStream originalErr = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        HttpClientHandler handler;
        try (PrintStream err = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
            System.setErr(err);
            handler = new HttpClientHandler(options);
        } finally {
            System.setErr(originalErr);
        }
        handler.close();

        String warning = "WARN " + HttpClientHandler.class.getName() + " ";
        assertThat(captured.toString(StandardCharsets.UTF_8).lines()
                .filter(line -> line.contains(warning) && line.contains("ALLOW_ALL")))
                .hasSize(expectedWarnings);
    }
}
