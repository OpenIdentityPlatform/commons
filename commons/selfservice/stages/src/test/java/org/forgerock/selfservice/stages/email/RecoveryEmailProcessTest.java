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

package org.forgerock.selfservice.stages.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.forgerock.json.JsonValue.field;
import static org.forgerock.json.JsonValue.json;
import static org.forgerock.json.JsonValue.object;
import static org.forgerock.json.resource.Requests.newActionRequest;
import static org.forgerock.json.resource.Responses.newResourceResponse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.testng.Assert.expectThrows;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import org.forgerock.json.JsonValue;
import org.forgerock.json.resource.ActionRequest;
import org.forgerock.json.resource.BadRequestException;
import org.forgerock.json.resource.Connection;
import org.forgerock.json.resource.ConnectionFactory;
import org.forgerock.json.resource.QueryRequest;
import org.forgerock.json.resource.QueryResourceHandler;
import org.forgerock.selfservice.core.AnonymousProcessService;
import org.forgerock.selfservice.core.ProcessStore;
import org.forgerock.selfservice.core.ProgressStageProvider;
import org.forgerock.selfservice.core.StorageType;
import org.forgerock.selfservice.core.config.ProcessInstanceConfig;
import org.forgerock.selfservice.core.config.StageConfig;
import org.forgerock.selfservice.core.snapshot.SnapshotTokenHandler;
import org.forgerock.selfservice.stages.reset.ResetStageConfig;
import org.forgerock.selfservice.stages.user.UserQueryConfig;
import org.forgerock.selfservice.stages.user.UserQueryStage;
import org.forgerock.services.context.Context;
import org.forgerock.services.context.RootContext;
import org.forgerock.util.i18n.PreferredLocales;
import org.mockito.ArgumentCaptor;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/** Exercises the handoff from account lookup to email verification with a real process context. */
public final class RecoveryEmailProcessTest {

    private final UserQueryConfig lookup = new UserQueryConfig()
            .setIdentityServiceUrl("users")
            .setIdentityIdField("_id")
            .setIdentityUsernameField("username")
            .setIdentityEmailField("mail")
            .setValidQueryFields(Collections.singleton("username"));
    private final VerifyEmailAccountConfig email = new VerifyEmailAccountConfig()
            .setIdentityEmailField("mail")
            .setEmailServiceUrl("email")
            .setFrom("service@example.org")
            .setSubjectTranslations(Collections.singletonMap(Locale.ENGLISH, "Verify email"))
            .setMessageTranslations(Collections.singletonMap(Locale.ENGLISH, "%link%"))
            .setVerificationLinkToken("%link%")
            .setVerificationLink("https://example.org/verify")
            .setMimeType("text/plain");

    private Connection connection;
    private SnapshotTokenHandler snapshots;
    private ProgressStageProvider provider;

    @BeforeMethod
    public void setUp() throws Exception {
        connection = mock(Connection.class);
        ConnectionFactory factory = mock(ConnectionFactory.class);
        given(factory.getConnection()).willReturn(connection);
        snapshots = mock(SnapshotTokenHandler.class);
        given(snapshots.generate(any())).willReturn("snapshot");
        provider = type -> {
            if (type.equals(UserQueryStage.class)) {
                return type.cast(new UserQueryStage(factory));
            }
            if (type.equals(VerifyEmailAccountStage.class)) {
                return type.cast(new VerifyEmailAccountStage(factory));
            }
            throw new AssertionError("Unexpected progression to " + type.getName());
        };
    }

    @Test
    public void sameResponseForUnknownAndMissingEmail() throws Exception {
        AnonymousProcessService service = process(lookup, email, new ResetStageConfig());
        BadRequestException unknown = expectThrows(BadRequestException.class, () -> query(service));

        givenAccount(json(object(field("_id", "1"), field("username", "alice"))));
        BadRequestException missing = expectThrows(BadRequestException.class, () -> query(service));

        assertThat(missing.getCode()).isEqualTo(unknown.getCode());
        assertThat(missing.getReason()).isEqualTo(unknown.getReason());
        assertThat(missing.getMessage()).isEqualTo(unknown.getMessage());
        verify(snapshots, never()).generate(any());
        verify(connection, never()).action(any(Context.class), any(ActionRequest.class));
    }

    @Test
    public void sendRecoveryMailToStoredAddress() throws Exception {
        givenAccount(json(object(field("_id", "1"), field("username", "alice"), field("mail", "alice@example.org"))));

        JsonValue response = query(process(lookup, email, new ResetStageConfig()));

        assertThat(response.get("tag").asString()).isEqualTo("validateCode");
        assertRecipient("alice@example.org");
    }

    @Test
    public void acceptRegistrationAddressBeforeAccountCreation() throws Exception {
        JsonValue response = submit(process(email), json(object(field("mail", "new@example.org"))));

        assertThat(response.get("tag").asString()).isEqualTo("validateCode");
        assertRecipient("new@example.org");
    }

    @Test
    public void allowLookupWithoutEmailVerification() throws Exception {
        givenAccount(json(object(field("_id", "1"), field("username", "alice"))));

        assertThat(query(process(lookup)).get("status").get("success").asBoolean()).isTrue();
    }

    private AnonymousProcessService process(StageConfig... stages) {
        ProcessInstanceConfig config = new ProcessInstanceConfig()
                .setStageConfigs(Arrays.asList(stages))
                .setSnapshotTokenConfig(() -> "test")
                .setStorageType(StorageType.STATELESS);
        return new AnonymousProcessService(config, provider, ignored -> snapshots,
                mock(ProcessStore.class), getClass().getClassLoader());
    }

    private void givenAccount(JsonValue account) throws Exception {
        doAnswer(invocation -> {
            QueryResourceHandler handler = invocation.getArgument(2);
            handler.handleResource(newResourceResponse("1", "1", account));
            return null;
        }).when(connection).query(any(Context.class), any(QueryRequest.class), any(QueryResourceHandler.class));
    }

    private JsonValue query(AnonymousProcessService service) throws Exception {
        return submit(service, json(object(
                field("queryFilter", "username eq 'alice'"), field("querystringParams", ""))));
    }

    private JsonValue submit(AnonymousProcessService service, JsonValue input) throws Exception {
        ActionRequest request = newActionRequest("", "submitRequirements")
                .setPreferredLocales(new PreferredLocales(Collections.singletonList(Locale.ENGLISH)))
                .setContent(json(object(field("input", input.asMap()))));
        return service.handleAction(new RootContext(), request).getOrThrow().getJsonContent();
    }

    private void assertRecipient(String expected) throws Exception {
        ArgumentCaptor<ActionRequest> sent = ArgumentCaptor.forClass(ActionRequest.class);
        verify(connection).action(any(Context.class), sent.capture());
        assertThat(sent.getValue().getContent().get("to").asString()).isEqualTo(expected);
    }
}
