package com.dashx;

import com.dashx.exception.DashXConfigurationException;
import com.dashx.exception.DashXValidationException;
import com.dashx.graphql.AccountService;
import com.dashx.graphql.AssetService;
import com.dashx.graphql.BroadcastService;
import com.dashx.graphql.ConversationService;
import com.dashx.exception.DashXException;
import com.dashx.graphql.EventService;
import com.dashx.graphql.GroupService;
import com.dashx.graphql.IssueActivityService;
import com.dashx.graphql.IssueService;
import com.dashx.graphql.KeysetPager;
import com.dashx.graphql.LiveNotificationService;
import com.dashx.graphql.RecordService;
import com.dashx.graphql.generated.types.Account;
import com.dashx.graphql.generated.types.AccountKind;
import com.dashx.graphql.generated.types.AggregateResponse;
import com.dashx.graphql.generated.types.Asset;
import com.dashx.graphql.generated.types.Broadcast;
import com.dashx.graphql.generated.types.Conversation;
import com.dashx.graphql.generated.types.CreateBroadcastInput;
import com.dashx.graphql.generated.types.CreateIssueInput;
import com.dashx.graphql.generated.types.EndLiveNotificationInput;
import com.dashx.graphql.generated.types.IdentifyAccountInput;
import com.dashx.graphql.generated.types.Issue;
import com.dashx.graphql.generated.types.LiveNotification;
import com.dashx.graphql.generated.types.SearchRecordsInput;
import com.dashx.graphql.generated.types.StartInAppChatConversationInput;
import com.dashx.graphql.generated.types.StartLiveNotificationInput;
import com.dashx.graphql.generated.types.TrackEventInput;
import com.dashx.graphql.generated.types.TrackEventResponse;
import com.dashx.graphql.generated.types.UpdateLiveNotificationInput;
import com.dashx.graphql.generated.types.UpsertIssueInput;
import com.dashx.graphql.generated.types.Group;
import com.dashx.graphql.utils.SearchRecordsOptions;
import com.dashx.graphql.utils.UpdateIssueInput;
import com.dashx.model.IssueActivity;
import io.jsonwebtoken.Jwts;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

public class DashX {

    private static final Logger logger = LoggerFactory.getLogger(DashX.class);
    private static final ConcurrentHashMap<String, DashX> instances =
        new ConcurrentHashMap<>();

    private final String instanceName;

    // Setup variables
    private String baseUrl;
    private String publicKey;
    private String privateKey;
    private String targetEnvironment;
    private DashXConfig config;

    // Account variables
    private volatile String accountAnonymousUid;
    private volatile String accountUid;

    private DashXGraphQLClient graphqlClient;

    // Cached service instances
    private AccountService accountService;
    private AssetService assetService;
    private EventService eventService;
    private RecordService recordService;
    private IssueService issueService;
    private BroadcastService broadcastService;
    private ConversationService conversationService;
    private GroupService groupService;
    private IssueActivityService issueActivityService;
    private LiveNotificationService liveNotificationService;

    private DashX(String instanceName) {
        this.instanceName = instanceName;
    }

    public static DashX getInstance() {
        return getInstance("default");
    }

    public static DashX getInstance(String instanceName) {
        return instances.computeIfAbsent(instanceName, DashX::new);
    }

    /**
     * Removes a named instance, closing its resources.
     *
     * @param instanceName the name of the instance to remove
     */
    public static void removeInstance(String instanceName) {
        DashX instance = instances.remove(instanceName);
        if (instance != null) {
            instance.close();
        }
    }

    /**
     * Removes all instances and closes their resources.
     * Primarily useful for testing.
     */
    public static void resetInstances() {
        instances.values().forEach(DashX::close);
        instances.clear();
    }

    public void configure(DashXConfig config) {
        if (config == null) {
            throw new DashXValidationException("Configuration cannot be null");
        }
        init(config);
    }

    private void init(DashXConfig config) {
        // Close previous client resources if reconfiguring
        close();

        this.config = config;
        this.baseUrl = config.getBaseUrl();
        this.publicKey = config.getPublicKey();
        this.privateKey = config.getPrivateKey();
        this.targetEnvironment = config.getTargetEnvironment();

        this.graphqlClient = createGraphqlClient();

        // Initialize all services eagerly (they are lightweight)
        this.accountService = new AccountService(graphqlClient);
        this.assetService = new AssetService(graphqlClient);
        this.eventService = new EventService(graphqlClient);
        this.recordService = new RecordService(graphqlClient);
        this.issueService = new IssueService(graphqlClient);
        this.broadcastService = new BroadcastService(graphqlClient);
        this.conversationService = new ConversationService(graphqlClient);
        this.groupService = new GroupService(graphqlClient);
        this.liveNotificationService = new LiveNotificationService(graphqlClient);
        this.issueActivityService = new IssueActivityService(
            graphqlClient,
            accountService,
            groupService
        );
    }

    private DashXGraphQLClient createGraphqlClient() {
        try {
            MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
            if (publicKey != null) {
                headers.add("X-Public-Key", publicKey);
            }
            if (privateKey != null) {
                headers.add("X-Private-Key", privateKey);
            }
            if (targetEnvironment != null) {
                headers.add("X-Target-Environment", targetEnvironment);
            }

            String url = baseUrl != null ? baseUrl : Constants.DEFAULT_BASE_URL;
            return new DashXGraphQLClient(
                new URI(url).toURL(),
                headers,
                config
            );
        } catch (URISyntaxException | MalformedURLException e) {
            throw new DashXConfigurationException("Invalid URL", e);
        }
    }

    /**
     * Ensures the client has been configured before use.
     *
     * @throws DashXConfigurationException if configure() has not been called
     */
    private void ensureConfigured() {
        if (graphqlClient == null) {
            throw new DashXConfigurationException(
                "DashX client is not configured. Call configure() before using the client."
            );
        }
    }

    /**
     * Closes resources held by this instance, including the underlying connection pool.
     */
    public void close() {
        if (graphqlClient != null) {
            graphqlClient.close();
            graphqlClient = null;
        }
    }

    private String generateAccountAnonymousUid() {
        return UUID.randomUUID().toString();
    }

    public String getInstanceName() {
        return instanceName;
    }

    /**
     * Identifies a user with the provided options.
     *
     * @param options User identification options
     * @return A CompletableFuture that will be completed with the identification result or
     *         completed exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<Account> identify(Map<String, Object> options) {
        if (options == null) {
            CompletableFuture<Account> future = new CompletableFuture<>();

            future.completeExceptionally(
                new DashXValidationException(
                    "'identify' cannot be called with null, please pass options of type 'object'."
                )
            );

            return future;
        }

        ensureConfigured();

        String uid = options.containsKey(Constants.UserAttributes.UID)
            ? (String) options.get(Constants.UserAttributes.UID)
            : this.accountUid;

        String anonymousUid;

        if (options.containsKey(Constants.UserAttributes.ANONYMOUS_UID)) {
            anonymousUid = (String) options.get(
                Constants.UserAttributes.ANONYMOUS_UID
            );
        } else if (this.accountAnonymousUid != null) {
            anonymousUid = this.accountAnonymousUid;
        } else if (uid == null) {
            anonymousUid = generateAccountAnonymousUid();
        } else {
            anonymousUid = null;
        }

        IdentifyAccountInput input = IdentifyAccountInput.newBuilder()
            .uid(uid)
            .anonymousUid(anonymousUid)
            .email((String) options.get(Constants.UserAttributes.EMAIL))
            .phone((String) options.get(Constants.UserAttributes.PHONE))
            .name((String) options.get(Constants.UserAttributes.NAME))
            .firstName(
                (String) options.get(Constants.UserAttributes.FIRST_NAME)
            )
            .lastName((String) options.get(Constants.UserAttributes.LAST_NAME))
            .build();

        logger.debug(
            "Identifying account with uid: '{}', anonymousUid: '{}'",
            uid,
            anonymousUid
        );
        return accountService
            .identifyAccount(input)
            .toFuture()
            .thenApply(account -> {
                this.accountUid = account.getUid();
                this.accountAnonymousUid = account.getAnonymousUid();
                return account;
            });
    }

    /**
     * Tracks an event for a user.
     *
     * @param event The event name (event type)
     * @param uid Optional user ID
     * @param data Optional event data
     * @return A CompletableFuture that will be completed with the tracking result or completed
     *         exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<TrackEventResponse> track(
        String event,
        String uid,
        Map<String, Object> data
    ) {
        if (event == null || event.trim().isEmpty()) {
            CompletableFuture<TrackEventResponse> future =
                new CompletableFuture<>();
            future.completeExceptionally(
                new DashXValidationException(
                    "Event name cannot be null or empty"
                )
            );
            return future;
        }

        ensureConfigured();

        // Use the passed uid or else use the identified uid,
        // and if that's null too, use the anonymous uid if present,
        // and if that's null too, generate a random uuid.
        // Also, make sure to pass anonymous uid as null if a uid is present.
        String accUid = uid != null ? uid : accountUid;
        String accAnonUid = accountAnonymousUid;

        if (accUid == null) {
            if (accAnonUid == null) {
                accAnonUid = generateAccountAnonymousUid();
            }
        } else {
            accAnonUid = null;
        }

        TrackEventInput input = TrackEventInput.newBuilder()
            .event(event)
            .accountUid(accUid)
            .accountAnonymousUid(accAnonUid)
            .data(data)
            .build();

        logger.debug(
            "Tracking event '{}' for uid: '{}', anonymousUid: '{}'",
            event,
            accUid,
            accAnonUid
        );
        return eventService.trackEvent(input).toFuture();
    }

    public CompletableFuture<TrackEventResponse> track(
        String event,
        Map<String, Object> data
    ) {
        return track(event, null, data);
    }

    public CompletableFuture<TrackEventResponse> track(
        String event,
        String uid
    ) {
        return track(event, uid, null);
    }

    public CompletableFuture<TrackEventResponse> track(String event) {
        return track(event, null, null);
    }

    /**
     * Lists assets with optional filtering and pagination.
     *
     * @param filter Optional filter criteria
     * @param order Optional ordering criteria
     * @param limit Optional maximum number of results
     * @param page Optional page number for pagination
     * @return A CompletableFuture that will be completed with the list of assets or completed
     * exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<List<Asset>> listAssets(
        Map<String, Object> filter,
        List<Map<String, Object>> order,
        Integer limit,
        Integer page
    ) {
        ensureConfigured();

        logger.debug(
            "Listing assets with filter: {}, limit: {}, page: {}",
            filter,
            limit,
            page
        );
        return assetService.listAssets(filter, order, limit, page).toFuture();
    }

    public CompletableFuture<List<Asset>> listAssets(
        Map<String, Object> filter
    ) {
        return listAssets(filter, null, null, null);
    }

    public CompletableFuture<List<Asset>> listAssets(
        Map<String, Object> filter,
        List<Map<String, Object>> order
    ) {
        return listAssets(filter, order, null, null);
    }

    public CompletableFuture<List<Asset>> listAssets() {
        return listAssets(null, null, null, null);
    }

    /**
     * Get asset with a given id
     *
     * @param id The id of the asset to get
     * @return A CompletableFuture that will be completed with the asset or completed
     * exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<Asset> getAsset(String id) {
        if (id == null || id.trim().isEmpty()) {
            CompletableFuture<Asset> future = new CompletableFuture<>();
            future.completeExceptionally(
                new DashXValidationException("Asset ID cannot be null or empty")
            );
            return future;
        }

        ensureConfigured();

        logger.debug("Getting asset with id: '{}'", id);
        return assetService.getAsset(id).toFuture();
    }

    /**
     * Searches records for a given resource with optional search parameters.
     *
     * @param resource The resource identifier to search (e.g., "users", "products")
     * @param options Optional search parameters like filters, sorting, pagination
     * @return A CompletableFuture that will be completed with the search results or completed
     *         exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<List<Map<String, Object>>> searchRecords(
        String resource,
        SearchRecordsOptions options
    ) {
        if (resource == null || resource.trim().isEmpty()) {
            CompletableFuture<List<Map<String, Object>>> future =
                new CompletableFuture<>();
            future.completeExceptionally(
                new DashXValidationException("Resource cannot be null or empty")
            );
            return future;
        }

        ensureConfigured();

        // Use default options if null
        if (options == null) {
            options = SearchRecordsOptions.newBuilder().build();
        }

        SearchRecordsInput input = SearchRecordsInput.newBuilder()
            .resource(resource)
            .filter(options.getFilter())
            .order(options.getOrder())
            .limit(options.getLimit())
            .page(options.getPage())
            .preview(options.getPreview())
            .language(options.getLanguage())
            .fields(options.getFields())
            .include(options.getInclude())
            .exclude(options.getExclude())
            .build();

        logger.debug(
            "Searching records for resource: '{}' with filter: {}",
            resource,
            options.getFilter()
        );
        return recordService.searchRecords(input).toFuture();
    }

    public CompletableFuture<List<Map<String, Object>>> searchRecords(
        String resource
    ) {
        return searchRecords(resource, null);
    }

    /**
     * Creates a new issue.
     *
     * @param input The input data for creating the issue.
     * @return A CompletableFuture that will be completed with the created issue or completed
     *         exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<Issue> createIssue(CreateIssueInput input) {
        if (input == null) {
            CompletableFuture<Issue> future = new CompletableFuture<>();
            future.completeExceptionally(
                new DashXValidationException("CreateIssueInput cannot be null")
            );
            return future;
        }

        ensureConfigured();

        logger.debug("Creating issue");
        return issueService.createIssue(input).toFuture();
    }

    /**
     * Creates a new issue or updates an existing one. The specific behavior (create vs. update)
     * might depend on the presence of an idempotency key or an ID in the input.
     *
     * @param input The input data for upserting the issue.
     * @return A CompletableFuture that will be completed with the upserted issue or completed
     *         exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<Issue> upsertIssue(UpsertIssueInput input) {
        if (input == null) {
            CompletableFuture<Issue> future = new CompletableFuture<>();
            future.completeExceptionally(
                new DashXValidationException("UpsertIssueInput cannot be null")
            );
            return future;
        }

        ensureConfigured();

        logger.debug("Upserting issue");
        return issueService.upsertIssue(input).toFuture();
    }

    /**
     * Updates one issue by id, sending only the fields set on {@code input}. Unlike
     * {@link #upsertIssue}, this can clear fields (e.g. {@code clearAssignee()}), and can change
     * the assignee and status in the same call.
     *
     * @param input The partial update, built with {@link UpdateIssueInput#newBuilder(String)}.
     * @return A CompletableFuture that will be completed with the updated issue or completed
     *         exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<Issue> updateIssue(UpdateIssueInput input) {
        if (input == null) {
            return failedFuture(
                new DashXValidationException("UpdateIssueInput cannot be null")
            );
        }

        ensureConfigured();

        logger.debug(
            "Updating issue '{}' fields {}",
            input.getId(),
            input.getChanges().keySet()
        );
        return issueService.updateIssue(input).toFuture();
    }

    /**
     * Fetches an issue's full history, oldest first, with the records each entry references
     * resolved: the actor, and for assignee, status, group and requester changes the "from" and
     * "to" objects (e.g. {@link IssueActivity#getToAssignee()}). Entries from private-key writes
     * name the key pair's account as the actor.
     *
     * @param issueId The issue id.
     * @return A CompletableFuture with the resolved entries, or completed exceptionally if there
     *         are GraphQL errors or execution errors, or with a {@link DashXException} if the
     *         history has 5,000 or more entries (never a partial list).
     */
    public CompletableFuture<List<IssueActivity>> getIssueActivity(
        String issueId
    ) {
        if (isBlank(issueId)) {
            return failedFuture(
                new DashXValidationException("Issue ID cannot be null or empty")
            );
        }

        ensureConfigured();

        return issueActivityService.getIssueActivity(issueId).toFuture();
    }

    /**
     * Lists accounts: workspace members and service accounts, plus the target environment's
     * users and visitors. Filter by column (e.g. {@code {"email": {"eq": "..."}}}) or by group
     * membership ({@code {"groupId": {"eq": "<uuid>"}}}).
     */
    public CompletableFuture<List<Account>> listAccounts(
        Map<String, Object> filter,
        List<Map<String, Object>> order,
        Integer limit,
        Integer page
    ) {
        ensureConfigured();

        return accountService
            .listAccounts(filter, order, limit, page)
            .toFuture();
    }

    public CompletableFuture<List<Account>> listAccounts(
        Map<String, Object> filter
    ) {
        return listAccounts(filter, null, null, null);
    }

    /**
     * Finds the workspace member (an agent who can be an assignee) with this exact email.
     * Users or visitors sharing the email are ignored.
     *
     * @param email The member's email; matched exactly.
     * @return A CompletableFuture with the member, or empty if no member has that email.
     */
    public CompletableFuture<Optional<Account>> findMemberByEmail(String email) {
        if (isBlank(email)) {
            return failedFuture(
                new DashXValidationException("Email cannot be null or empty")
            );
        }

        ensureConfigured();

        // Filter on kind in the query: users and visitors can share the email, and any number of
        // them could come back ahead of the member.
        Map<String, Object> filter = Map.of(
            "email",
            Map.of("eq", email.trim()),
            "kind",
            Map.of("eq", AccountKind.MEMBER.name())
        );
        return accountService
            .listAccounts(filter, null, 1, null)
            .map(accounts -> accounts.stream().findFirst())
            .toFuture();
    }

    private static final int GROUP_MEMBERS_PAGE_SIZE = 100;
    private static final int GROUP_MEMBERS_MAX_PAGES = 50;

    /**
     * Lists every member of a group, e.g. the agents an issue in that group can be assigned to.
     *
     * @param groupIdOrName The group's id, or its exact name among member groups.
     * @return A CompletableFuture with the group's members. Completes exceptionally with a
     *         {@link DashXException} if no member group has that id or name, the id belongs to a
     *         user or visitor group, more than one member group has the name, or the group has
     *         5,000 or more members (never a partial list).
     */
    public CompletableFuture<List<Account>> listGroupMembers(
        String groupIdOrName
    ) {
        if (isBlank(groupIdOrName)) {
            return failedFuture(
                new DashXValidationException(
                    "Group id or name cannot be null or empty"
                )
            );
        }

        ensureConfigured();

        // Look the group up by id too, not just by name: a user or visitor group's id must not
        // list non-member accounts as assignable agents.
        String key = groupIdOrName.trim();
        boolean byId = UUID_PATTERN.matcher(key).matches();
        Mono<String> groupId = groupService
            .listGroups(Map.of(byId ? "id" : "name", Map.of("eq", key)), null, null, null)
            .map(groups -> resolveMemberGroupId(key, byId, groups));

        KeysetPager<Account> pager = new KeysetPager<>(
            "Group members",
            GROUP_MEMBERS_PAGE_SIZE,
            GROUP_MEMBERS_MAX_PAGES,
            Account::getId,
            Account::getCreatedAt,
            (filter, order, limit) -> accountService.listAccounts(filter, order, limit, null)
        );
        return groupId
            .flatMap(id -> pager.fetchAll(Map.of("groupId", Map.of("eq", id))))
            .toFuture();
    }

    private static final Pattern UUID_PATTERN =
        Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
        );

    static String resolveMemberGroupId(String key, boolean byId, List<Group> groups) {
        List<Group> memberGroups = groups
            .stream()
            .filter(group -> group.getAccountKind() == AccountKind.MEMBER)
            .toList();
        if (memberGroups.isEmpty()) {
            if (byId && !groups.isEmpty()) {
                throw new DashXException(
                    "Group " + key + " holds " + groups.get(0).getAccountKind() +
                    " accounts, not members"
                );
            }
            throw new DashXException(
                "No member group " + (byId ? "with id " : "named ") + "'" + key + "'"
            );
        }
        if (memberGroups.size() > 1) {
            throw new DashXException(
                "More than one member group is named '" + key + "'; pass the group id instead"
            );
        }
        return memberGroups.get(0).getId();
    }

    private static <T> CompletableFuture<T> failedFuture(Throwable error) {
        CompletableFuture<T> future = new CompletableFuture<>();
        future.completeExceptionally(error);
        return future;
    }

    /**
     * Starts (or idempotently re-finds) an In-App Chat conversation for a visitor.
     *
     * <p>This is a <strong>server-only</strong> operation. DashX rejects identity-token callers,
     * so conversations are created by your backend with the workspace key pair and the resulting
     * conversation id is handed to the visitor's client, which then reads and sends within it.
     *
     * <p>{@code identityId} and {@code accountUid} are both required and are <em>different</em>
     * values: {@code identityId} is the workspace-side Chat Identity (which chat surface the
     * conversation belongs to), while {@code accountUid} is the visitor's own account uid in the
     * target environment (who owns it). The uid is matched verbatim against an existing account —
     * it is never created — so an unknown uid fails rather than silently creating an account.
     *
     * <p>Retries of one logical start must reuse the same {@code clientIdempotencyKey} (and, when
     * seeding a first message, the same {@code clientMessageId} and {@code content}); DashX then
     * returns the same conversation instead of creating a duplicate.
     *
     * @param input The input data for starting the conversation.
     * @return A CompletableFuture completed with the created or re-found conversation — its
     *         {@code getId()} is the conversation id — or completed exceptionally on validation,
     *         GraphQL or execution errors.
     */
    public CompletableFuture<Conversation> startInAppChatConversation(
        StartInAppChatConversationInput input
    ) {
        try {
            validateStartInAppChatConversationInput(input);
        } catch (DashXValidationException e) {
            CompletableFuture<Conversation> future = new CompletableFuture<>();
            future.completeExceptionally(e);
            return future;
        }

        ensureConfigured();

        logger.debug("Starting In-App Chat conversation");
        return conversationService.startInAppChatConversation(input).toFuture();
    }

    /**
     * Edge validation for {@link #startInAppChatConversation}, kept as a pure function so it is
     * testable without a configured client or a network call.
     *
     * <p>Every rule here mirrors one the DashX operation enforces; the point is a named, immediate
     * failure instead of a round trip. The server remains authoritative — this must never be
     * *stricter* than the server, or it would reject requests DashX would have accepted.
     *
     * @param input the input to validate
     * @throws DashXValidationException if the input cannot possibly be accepted
     */
    static void validateStartInAppChatConversationInput(
        StartInAppChatConversationInput input
    ) {
        if (input == null) {
            throw new DashXValidationException(
                "StartInAppChatConversationInput cannot be null"
            );
        }
        if (isBlank(input.getIdentityId())) {
            throw new DashXValidationException(
                "identityId (the workspace Chat Identity) is required"
            );
        }
        if (isBlank(input.getAccountUid())) {
            throw new DashXValidationException(
                "accountUid (the visitor's account uid) is required"
            );
        }
        if (isBlank(input.getClientIdempotencyKey())) {
            throw new DashXValidationException(
                "clientIdempotencyKey is required"
            );
        }
        if (input.getContent() != null && isBlank(input.getClientMessageId())) {
            throw new DashXValidationException(
                "clientMessageId is required when content is provided"
            );
        }
        // `data` and `issueProperties` both ride the first message, so a content-less start would
        // silently drop them. The server's two checks are deliberately ASYMMETRIC and this mirrors
        // them exactly: it tests `data.is_some()` on the RAW option, but tests `issueProperties`
        // after normalization, where an EMPTY object counts as omitted. So `{}` properties on a
        // content-less start is valid, while `{}` data is not. Treating both alike here would
        // reject a request DashX accepts.
        boolean hasIssueProperties =
            input.getIssueProperties() != null &&
            !input.getIssueProperties().isEmpty();
        if (
            input.getContent() == null &&
            (input.getData() != null || hasIssueProperties)
        ) {
            throw new DashXValidationException(
                "content (and clientMessageId) is required when data or issueProperties is supplied"
            );
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * Fetches a single issue by its id.
     *
     * @param id The id of the issue to fetch
     * @return A CompletableFuture that will be completed with the issue or completed
     *         exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<Issue> getIssue(String id) {
        if (id == null || id.trim().isEmpty()) {
            CompletableFuture<Issue> future = new CompletableFuture<>();
            future.completeExceptionally(
                new DashXValidationException("Issue ID cannot be null or empty")
            );
            return future;
        }

        ensureConfigured();

        logger.debug("Getting issue with id: '{}'", id);
        return issueService.getIssue(id).toFuture();
    }

    /**
     * Lists issues with optional filtering, ordering, and pagination.
     *
     * @param filter Optional filter criteria
     * @param order Optional ordering criteria
     * @param limit Optional maximum number of results
     * @param page Optional page number for pagination
     * @param targetEnvironment Optional target environment identifier to scope the query
     * @return A CompletableFuture that will be completed with the list of issues or completed
     *         exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<List<Issue>> listIssues(
        Map<String, Object> filter,
        List<Map<String, Object>> order,
        Integer limit,
        Integer page,
        String targetEnvironment
    ) {
        ensureConfigured();

        logger.debug(
            "Listing issues with filter: {}, limit: {}, page: {}",
            filter,
            limit,
            page
        );
        return issueService
            .listIssues(filter, order, limit, page, targetEnvironment)
            .toFuture();
    }

    public CompletableFuture<List<Issue>> listIssues(
        Map<String, Object> filter,
        List<Map<String, Object>> order,
        Integer limit,
        Integer page
    ) {
        return listIssues(filter, order, limit, page, null);
    }

    public CompletableFuture<List<Issue>> listIssues(
        Map<String, Object> filter,
        List<Map<String, Object>> order
    ) {
        return listIssues(filter, order, null, null, null);
    }

    public CompletableFuture<List<Issue>> listIssues(
        Map<String, Object> filter
    ) {
        return listIssues(filter, null, null, null, null);
    }

    public CompletableFuture<List<Issue>> listIssues() {
        return listIssues(null, null, null, null, null);
    }

    /**
     * Counts issues matching the provided filter.
     *
     * @param filter Optional filter criteria
     * @param targetEnvironment Optional target environment identifier to scope the query
     * @return A CompletableFuture that will be completed with the aggregate response containing
     *         the count of matching issues, or completed exceptionally if there are GraphQL errors
     *         or execution errors.
     */
    public CompletableFuture<AggregateResponse> aggregateIssues(
        Map<String, Object> filter,
        String targetEnvironment
    ) {
        ensureConfigured();

        logger.debug("Aggregating issues with filter: {}", filter);
        return issueService
            .aggregateIssues(filter, targetEnvironment)
            .toFuture();
    }

    public CompletableFuture<AggregateResponse> aggregateIssues(
        Map<String, Object> filter
    ) {
        return aggregateIssues(filter, null);
    }

    public CompletableFuture<AggregateResponse> aggregateIssues() {
        return aggregateIssues(null, null);
    }

    /**
     * Creates a new broadcast using the CreateBroadcast mutation.
     *
     * @param input The input data for creating the broadcast.
     * @return A CompletableFuture that will be completed with the created Broadcast or completed
     *         exceptionally if there are GraphQL errors or execution errors.
     */
    public CompletableFuture<Broadcast> sendBroadcast(
        CreateBroadcastInput input
    ) {
        if (input == null) {
            CompletableFuture<Broadcast> future = new CompletableFuture<>();
            future.completeExceptionally(
                new DashXValidationException(
                    "CreateBroadcastInput cannot be null"
                )
            );
            return future;
        }

        ensureConfigured();

        logger.debug("Creating broadcast");
        return broadcastService.createBroadcast(input).toFuture();
    }

    /**
     * Starts a Live Notification on its recipients' devices.
     *
     * <p>Recipients are {@code ACCOUNT} ({@code accountId}, or {@code data.accountUid}),
     * {@code GROUP} ({@code groupId}) or {@code ACCOUNT_SEGMENT} (an account filter under
     * {@code data.filter}), every account an identified user. iOS requires an {@code alert} with a
     * {@code title} and a {@code body} to start a Live Notification. DashX delivers asynchronously:
     * the returned Live Notification means the start was accepted.
     *
     * @param input The input data for starting the Live Notification.
     * @return A CompletableFuture completed with the started Live Notification, or completed
     *         exceptionally on validation, GraphQL or execution errors.
     */
    public CompletableFuture<LiveNotification> startLiveNotification(
        StartLiveNotificationInput input
    ) {
        try {
            LiveNotificationValidation.validateStart(input);
        } catch (DashXValidationException e) {
            return failedFuture(e);
        }

        ensureConfigured();

        logger.debug("Starting Live Notification '{}'", input.getNotificationKey());
        return liveNotificationService.startLiveNotification(input).toFuture();
    }

    /**
     * Pushes a new state to the running Live Notification with the input's notification key.
     * Devices show the latest state they receive, so an update that arrives late never moves them
     * backwards.
     *
     * @param input The input data for the update.
     * @return A CompletableFuture completed with the updated Live Notification, or completed
     *         exceptionally on validation, GraphQL or execution errors.
     */
    public CompletableFuture<LiveNotification> updateLiveNotification(
        UpdateLiveNotificationInput input
    ) {
        try {
            LiveNotificationValidation.validateUpdate(input);
        } catch (DashXValidationException e) {
            return failedFuture(e);
        }

        ensureConfigured();

        logger.debug("Updating Live Notification '{}'", input.getNotificationKey());
        return liveNotificationService.updateLiveNotification(input).toFuture();
    }

    /**
     * Ends the running Live Notification with the input's notification key, optionally with a
     * final state and a dismiss policy.
     *
     * @param input The input data for ending the Live Notification.
     * @return A CompletableFuture completed with the ended Live Notification, or completed
     *         exceptionally on validation, GraphQL or execution errors.
     */
    public CompletableFuture<LiveNotification> endLiveNotification(
        EndLiveNotificationInput input
    ) {
        try {
            LiveNotificationValidation.validateEnd(input);
        } catch (DashXValidationException e) {
            return failedFuture(e);
        }

        ensureConfigured();

        logger.debug("Ending Live Notification '{}'", input.getNotificationKey());
        return liveNotificationService.endLiveNotification(input).toFuture();
    }

    /**
     * Fetches a Live Notification by its id, or by its notification key: the key's running Live
     * Notification, or its latest run once none is running.
     *
     * @param id The Live Notification id, or null to look it up by key
     * @param notificationKey The notification key, or null to look it up by id
     * @param targetEnvironment Optional target environment identifier to scope the query
     * @return A CompletableFuture completed with the Live Notification, or completed
     *         exceptionally on validation, GraphQL or execution errors.
     */
    public CompletableFuture<LiveNotification> getLiveNotification(
        String id,
        String notificationKey,
        String targetEnvironment
    ) {
        if (isBlank(id) == isBlank(notificationKey)) {
            return failedFuture(new DashXValidationException(
                "Pass exactly one of a Live Notification id or a notificationKey"
            ));
        }

        ensureConfigured();

        logger.debug("Getting Live Notification id: '{}', key: '{}'", id, notificationKey);
        return liveNotificationService
            .getLiveNotification(id, notificationKey, targetEnvironment)
            .toFuture();
    }

    public CompletableFuture<LiveNotification> getLiveNotification(String id) {
        return getLiveNotification(id, null, null);
    }

    public CompletableFuture<LiveNotification> getLiveNotificationByKey(String notificationKey) {
        return getLiveNotification(null, notificationKey, null);
    }

    /**
     * Lists Live Notifications with optional filtering, ordering, and pagination.
     *
     * @param filter Optional filter criteria
     * @param order Optional ordering criteria
     * @param limit Optional maximum number of results
     * @param page Optional page number for pagination
     * @param targetEnvironment Optional target environment identifier to scope the query
     * @return A CompletableFuture completed with the matching Live Notifications, or completed
     *         exceptionally on GraphQL or execution errors.
     */
    public CompletableFuture<List<LiveNotification>> listLiveNotifications(
        Map<String, Object> filter,
        List<Map<String, Object>> order,
        Integer limit,
        Integer page,
        String targetEnvironment
    ) {
        ensureConfigured();

        logger.debug(
            "Listing Live Notifications with filter: {}, limit: {}, page: {}",
            filter,
            limit,
            page
        );
        return liveNotificationService
            .listLiveNotifications(filter, order, limit, page, targetEnvironment)
            .toFuture();
    }

    public CompletableFuture<List<LiveNotification>> listLiveNotifications(
        Map<String, Object> filter,
        List<Map<String, Object>> order,
        Integer limit,
        Integer page
    ) {
        return listLiveNotifications(filter, order, limit, page, null);
    }

    public CompletableFuture<List<LiveNotification>> listLiveNotifications(
        Map<String, Object> filter,
        List<Map<String, Object>> order
    ) {
        return listLiveNotifications(filter, order, null, null, null);
    }

    public CompletableFuture<List<LiveNotification>> listLiveNotifications(
        Map<String, Object> filter
    ) {
        return listLiveNotifications(filter, null, null, null, null);
    }

    public CompletableFuture<List<LiveNotification>> listLiveNotifications() {
        return listLiveNotifications(null, null, null, null, null);
    }

    /**
     * Counts Live Notifications matching the provided filter.
     *
     * @param filter Optional filter criteria
     * @param targetEnvironment Optional target environment identifier to scope the query
     * @return A CompletableFuture completed with the count, or completed exceptionally on GraphQL
     *         or execution errors.
     */
    public CompletableFuture<AggregateResponse> aggregateLiveNotifications(
        Map<String, Object> filter,
        String targetEnvironment
    ) {
        ensureConfigured();

        logger.debug("Aggregating Live Notifications with filter: {}", filter);
        return liveNotificationService
            .aggregateLiveNotifications(filter, targetEnvironment)
            .toFuture();
    }

    public CompletableFuture<AggregateResponse> aggregateLiveNotifications(
        Map<String, Object> filter
    ) {
        return aggregateLiveNotifications(filter, null);
    }

    public CompletableFuture<AggregateResponse> aggregateLiveNotifications() {
        return aggregateLiveNotifications(null, null);
    }

    /** Default identity-token lifetime: 7 days. */
    private static final long DEFAULT_IDENTITY_TOKEN_EXPIRY_SECONDS =
        60L * 60 * 24 * 7;

    /**
     * Generates an identity token (a short-lived JWT) for a visitor, used by the
     * browser / React SDKs to authenticate that identity.
     *
     * <p>The {@code kind} is matched case-insensitively and normalized to the
     * uppercase form the backend expects ({@code "USER"} / {@code "VISITOR"}); any
     * other value is rejected with a {@link DashXValidationException}. Note the JWT
     * is HMAC-signed with the configured private key, which must be at least 32
     * bytes (256 bits) for HS256.
     *
     * @param uid the identity's uid
     * @param kind the identity kind, {@code "USER"} or {@code "VISITOR"} (case-insensitive)
     * @param expiresInSeconds token lifetime in seconds
     * @return the signed JWT
     * @throws DashXValidationException if {@code uid} is blank or {@code kind} is not USER/VISITOR
     * @see #generateMemberToken(String)
     */
    public String generateIdentityToken(
        String uid,
        String kind,
        long expiresInSeconds
    ) {
        if (uid == null || uid.trim().isEmpty()) {
            throw new DashXValidationException("uid cannot be null or empty");
        }

        if (kind == null) {
            throw new DashXValidationException("kind cannot be null");
        }

        // The backend deserializes `kind` into a SCREAMING_SNAKE_CASE enum and accepts
        // only "USER"/"VISITOR"; normalize here so a token doesn't sign cleanly only to
        // be rejected at the API with a confusing error.
        String normalizedKind = kind.trim().toUpperCase(Locale.ROOT);
        if (
            !normalizedKind.equals("USER") && !normalizedKind.equals("VISITOR")
        ) {
            throw new DashXValidationException(
                "kind must be \"USER\" or \"VISITOR\"; use generateMemberToken for a member"
            );
        }

        ensureConfigured();

        Date now = new Date();
        Date expiration = new Date(now.getTime() + expiresInSeconds * 1000L);
        SecretKey key = new SecretKeySpec(
            privateKey.getBytes(StandardCharsets.UTF_8),
            "HmacSHA256"
        );

        return Jwts.builder()
            .claim("kind", normalizedKind)
            .claim("uid", uid)
            .issuedAt(now)
            .expiration(expiration)
            .signWith(key, Jwts.SIG.HS256)
            .compact();
    }

    public String generateIdentityToken(String uid, String kind) {
        return generateIdentityToken(
            uid,
            kind,
            DEFAULT_IDENTITY_TOKEN_EXPIRY_SECONDS
        );
    }

    public String generateIdentityToken(String uid) {
        return generateIdentityToken(
            uid,
            "USER",
            DEFAULT_IDENTITY_TOKEN_EXPIRY_SECONDS
        );
    }

    /**
     * Generates a member identity token. The browser SDK connects with it to keep that workspace
     * member online in DashX while they work in your app, so assignment rules that only assign to
     * people who are online can give them issues. The DashX API mints it, resolving the member and
     * the environment the token is bound to.
     *
     * @param memberEmailOrAccountId the member's email or DashX account id
     * @return A CompletableFuture with the token, valid for 12 hours. Completes exceptionally with a
     *         {@link DashXException} if no enabled member of the workspace has that email or id, or if
     *         several enabled members share the email (pass the account id instead).
     */
    public CompletableFuture<String> generateMemberToken(String memberEmailOrAccountId) {
        if (isBlank(memberEmailOrAccountId)) {
            return failedFuture(
                new DashXValidationException(
                    "Member email or account id cannot be null or empty"
                )
            );
        }

        ensureConfigured();

        return accountService
            .generateMemberToken(publicKey, privateKey, memberEmailOrAccountId.trim())
            .toFuture();
    }
}
