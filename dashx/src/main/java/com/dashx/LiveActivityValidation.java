package com.dashx;

import com.dashx.exception.DashXValidationException;
import com.dashx.graphql.generated.types.EndLiveActivityInput;
import com.dashx.graphql.generated.types.LiveActivityDismissPolicyInput;
import com.dashx.graphql.generated.types.LiveActivityDismissPolicyKind;
import com.dashx.graphql.generated.types.RecipientKind;
import com.dashx.graphql.generated.types.RecipientStubInput;
import com.dashx.graphql.generated.types.StartLiveActivityInput;
import com.dashx.graphql.generated.types.UpdateLiveActivityInput;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Edge validation for the Live Activity operations, kept pure so it is testable without a
 * configured client or a network call.
 *
 * <p>Every rule mirrors one DashX enforces, for a named, immediate failure instead of a round
 * trip. The server stays authoritative: nothing here may be stricter than it, or the SDK would
 * reject requests DashX accepts.
 */
final class LiveActivityValidation {

    static final int MAX_KEY_LENGTH = 255;
    static final int MAX_RECIPIENTS = 1000;
    static final int MAX_PAYLOAD_BYTES = 4096;
    static final int MAX_DISMISS_AFTER_SECONDS = 4 * 60 * 60;

    private static final Set<RecipientKind> RECIPIENT_KINDS = Set.of(
        RecipientKind.ACCOUNT,
        RecipientKind.GROUP,
        RecipientKind.ACCOUNT_SEGMENT
    );
    private static final ObjectMapper JSON = new ObjectMapper();

    private LiveActivityValidation() {}

    static void validateStart(StartLiveActivityInput input) {
        if (input == null) {
            throw new DashXValidationException("StartLiveActivityInput cannot be null");
        }
        validateKey("activityKey", input.getActivityKey());
        validateKey("activityType", input.getActivityType());
        if (input.getState() == null) {
            throw new DashXValidationException("state is required");
        }
        validateRecipients(input.getRecipients());
        validateAlert(input.getAlert());
        validateSize(input.getAttributes(), input.getState(), input.getAlert());
    }

    static void validateUpdate(UpdateLiveActivityInput input) {
        if (input == null) {
            throw new DashXValidationException("UpdateLiveActivityInput cannot be null");
        }
        validateKey("activityKey", input.getActivityKey());
        if (input.getState() == null) {
            throw new DashXValidationException("state is required");
        }
        validateSize(input.getState(), input.getAlert());
    }

    static void validateEnd(EndLiveActivityInput input) {
        if (input == null) {
            throw new DashXValidationException("EndLiveActivityInput cannot be null");
        }
        validateKey("activityKey", input.getActivityKey());
        validateDismissPolicy(input.getDismissPolicy());
        validateSize(input.getState(), input.getAlert());
    }

    /** The server trims a key before checking it, and counts characters, not bytes. */
    private static void validateKey(String name, String value) {
        String trimmed = value == null ? "" : value.trim();
        if (
            trimmed.isEmpty() ||
            trimmed.codePointCount(0, trimmed.length()) > MAX_KEY_LENGTH
        ) {
            throw new DashXValidationException(
                name + " must be between 1 and " + MAX_KEY_LENGTH + " characters"
            );
        }
    }

    private static void validateRecipients(List<RecipientStubInput> recipients) {
        if (recipients == null || recipients.isEmpty()) {
            throw new DashXValidationException("Add at least one recipient");
        }
        if (recipients.size() > MAX_RECIPIENTS) {
            throw new DashXValidationException(
                "A Live Activity takes at most " +
                MAX_RECIPIENTS +
                " recipients; use a GROUP or ACCOUNT_SEGMENT for more"
            );
        }
        for (RecipientStubInput recipient : recipients) {
            validateRecipient(recipient);
        }
    }

    private static void validateRecipient(RecipientStubInput recipient) {
        if (recipient == null || !RECIPIENT_KINDS.contains(recipient.getKind())) {
            throw new DashXValidationException(
                "Live Activity recipients must be ACCOUNT, GROUP or ACCOUNT_SEGMENT"
            );
        }
        Map<String, Object> data = recipient.getData();
        switch (recipient.getKind()) {
            case ACCOUNT -> {
                boolean byUid = data != null && hasText(data.get("accountUid"));
                if (!hasText(recipient.getAccountId()) && !byUid) {
                    throw new DashXValidationException(
                        "An ACCOUNT recipient needs an accountId or data.accountUid"
                    );
                }
            }
            case GROUP -> {
                if (!hasText(recipient.getGroupId())) {
                    throw new DashXValidationException("A GROUP recipient needs a groupId");
                }
            }
            default -> {
                if (data == null || !(data.get("filter") instanceof Map)) {
                    throw new DashXValidationException(
                        "An ACCOUNT_SEGMENT recipient needs an account filter in data.filter"
                    );
                }
            }
        }
    }

    private static boolean hasText(Object value) {
        return value instanceof String text && !text.trim().isEmpty();
    }

    /** iOS needs an alert to start an activity. */
    private static void validateAlert(Map<String, Object> alert) {
        if (alert == null || !isAlertText(alert.get("title")) || !isAlertText(alert.get("body"))) {
            throw new DashXValidationException(
                "alert needs a title and a body, each text or a localized object with loc-key"
            );
        }
    }

    private static boolean isAlertText(Object value) {
        return hasText(value)
            || value instanceof Map<?, ?> localized && localized.containsKey("loc-key");
    }

    private static void validateDismissPolicy(LiveActivityDismissPolicyInput policy) {
        if (policy == null) {
            return;
        }
        if (policy.getKind() == null) {
            throw new DashXValidationException("A dismiss policy needs a kind");
        }
        Integer seconds = policy.getAfterSeconds();
        if (policy.getKind() == LiveActivityDismissPolicyKind.AFTER_SECONDS) {
            if (seconds == null || seconds < 1 || seconds > MAX_DISMISS_AFTER_SECONDS) {
                throw new DashXValidationException(
                    "afterSeconds must be between 1 and " + MAX_DISMISS_AFTER_SECONDS
                );
            }
        } else if (seconds != null) {
            throw new DashXValidationException(
                "afterSeconds applies only to the AFTER_SECONDS dismiss policy"
            );
        }
    }

    /**
     * Every part is carried whole in the push, so their sizes together are a lower bound on it:
     * past the limit here, DashX would refuse the request too.
     */
    @SafeVarargs
    private static void validateSize(Map<String, Object>... parts) {
        int bytes = 0;
        for (Map<String, Object> part : parts) {
            if (part != null) {
                bytes += serializedLength(part);
            }
        }
        if (bytes > MAX_PAYLOAD_BYTES) {
            throw new DashXValidationException(
                "Live Activity payload is over the " +
                MAX_PAYLOAD_BYTES +
                "-byte limit iOS and Android allow (" +
                bytes +
                " bytes before the push envelope)"
            );
        }
    }

    private static int serializedLength(Map<String, Object> value) {
        try {
            return JSON.writeValueAsBytes(value).length;
        } catch (JsonProcessingException e) {
            throw new DashXValidationException("Live Activity payload is not valid JSON");
        }
    }
}
