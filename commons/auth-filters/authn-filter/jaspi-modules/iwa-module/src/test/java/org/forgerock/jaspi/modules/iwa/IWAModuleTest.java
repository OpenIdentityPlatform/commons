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

package org.forgerock.jaspi.modules.iwa;

import static org.testng.Assert.expectThrows;

import java.util.List;
import java.util.Map;

import org.forgerock.caf.authentication.api.AuthenticationException;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class IWAModuleTest {

    @DataProvider
    public Object[][] invalidRealmOptions() {
        return new Object[][] {
            { "trustedKerberosRealms", "EXAMPLE.COM" },
            { "trustedKerberosRealms", List.of("EXAMPLE.COM", " ") },
            { "trustedKerberosRealms", List.of(1) },
            { "trustedKerberosRealms", List.of("*") },
            { "returnRealm", "true" }
        };
    }

    @Test(dataProvider = "invalidRealmOptions")
    public void rejectsInvalidRealmOptionsAtInitialization(String key, Object value) {
        expectThrows(AuthenticationException.class, () -> new IWAModule()
                .initialize(null, null, null, Map.of(key, value)).getOrThrowUninterruptibly());
    }

    @Test
    public void acceptsDefaultAndExplicitRealmOptions() throws AuthenticationException {
        new IWAModule().initialize(null, null, null, Map.of()).getOrThrowUninterruptibly();
        new IWAModule().initialize(null, null, null,
                Map.of("trustedKerberosRealms", List.of("EXAMPLE.COM"), "returnRealm", true))
                .getOrThrowUninterruptibly();
    }
}
