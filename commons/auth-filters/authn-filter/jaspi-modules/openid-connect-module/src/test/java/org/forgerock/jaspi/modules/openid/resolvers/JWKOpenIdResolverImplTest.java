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
* Copyright 2014 ForgeRock AS.
* Portions copyright 2020-2026 3A Systems, LLC
*/
package org.forgerock.jaspi.modules.openid.resolvers;

import org.forgerock.jaspi.modules.openid.exceptions.FailedToLoadJWKException;
import org.forgerock.jaspi.modules.openid.exceptions.InvalidIssException;
import org.forgerock.jaspi.modules.openid.exceptions.InvalidSignatureException;
import org.forgerock.jaspi.modules.openid.exceptions.JwtExpiredException;
import org.forgerock.jaspi.modules.openid.helpers.JWKSetParser;
import org.forgerock.json.jose.jws.JwsHeader;
import org.forgerock.json.jose.jws.SignedJwt;
import org.forgerock.json.jose.jws.handlers.SigningHandler;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.net.MalformedURLException;
import java.net.URL;
import java.security.interfaces.RSAPublicKey;
import java.util.Date;
import java.util.Map;

import static org.mockito.BDDMockito.given;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

public class JWKOpenIdResolverImplTest {

    JWKOpenIdResolverImpl testResolver;
    JWKSetParser mockParser;
    SigningHandler signingHandler;
    URL mockURL;

    @BeforeMethod
    public void setUp() throws FailedToLoadJWKException, MalformedURLException {
        signingHandler = mock(SigningHandler.class);
        mockParser = mock(JWKSetParser.class);
        mockURL = new URL("http://www.google.com");
        testResolver = new JWKOpenIdResolverImpl("Test", mockURL, mockParser);
    }

    @Test
    public void testResolverReloadsJWKWhenProvidedWithAnInvalidKeyId()
            throws FailedToLoadJWKException, InvalidSignatureException {
        //given
        SignedJwt mockJwt = mock(SignedJwt.class);
        JwsHeader mockHeader = mock(JwsHeader.class);

        given(mockJwt.getHeader()).willReturn(mockHeader);
        given(mockHeader.getKeyId()).willReturn("keyId");

        verify(mockParser, times(1)).generateMapFromJWK(any(URL.class)); //first time occured on creation

        boolean success = false;

        //when
        try {
            testResolver.verifySignature(mockJwt);
        } catch (InvalidSignatureException e) {
            success = true;
        }

        //then
        verify(mockParser, times(2)).generateMapFromJWK(any(URL.class)); //second time when we found no id
        assertTrue(success);
    }

    @Test
    public void testFailedRefreshPreservesPreviouslyLoadedKeys() throws Exception {
        JWKSetParser parser = mock(JWKSetParser.class);
        given(parser.generateMapFromJWK(mockURL))
                .willReturn(Map.of("cached", mock(RSAPublicKey.class)))
                .willThrow(new FailedToLoadJWKException("JWKS temporarily unavailable"));
        JWKOpenIdResolverImpl resolver = new JWKOpenIdResolverImpl("Test", mockURL, parser);

        expectThrows(FailedToLoadJWKException.class, () -> resolver.verifySignature(signedJwt("rotated")));
        resolver.verifySignature(signedJwt("cached"));

        verify(parser, times(2)).generateMapFromJWK(mockURL);
    }

    @Test
    public void testSuccessfulRefreshReplacesPreviouslyLoadedKeys() throws Exception {
        JWKSetParser parser = mock(JWKSetParser.class);
        given(parser.generateMapFromJWK(mockURL))
                .willReturn(Map.of("cached", mock(RSAPublicKey.class)))
                .willReturn(Map.of("rotated", mock(RSAPublicKey.class)));
        JWKOpenIdResolverImpl resolver = new JWKOpenIdResolverImpl("Test", mockURL, parser);

        resolver.verifySignature(signedJwt("rotated"));
        expectThrows(InvalidSignatureException.class, () -> resolver.verifySignature(signedJwt("cached")));

        verify(parser, times(3)).generateMapFromJWK(mockURL);
    }

    @Test(expectedExceptions = InvalidSignatureException.class)
    public void testInvalidSignatureThrowsException()
            throws InvalidSignatureException, FailedToLoadJWKException {

        //given
        SignedJwt mockJwt = mock(SignedJwt.class);
        JwsHeader mockHeader = mock(JwsHeader.class);

        given(mockJwt.getHeader()).willReturn(mockHeader);
        given(mockHeader.getKeyId()).willReturn("keyId");

        given(mockJwt.verify(signingHandler)).willReturn(false);

        //when
        testResolver.verifySignature(mockJwt);

        //then checked by exception

    }

    @Test(expectedExceptions = JwtExpiredException.class)
    public void testExpiredTokenThrowsException() throws JwtExpiredException {
        //given
        Date pastDate = new Date();
        pastDate.setTime(1);

        //when
        testResolver.verifyExpiration(pastDate);

        //then checked by exception
    }

    @Test(expectedExceptions = InvalidIssException.class)
    public void testInvalidIssuerThrowsException() throws InvalidIssException {
        //given
        String wrongIssuer = "One";

        //when
        testResolver.verifyIssuer(wrongIssuer);

        //then checked by exception
    }

    private static SignedJwt signedJwt(String keyId) {
        SignedJwt jwt = mock(SignedJwt.class);
        JwsHeader header = mock(JwsHeader.class);
        given(header.getKeyId()).willReturn(keyId);
        given(jwt.getHeader()).willReturn(header);
        given(jwt.verify(any(SigningHandler.class))).willReturn(true);
        return jwt;
    }
}
