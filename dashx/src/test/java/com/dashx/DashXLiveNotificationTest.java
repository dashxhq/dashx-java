package com.dashx;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.dashx.exception.DashXValidationException;
import com.dashx.graphql.LiveNotificationService;
import com.dashx.graphql.generated.types.EndLiveNotificationInput;
import com.dashx.graphql.generated.types.LiveNotification;
import com.dashx.graphql.generated.types.LiveNotificationDismissPolicyInput;
import com.dashx.graphql.generated.types.LiveNotificationDismissPolicyKind;
import com.dashx.graphql.generated.types.LiveNotificationDismissalScope;
import com.dashx.graphql.generated.types.LiveNotificationPresence;
import com.dashx.graphql.generated.types.LiveNotificationStatus;
import com.dashx.graphql.generated.types.RecipientKind;
import com.dashx.graphql.generated.types.RecipientStubInput;
import com.dashx.graphql.generated.types.StartLiveNotificationInput;
import com.dashx.graphql.generated.types.UpdateLiveNotificationInput;
import com.netflix.graphql.dgs.client.GraphQLResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/**
 * Tests for Live Notifications: what goes over the wire, how a response is read back, and the edge
 * validation that stops an input DashX would refuse before a round trip.
 */
@ExtendWith(MockitoExtension.class)
class DashXLiveNotificationTest {

    @Mock
    private DashXGraphQLClient mockClient;

    @Mock
    private GraphQLResponse mockResponse;

    private DashX dashx;

    @BeforeEach
    void setUp() {
        DashX.resetInstances();
        dashx = DashX.getInstance("test-live-notification");
        dashx.configure(
            new DashXConfig.Builder()
                // Unroutable, so an input that slipped past validation can never reach a real API.
                .baseUrl("http://127.0.0.1:1/graphql")
                .publicKey("test-public-key")
                .privateKey("test-private-key")
                .targetEnvironment("test")
                .build()
        );
    }

    @AfterEach
    void tearDown() {
        DashX.resetInstances();
    }

    private static RecipientStubInput recipient(
        RecipientKind kind,
        Consumer<RecipientStubInput> configure
    ) {
        RecipientStubInput recipient = new RecipientStubInput();
        recipient.setKind(kind);
        configure.accept(recipient);
        return recipient;
    }

    private static RecipientStubInput accountByUid(String uid) {
        return recipient(RecipientKind.ACCOUNT, r -> r.setData(Map.of("accountUid", uid)));
    }

    private static StartLiveNotificationInput validStart() {
        StartLiveNotificationInput input = new StartLiveNotificationInput();
        input.setNotificationKey("order_98765");
        input.setNotificationType("DashXDefaultActivityAttributes");
        input.setRecipients(List.of(accountByUid("user_42")));
        input.setState(Map.of("title", "Preparing your order"));
        input.setAlert(Map.of("title", "Order #98765", "body", "Preparing your order"));
        return input;
    }

    private static UpdateLiveNotificationInput validUpdate() {
        UpdateLiveNotificationInput input = new UpdateLiveNotificationInput();
        input.setNotificationKey("order_98765");
        input.setState(Map.of("title", "On the way"));
        return input;
    }

    private static EndLiveNotificationInput validEnd() {
        EndLiveNotificationInput input = new EndLiveNotificationInput();
        input.setNotificationKey("order_98765");
        return input;
    }

    private static LiveNotificationDismissPolicyInput dismissPolicy(
        LiveNotificationDismissPolicyKind kind,
        Integer afterSeconds
    ) {
        LiveNotificationDismissPolicyInput policy = new LiveNotificationDismissPolicyInput();
        policy.setKind(kind);
        policy.setAfterSeconds(afterSeconds);
        return policy;
    }

    // ---- wire contract ----

    @Test
    void eachRevisionSendsItsMutationWithTheWholeInput() {
        when(mockClient.execute(anyString(), any())).thenReturn(Mono.just(mockResponse));
        when(mockResponse.extractValueAsObject(anyString(), eq(LiveNotification.class)))
            .thenReturn(new LiveNotification());
        LiveNotificationService service = new LiveNotificationService(mockClient);
        StartLiveNotificationInput start = validStart();
        start.setIntegrationId("33333333-3333-4333-8333-333333333333");
        start.setDismissalScope(LiveNotificationDismissalScope.KEY);
        start.setDismissalHoldSeconds(3600);
        start.setPresence(LiveNotificationPresence.WHILE_AWAY);
        UpdateLiveNotificationInput update = validUpdate();
        EndLiveNotificationInput end = validEnd();

        StepVerifier.create(service.startLiveNotification(start)).expectNextCount(1).verifyComplete();
        StepVerifier.create(service.updateLiveNotification(update)).expectNextCount(1).verifyComplete();
        StepVerifier.create(service.endLiveNotification(end)).expectNextCount(1).verifyComplete();

        ArgumentCaptor<String> queries = ArgumentCaptor.forClass(String.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.forClass(Map.class);
        verify(mockClient, times(3)).execute(queries.capture(), variables.capture());

        String[][] expected = {
            { "mutation StartLiveNotification($input: StartLiveNotificationInput!)", "startLiveNotification(input: $input)" },
            { "mutation UpdateLiveNotification($input: UpdateLiveNotificationInput!)", "updateLiveNotification(input: $input)" },
            { "mutation EndLiveNotification($input: EndLiveNotificationInput!)", "endLiveNotification(input: $input)" },
        };
        Object[] inputs = { start, update, end };
        for (int i = 0; i < 3; i++) {
            String query = queries.getAllValues().get(i);
            assertTrue(query.contains(expected[i][0]), query);
            assertTrue(query.contains(expected[i][1]), query);
            assertSame(inputs[i], variables.getAllValues().get(i).get("input"));
        }
        verify(mockResponse).extractValueAsObject("startLiveNotification", LiveNotification.class);
        verify(mockResponse).extractValueAsObject("updateLiveNotification", LiveNotification.class);
        verify(mockResponse).extractValueAsObject("endLiveNotification", LiveNotification.class);
    }

    @Test
    void listingSendsOnlyTheArgumentsGiven() {
        when(mockClient.execute(anyString(), any())).thenReturn(Mono.just(mockResponse));
        when(mockResponse.extractValueAsObject("liveNotificationsList", LiveNotification[].class))
            .thenReturn(null);
        LiveNotificationService service = new LiveNotificationService(mockClient);

        StepVerifier.create(
            service.listLiveNotifications(Map.of("status", Map.of("eq", "ACTIVE")), null, 10, null, "production")
        )
            .expectNext(List.of())
            .verifyComplete();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.forClass(Map.class);
        verify(mockClient).execute(anyString(), variables.capture());
        assertEquals(
            Map.of(
                "filter", Map.of("status", Map.of("eq", "ACTIVE")),
                "limit", 10,
                "targetEnvironment", "production"
            ),
            variables.getValue()
        );
    }

    @Test
    void aLiveNotificationIsReadBackFromTheResponse() {
        GraphQLResponse response = new GraphQLResponse(
            """
            {"data": {"liveNotification": {
                "id": "11111111-1111-4111-8111-111111111111",
                "notificationKey": "order_98765",
                "notificationType": "DashXDefaultActivityAttributes",
                "status": "ACTIVE",
                "sequence": 3,
                "stateTimestamp": 1796365200,
                "attributes": {"orderNumber": "#98765"},
                "currentState": {"title": "On the way", "progress": {"current": 60, "total": 100}},
                "apnsChannelId": "dHN0LXNyY2gtY2hubA==",
                "startedAt": "2026-12-09T10:00:00",
                "expiresAt": "2026-12-09T18:00:00",
                "dismissalScope": "KEY",
                "dismissalHoldSeconds": 3600,
                "presence": "WHILE_AWAY"
            }}}
            """
        );
        when(mockClient.execute(anyString(), any())).thenReturn(Mono.just(response));

        LiveNotification notification = new LiveNotificationService(mockClient)
            .getLiveNotification("", "order_98765", null)
            .block();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.forClass(Map.class);
        verify(mockClient).execute(anyString(), variables.capture());
        assertEquals(Map.of("notificationKey", "order_98765"), variables.getValue());

        assertNotNull(notification);
        assertEquals(LiveNotificationStatus.ACTIVE, notification.getStatus());
        assertEquals(3, notification.getSequence());
        assertEquals("dHN0LXNyY2gtY2hubA==", notification.getApnsChannelId());
        assertEquals(LiveNotificationDismissalScope.KEY, notification.getDismissalScope());
        assertEquals(3600, notification.getDismissalHoldSeconds());
        assertEquals(LiveNotificationPresence.WHILE_AWAY, notification.getPresence());
        assertEquals(
            Map.of("current", 60, "total", 100),
            notification.getCurrentState().get("progress")
        );
    }

    // ---- edge validation (no round trip) ----

    private static void assertRejected(CompletableFuture<?> future, String expectedFragment) {
        ExecutionException exception = assertThrows(
            ExecutionException.class,
            () -> future.get(5, TimeUnit.SECONDS)
        );
        assertInstanceOf(
            DashXValidationException.class,
            exception.getCause(),
            "must fail validation, not reach the server"
        );
        assertTrue(
            exception.getCause().getMessage().contains(expectedFragment),
            exception.getCause().getMessage()
        );
    }

    private static StartLiveNotificationInput start(Consumer<StartLiveNotificationInput> change) {
        StartLiveNotificationInput input = validStart();
        change.accept(input);
        return input;
    }

    @Test
    void aStartDashXWouldRefuseFailsBeforeTheRoundTrip() {
        Map<String, Consumer<StartLiveNotificationInput>> refused = new HashMap<>();
        refused.put("notificationKey", input -> input.setNotificationKey("  "));
        refused.put("notificationType", input -> input.setNotificationType("x".repeat(256)));
        refused.put("state is required", input -> input.setState(null));
        refused.put("at least one recipient", input -> input.setRecipients(List.of()));
        refused.put("at most 1000 recipients", input -> input.setRecipients(
            new ArrayList<>(Collections.nCopies(1001, accountByUid("user_42")))
        ));
        refused.put("ACCOUNT, GROUP or ACCOUNT_SEGMENT", input -> input.setRecipients(List.of(
            recipient(RecipientKind.DIRECT_CONTACT, r -> r.setData(Map.of("email", "a@example.com")))
        )));
        refused.put("accountId or data.accountUid", input -> input.setRecipients(List.of(
            recipient(RecipientKind.ACCOUNT, r -> {})
        )));
        refused.put("groupId", input -> input.setRecipients(List.of(
            recipient(RecipientKind.GROUP, r -> r.setGroupId(" "))
        )));
        refused.put("needs an accountId", input -> input.setRecipients(List.of(accountByUid(""))));
        refused.put("data.filter", input -> input.setRecipients(List.of(
            recipient(RecipientKind.ACCOUNT_SEGMENT, r -> r.setData(Map.of("uid", Map.of("eq", "user_42"))))
        )));
        refused.put("title and a body", input -> input.setAlert(Map.of("title", "Order #98765")));
        refused.put("4096-byte limit", input -> input.setState(Map.of("title", "x".repeat(5000))));
        refused.put("only to the KEY dismissal scope", input -> input.setDismissalHoldSeconds(60));
        refused.put("between 1 and 2592000", input -> {
            input.setDismissalScope(LiveNotificationDismissalScope.KEY);
            input.setDismissalHoldSeconds(2592001);
        });

        refused.forEach((fragment, change) ->
            assertRejected(dashx.startLiveNotification(start(change)), fragment)
        );
    }

    @Test
    void validationAcceptsEveryShapeDashXAccepts() {
        List<StartLiveNotificationInput> starts = List.of(
            validStart(),
            start(input -> input.setNotificationKey(" " + "k".repeat(255) + " ")),
            start(input -> input.setAlert(Map.of(
                "title", Map.of("loc-key", "ORDER_TITLE"),
                "body", Map.of("loc-key", "ORDER_BODY", "loc-args", List.of("#1"))
            ))),
            start(input -> input.setRecipients(List.of(
                recipient(RecipientKind.ACCOUNT, r -> r.setAccountId("11111111-1111-4111-8111-111111111111")),
                recipient(RecipientKind.GROUP, r -> r.setGroupId("22222222-2222-4222-8222-222222222222")),
                recipient(RecipientKind.ACCOUNT_SEGMENT, r -> r.setData(
                    Map.of("filter", Map.of("uid", Map.of("eq", "user_42")))
                ))
            ))),
            start(input -> input.setRecipients(
                new ArrayList<>(Collections.nCopies(1000, accountByUid("user_42")))
            )),
            start(input -> input.setDismissalScope(LiveNotificationDismissalScope.KEY)),
            start(input -> {
                input.setDismissalScope(LiveNotificationDismissalScope.KEY);
                input.setDismissalHoldSeconds(2592000);
            })
        );
        starts.forEach(input -> assertDoesNotThrow(() -> LiveNotificationValidation.validateStart(input)));

        UpdateLiveNotificationInput update = validUpdate();
        update.setAlert(Map.of("title", "Out for delivery"));
        assertDoesNotThrow(() -> LiveNotificationValidation.validateUpdate(update));

        EndLiveNotificationInput end = validEnd();
        end.setDismissPolicy(dismissPolicy(LiveNotificationDismissPolicyKind.AFTER_SECONDS, 4 * 60 * 60));
        assertDoesNotThrow(() -> LiveNotificationValidation.validateEnd(end));
        assertDoesNotThrow(() -> LiveNotificationValidation.validateEnd(validEnd()));
    }

    @Test
    void anUpdateOrEndDashXWouldRefuseFailsBeforeTheRoundTrip() {
        UpdateLiveNotificationInput withoutState = validUpdate();
        withoutState.setState(null);
        assertRejected(dashx.updateLiveNotification(withoutState), "state is required");
        assertRejected(dashx.updateLiveNotification(null), "cannot be null");

        Map<String, LiveNotificationDismissPolicyInput> policies = Map.of(
            "between 1 and 14400", dismissPolicy(LiveNotificationDismissPolicyKind.AFTER_SECONDS, 14401),
            "between 1 and 14400 ", dismissPolicy(LiveNotificationDismissPolicyKind.AFTER_SECONDS, null),
            "only to the AFTER_SECONDS", dismissPolicy(LiveNotificationDismissPolicyKind.IMMEDIATE, 30),
            "needs a kind", dismissPolicy(null, null)
        );
        policies.forEach((fragment, policy) -> {
            EndLiveNotificationInput end = validEnd();
            end.setDismissPolicy(policy);
            assertRejected(dashx.endLiveNotification(end), fragment.trim());
        });

        EndLiveNotificationInput blankKey = validEnd();
        blankKey.setNotificationKey("");
        assertRejected(dashx.endLiveNotification(blankKey), "notificationKey");
        assertRejected(dashx.getLiveNotification(null, " ", null), "exactly one");
        assertRejected(
            dashx.getLiveNotification("11111111-1111-4111-8111-111111111111", "order_1", null),
            "exactly one"
        );
    }
}
