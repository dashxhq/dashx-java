package com.dashx.graphql;

import com.dashx.DashXGraphQLClient;
import com.dashx.graphql.generated.types.AggregateResponse;
import com.dashx.graphql.generated.types.EndLiveActivityInput;
import com.dashx.graphql.generated.types.LiveActivity;
import com.dashx.graphql.generated.types.StartLiveActivityInput;
import com.dashx.graphql.generated.types.UpdateLiveActivityInput;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;

/**
 * Service class for Live Activities (iOS) and Live Updates (Android).
 *
 * <p>Starting, updating and ending an activity are server operations, authenticated with the
 * workspace key pair. DashX stores each revision and delivers it to the recipients' devices
 * asynchronously, so a returned activity means the revision was accepted, not yet delivered.
 */
public class LiveActivityService {

    private final DashXGraphQLClient client;
    private final String fullLiveActivityProjection;

    /**
     * Constructs a new LiveActivityService with the specified GraphQL client.
     *
     * @param client the GraphQL client to use for executing queries and mutations
     */
    public LiveActivityService(DashXGraphQLClient client) {
        this.client = client;
        this.fullLiveActivityProjection =
            """
            {
                id
                workspaceId
                environmentId
                apnsIntegrationId
                fcmIntegrationId
                activityKey
                activityType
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
                createdAt
                updatedAt
            }
            """;
    }

    /**
     * Starts a Live Activity for its recipients' devices.
     *
     * @param input the start input
     * @return a Mono that emits the started LiveActivity
     */
    public Mono<LiveActivity> startLiveActivity(StartLiveActivityInput input) {
        return mutate("StartLiveActivity", "startLiveActivity", input);
    }

    /**
     * Pushes a new state to the running Live Activity with the input's activity key.
     *
     * @param input the update input
     * @return a Mono that emits the updated LiveActivity
     */
    public Mono<LiveActivity> updateLiveActivity(UpdateLiveActivityInput input) {
        return mutate("UpdateLiveActivity", "updateLiveActivity", input);
    }

    /**
     * Ends the running Live Activity with the input's activity key.
     *
     * @param input the end input
     * @return a Mono that emits the ended LiveActivity
     */
    public Mono<LiveActivity> endLiveActivity(EndLiveActivityInput input) {
        return mutate("EndLiveActivity", "endLiveActivity", input);
    }

    /**
     * Fetches a Live Activity by its id, or by its activity key (the key's running activity, or
     * its latest run once none is running).
     *
     * @param id the activity id, or null to look it up by key
     * @param activityKey the activity key, or null to look it up by id
     * @param targetEnvironment optional target environment identifier to scope the query
     * @return a Mono that emits the LiveActivity
     */
    public Mono<LiveActivity> getLiveActivity(
        String id,
        String activityKey,
        String targetEnvironment
    ) {
        String query =
            "query GetLiveActivity($id: UUID, $activityKey: String, $targetEnvironment: String) { liveActivity(id: $id, activityKey: $activityKey, targetEnvironment: $targetEnvironment) " +
            this.fullLiveActivityProjection +
            " }";

        Map<String, Object> variables = new HashMap<>();
        if (id != null && !id.isBlank()) variables.put("id", id);
        if (activityKey != null && !activityKey.isBlank()) variables.put("activityKey", activityKey);
        if (targetEnvironment != null) variables.put(
            "targetEnvironment",
            targetEnvironment
        );

        return client
            .execute(query, variables)
            .map(response ->
                response.extractValueAsObject("liveActivity", LiveActivity.class)
            );
    }

    /**
     * Lists Live Activities with optional filtering, ordering, and pagination.
     *
     * @param filter optional filter criteria
     * @param order optional ordering criteria
     * @param limit optional maximum number of results
     * @param page optional page number for pagination
     * @param targetEnvironment optional target environment identifier to scope the query
     * @return a Mono that emits the matching Live Activities
     */
    public Mono<List<LiveActivity>> listLiveActivities(
        Map<String, Object> filter,
        List<Map<String, Object>> order,
        Integer limit,
        Integer page,
        String targetEnvironment
    ) {
        String query =
            "query ListLiveActivities($filter: JSON, $order: [JSON!], $limit: Int, $page: Int, $targetEnvironment: String) { liveActivitiesList(filter: $filter, order: $order, limit: $limit, page: $page, targetEnvironment: $targetEnvironment) " +
            this.fullLiveActivityProjection +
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
            LiveActivity[] activities = response.extractValueAsObject(
                "liveActivitiesList",
                LiveActivity[].class
            );
            return activities != null ? List.of(activities) : List.of();
        });
    }

    /**
     * Counts Live Activities matching the provided filter.
     *
     * @param filter optional filter criteria
     * @param targetEnvironment optional target environment identifier to scope the query
     * @return a Mono that emits an AggregateResponse with the count of matching activities
     */
    public Mono<AggregateResponse> aggregateLiveActivities(
        Map<String, Object> filter,
        String targetEnvironment
    ) {
        String query =
            "query AggregateLiveActivities($filter: JSON, $targetEnvironment: String) { liveActivitiesAggregate(filter: $filter, targetEnvironment: $targetEnvironment) { count } }";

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
                    "liveActivitiesAggregate",
                    AggregateResponse.class
                )
            );
    }

    private Mono<LiveActivity> mutate(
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
            this.fullLiveActivityProjection +
            " }";

        return client
            .execute(query, Map.of("input", input))
            .map(response ->
                response.extractValueAsObject(field, LiveActivity.class)
            );
    }
}
