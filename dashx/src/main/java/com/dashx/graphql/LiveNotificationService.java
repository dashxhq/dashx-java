package com.dashx.graphql;

import com.dashx.DashXGraphQLClient;
import com.dashx.graphql.generated.types.AggregateResponse;
import com.dashx.graphql.generated.types.EndLiveNotificationInput;
import com.dashx.graphql.generated.types.LiveNotification;
import com.dashx.graphql.generated.types.StartLiveNotificationInput;
import com.dashx.graphql.generated.types.UpdateLiveNotificationInput;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;

/**
 * Service class for Live Notifications.
 *
 * <p>Starting, updating and ending a Live Notification are server operations, authenticated
 * with the workspace key pair. DashX stores each revision and delivers it to the recipients'
 * devices asynchronously, so a returned Live Notification means the revision was accepted, not
 * yet delivered.
 */
public class LiveNotificationService {

    private final DashXGraphQLClient client;
    private final String fullLiveNotificationProjection;

    /**
     * Constructs a new LiveNotificationService with the specified GraphQL client.
     *
     * @param client the GraphQL client to use for executing queries and mutations
     */
    public LiveNotificationService(DashXGraphQLClient client) {
        this.client = client;
        this.fullLiveNotificationProjection =
            """
            {
                id
                workspaceId
                environmentId
                apnsIntegrationId
                fcmIntegrationId
                notificationKey
                notificationType
                status
                sequence
                stateTimestamp
                attributes
                currentState
                iosOverrides
                androidOverrides
                apnsChannelId
                staleAt
                dismissAt
                startedAt
                endedAt
                expiresAt
                dismissalScope
                dismissalHoldSeconds
                presence
                createdAt
                updatedAt
            }
            """;
    }

    /**
     * Starts a Live Notification for its recipients' devices.
     *
     * @param input the start input
     * @return a Mono that emits the started LiveNotification
     */
    public Mono<LiveNotification> startLiveNotification(StartLiveNotificationInput input) {
        return mutate("StartLiveNotification", "startLiveNotification", input);
    }

    /**
     * Pushes a new state to the running Live Notification with the input's notification key.
     *
     * @param input the update input
     * @return a Mono that emits the updated LiveNotification
     */
    public Mono<LiveNotification> updateLiveNotification(UpdateLiveNotificationInput input) {
        return mutate("UpdateLiveNotification", "updateLiveNotification", input);
    }

    /**
     * Ends the running Live Notification with the input's notification key.
     *
     * @param input the end input
     * @return a Mono that emits the ended LiveNotification
     */
    public Mono<LiveNotification> endLiveNotification(EndLiveNotificationInput input) {
        return mutate("EndLiveNotification", "endLiveNotification", input);
    }

    /**
     * Fetches a Live Notification by its id, or by its notification key (the key's running Live
     * Notification, or its latest run once none is running).
     *
     * @param id the Live Notification id, or null to look it up by key
     * @param notificationKey the notification key, or null to look it up by id
     * @param targetEnvironment optional target environment identifier to scope the query
     * @return a Mono that emits the LiveNotification
     */
    public Mono<LiveNotification> getLiveNotification(
        String id,
        String notificationKey,
        String targetEnvironment
    ) {
        String query =
            "query GetLiveNotification($id: UUID, $notificationKey: String, $targetEnvironment: String) { liveNotification(id: $id, notificationKey: $notificationKey, targetEnvironment: $targetEnvironment) " +
            this.fullLiveNotificationProjection +
            " }";

        Map<String, Object> variables = new HashMap<>();
        if (id != null && !id.isBlank()) variables.put("id", id);
        if (notificationKey != null && !notificationKey.isBlank()) variables.put("notificationKey", notificationKey);
        if (targetEnvironment != null) variables.put(
            "targetEnvironment",
            targetEnvironment
        );

        return client
            .execute(query, variables)
            .map(response ->
                response.extractValueAsObject("liveNotification", LiveNotification.class)
            );
    }

    /**
     * Lists Live Notifications with optional filtering, ordering, and pagination.
     *
     * @param filter optional filter criteria
     * @param order optional ordering criteria
     * @param limit optional maximum number of results
     * @param page optional page number for pagination
     * @param targetEnvironment optional target environment identifier to scope the query
     * @return a Mono that emits the matching Live Notifications
     */
    public Mono<List<LiveNotification>> listLiveNotifications(
        Map<String, Object> filter,
        List<Map<String, Object>> order,
        Integer limit,
        Integer page,
        String targetEnvironment
    ) {
        String query =
            "query ListLiveNotifications($filter: JSON, $order: [JSON!], $limit: Int, $page: Int, $targetEnvironment: String) { liveNotificationsList(filter: $filter, order: $order, limit: $limit, page: $page, targetEnvironment: $targetEnvironment) " +
            this.fullLiveNotificationProjection +
            " }";

        Map<String, Object> variables = new HashMap<>();
        if (filter != null) variables.put("filter", filter);
        if (order != null) variables.put("order", order);
        if (limit != null) variables.put("limit", limit);
        if (page != null) variables.put("page", page);
        if (targetEnvironment != null) variables.put(
            "targetEnvironment",
            targetEnvironment
        );

        return client.execute(query, variables).map(response -> {
            LiveNotification[] notifications = response.extractValueAsObject(
                "liveNotificationsList",
                LiveNotification[].class
            );
            return notifications != null ? List.of(notifications) : List.of();
        });
    }

    /**
     * Counts Live Notifications matching the provided filter.
     *
     * @param filter optional filter criteria
     * @param targetEnvironment optional target environment identifier to scope the query
     * @return a Mono that emits an AggregateResponse with the count of matching Live Notifications
     */
    public Mono<AggregateResponse> aggregateLiveNotifications(
        Map<String, Object> filter,
        String targetEnvironment
    ) {
        String query =
            "query AggregateLiveNotifications($filter: JSON, $targetEnvironment: String) { liveNotificationsAggregate(filter: $filter, targetEnvironment: $targetEnvironment) { count } }";

        Map<String, Object> variables = new HashMap<>();
        if (filter != null) variables.put("filter", filter);
        if (targetEnvironment != null) variables.put(
            "targetEnvironment",
            targetEnvironment
        );

        return client
            .execute(query, variables)
            .map(response ->
                response.extractValueAsObject(
                    "liveNotificationsAggregate",
                    AggregateResponse.class
                )
            );
    }

    private Mono<LiveNotification> mutate(
        String operationName,
        String field,
        Object input
    ) {
        String query =
            "mutation " +
            operationName +
            "($input: " +
            operationName +
            "Input!) { " +
            field +
            "(input: $input) " +
            this.fullLiveNotificationProjection +
            " }";

        return client
            .execute(query, Map.of("input", input))
            .map(response ->
                response.extractValueAsObject(field, LiveNotification.class)
            );
    }
}
