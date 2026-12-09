package com.dashx;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.dashx.exception.DashXValidationException;
import com.dashx.graphql.LiveActivityService;
import com.dashx.graphql.generated.types.EndLiveActivityInput;
import com.dashx.graphql.generated.types.LiveActivity;
import com.dashx.graphql.generated.types.LiveActivityDismissPolicyInput;
import com.dashx.graphql.generated.types.LiveActivityDismissPolicyKind;
import com.dashx.graphql.generated.types.LiveActivityStatus;
import com.dashx.graphql.generated.types.RecipientKind;
import com.dashx.graphql.generated.types.RecipientStubInput;
import com.dashx.graphql.generated.types.StartLiveActivityInput;
import com.dashx.graphql.generated.types.UpdateLiveActivityInput;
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
 * Tests for Live Activities: what goes over the wire, how a response is read back, and the edge
 * validation that stops an input DashX would refuse before a round trip.
 */
@ExtendWith(MockitoExtension.class)
class DashXLiveActivityTest {

    @Mock
    private DashXGraphQLClient mockClient;

    @Mock
    private GraphQLResponse mockResponse;

    private DashX dashx;

    @BeforeEach
    void setUp() {
        DashX.resetInstances();
        dashx = DashX.getInstance("test-live-activity");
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

    private static StartLiveActivityInput validStart() {
        StartLiveActivityInput input = new StartLiveActivityInput();
        input.setActivityKey("order_98765");
        input.setActivityType("DashXDefaultActivityAttributes");
        input.setRecipients(List.of(accountByUid("user_42")));
        input.setState(Map.of("title", "Preparing your order"));
        input.setAlert(Map.of("title", "Order #98765", "body", "Preparing your order"));
        return input;
    }

    private static UpdateLiveActivityInput validUpdate() {
        UpdateLiveActivityInput input = new UpdateLiveActivityInput();
        input.setActivityKey("order_98765");
        input.setState(Map.of("title", "On the way"));
        return input;
    }

    private static EndLiveActivityInput validEnd() {
        EndLiveActivityInput input = new EndLiveActivityInput();
        input.setActivityKey("order_98765");
        return input;
    }

    private static LiveActivityDismissPolicyInput dismissPolicy(
        LiveActivityDismissPolicyKind kind,
        Integer afterSeconds
    ) {
        LiveActivityDismissPolicyInput policy = new LiveActivityDismissPolicyInput();
        policy.setKind(kind);
        policy.setAfterSeconds(afterSeconds);
        return policy;
    }

    // ---- wire contract ----

    @Test
    void eachRevisionSendsItsMutationWithTheWholeInput() {
        when(mockClient.execute(anyString(), any())).thenReturn(Mono.just(mockResponse));
        when(mockResponse.extractValueAsObject(anyString(), eq(LiveActivity.class)))
            .thenReturn(new LiveActivity());
        LiveActivityService service = new LiveActivityService(mockClient);
        StartLiveActivityInput start = validStart();
        UpdateLiveActivityInput update = validUpdate();
        EndLiveActivityInput end = validEnd();

        StepVerifier.create(service.startLiveActivity(start)).expectNextCount(1).verifyComplete();
        StepVerifier.create(service.updateLiveActivity(update)).expectNextCount(1).verifyComplete();
        StepVerifier.create(service.endLiveActivity(end)).expectNextCount(1).verifyComplete();

        ArgumentCaptor<String> queries = ArgumentCaptor.forClass(String.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.forClass(Map.class);
        verify(mockClient, times(3)).execute(queries.capture(), variables.capture());

        String[][] expected = {
            { "mutation StartLiveActivity($input: StartLiveActivityInput!)", "startLiveActivity(input: $input)" },
            { "mutation UpdateLiveActivity($input: UpdateLiveActivityInput!)", "updateLiveActivity(input: $input)" },
            { "mutation EndLiveActivity($input: EndLiveActivityInput!)", "endLiveActivity(input: $input)" },
        };
        Object[] inputs = { start, update, end };
        for (int i = 0; i < 3; i++) {
            String query = queries.getAllValues().get(i);
            assertTrue(query.contains(expected[i][0]), query);
            assertTrue(query.contains(expected[i][1]), query);
            assertSame(inputs[i], variables.getAllValues().get(i).get("input"));
        }
        verify(mockResponse).extractValueAsObject("startLiveActivity", LiveActivity.class);
        verify(mockResponse).extractValueAsObject("updateLiveActivity", LiveActivity.class);
        verify(mockResponse).extractValueAsObject("endLiveActivity", LiveActivity.class);
    }

    @Test
    void listingSendsOnlyTheArgumentsGiven() {
        when(mockClient.execute(anyString(), any())).thenReturn(Mono.just(mockResponse));
        when(mockResponse.extractValueAsObject("liveActivitiesList", LiveActivity[].class))
            .thenReturn(null);
        LiveActivityService service = new LiveActivityService(mockClient);

        StepVerifier.create(
            service.listLiveActivities(Map.of("status", Map.of("eq", "ACTIVE")), null, 10, null, "production")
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
    void anActivityIsReadBackFromTheResponse() {
        GraphQLResponse response = new GraphQLResponse(
            """
            {"data": {"liveActivity": {
                "id": "11111111-1111-4111-8111-111111111111",
                "activityKey": "order_98765",
                "activityType": "DashXDefaultActivityAttributes",
                "status": "ACTIVE",
                "sequence": 3,
                "stateTimestamp": 1796365200,
                "attributes": {"orderNumber": "#98765"},
                "currentState": {"title": "On the way", "progress": {"current": 60, "total": 100}},
                "apnsChannelId": "dHN0LXNyY2gtY2hubA==",
                "startedAt": "2026-12-09T10:00:00",
                "expiresAt": "2026-12-09T18:00:00"
            }}}
            """
        );
        when(mockClient.execute(anyString(), any())).thenReturn(Mono.just(response));

        LiveActivity activity = new LiveActivityService(mockClient)
            .getLiveActivity("", "order_98765", null)
            .block();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.forClass(Map.class);
        verify(mockClient).execute(anyString(), variables.capture());
        assertEquals(Map.of("activityKey", "order_98765"), variables.getValue());

        assertNotNull(activity);
        assertEquals(LiveActivityStatus.ACTIVE, activity.getStatus());
        assertEquals(3, activity.getSequence());
        assertEquals("dHN0LXNyY2gtY2hubA==", activity.getApnsChannelId());
        assertEquals(
            Map.of("current", 60, "total", 100),
            activity.getCurrentState().get("progress")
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

    private static StartLiveActivityInput start(Consumer<StartLiveActivityInput> change) {
        StartLiveActivityInput input = validStart();
        change.accept(input);
        return input;
    }

    @Test
    void aStartDashXWouldRefuseFailsBeforeTheRoundTrip() {
        Map<String, Consumer<StartLiveActivityInput>> refused = new HashMap<>();
        refused.put("activityKey", input -> input.setActivityKey("  "));
        refused.put("activityType", input -> input.setActivityType("x".repeat(256)));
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

        refused.forEach((fragment, change) ->
            assertRejected(dashx.startLiveActivity(start(change)), fragment)
        );
    }

    @Test
    void validationAcceptsEveryShapeDashXAccepts() {
        List<StartLiveActivityInput> starts = List.of(
            validStart(),
            start(input -> input.setActivityKey(" " + "k".repeat(255) + " ")),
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
            ))
        );
        starts.forEach(input -> assertDoesNotThrow(() -> LiveActivityValidation.validateStart(input)));

        UpdateLiveActivityInput update = validUpdate();
        update.setAlert(Map.of("title", "Out for delivery"));
        assertDoesNotThrow(() -> LiveActivityValidation.validateUpdate(update));

        EndLiveActivityInput end = validEnd();
        end.setDismissPolicy(dismissPolicy(LiveActivityDismissPolicyKind.AFTER_SECONDS, 4 * 60 * 60));
        assertDoesNotThrow(() -> LiveActivityValidation.validateEnd(end));
        assertDoesNotThrow(() -> LiveActivityValidation.validateEnd(validEnd()));
    }

    @Test
    void anUpdateOrEndDashXWouldRefuseFailsBeforeTheRoundTrip() {
        UpdateLiveActivityInput withoutState = validUpdate();
        withoutState.setState(null);
        assertRejected(dashx.updateLiveActivity(withoutState), "state is required");
        assertRejected(dashx.updateLiveActivity(null), "cannot be null");

        Map<String, LiveActivityDismissPolicyInput> policies = Map.of(
            "between 1 and 14400", dismissPolicy(LiveActivityDismissPolicyKind.AFTER_SECONDS, 14401),
            "between 1 and 14400 ", dismissPolicy(LiveActivityDismissPolicyKind.AFTER_SECONDS, null),
            "only to the AFTER_SECONDS", dismissPolicy(LiveActivityDismissPolicyKind.IMMEDIATE, 30),
            "needs a kind", dismissPolicy(null, null)
        );
        policies.forEach((fragment, policy) -> {
            EndLiveActivityInput end = validEnd();
            end.setDismissPolicy(policy);
            assertRejected(dashx.endLiveActivity(end), fragment.trim());
        });

        EndLiveActivityInput blankKey = validEnd();
        blankKey.setActivityKey("");
        assertRejected(dashx.endLiveActivity(blankKey), "activityKey");
        assertRejected(dashx.getLiveActivity(null, " ", null), "exactly one");
        assertRejected(
            dashx.getLiveActivity("11111111-1111-4111-8111-111111111111", "order_1", null),
            "exactly one"
        );
    }
}
