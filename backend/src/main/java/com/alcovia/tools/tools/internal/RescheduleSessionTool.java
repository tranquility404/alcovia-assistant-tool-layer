package com.alcovia.tools.tools.internal;

import com.alcovia.tools.authz.AuthorizationService;
import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.data.Models.SessionRecord;
import com.alcovia.tools.policy.PolicyEngine;
import com.alcovia.tools.tools.ErrorCode;
import com.alcovia.tools.tools.ToolException;
import com.alcovia.tools.tools.ToolHandler;
import com.alcovia.tools.tools.ToolSpec;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;

@Component
public class RescheduleSessionTool implements ToolHandler {

    private static final Set<String> ALLOWED_ARGS = Set.of("session_id", "new_datetime");

    private static final ToolSpec SPEC = new ToolSpec(
        "reschedule_session",
        "Move an upcoming scheduled session to a new date and time. Enforces the latest program policy (F017 & F016): "
            + "must be scheduled and in the future, at least 12 hours' notice before the current session and the new "
            + "slot, no more than 3 reschedules per student per calendar month (IST), cannot fall during winter break "
            + "(2026-12-30 to 2027-01-03), and cannot overlap another non-cancelled session for the mentor or student. "
            + "Requires an explicit timezone offset in 'new_datetime' (returns 'needs_clarification' if omitted). "
            + "Logs the change to actions_log.jsonl." + ToolSupport.COMMON_ERRORS_DOC,
        ToolSupport.schema(
            Map.of(
                "session_id", ToolSupport.stringProp("Session identifier, e.g. 'S005'."),
                "new_datetime", ToolSupport.stringProp(
                    "Target ISO-8601 datetime WITH explicit timezone offset, e.g. '2026-12-28T17:30:00+05:30' or '2026-12-28T12:00:00Z'."
                )
            ),
            List.of("session_id", "new_datetime")
        )
    );

    private final DataStore dataStore;
    private final AuthorizationService authz;
    private final PolicyEngine policy;

    public RescheduleSessionTool(DataStore dataStore, AuthorizationService authz, PolicyEngine policy) {
        this.dataStore = dataStore;
        this.authz = authz;
        this.policy = policy;
    }

    @Override
    public ToolSpec spec() {
        return SPEC;
    }

    @Override
    public Object execute(Caller caller, Map<String, Object> args) {
        ToolSupport.rejectUnknownArgs(args, ALLOWED_ARGS);
        String sessionId = DataStore.normalizeId(ToolSupport.requireString(args, "session_id"));
        String newDatetimeRaw = ToolSupport.requireString(args, "new_datetime");

        SessionRecord session = dataStore.findSession(sessionId)
            .orElseThrow(() -> new ToolException(ErrorCode.NOT_FOUND, "Session '" + sessionId + "' was not found."));

        if (!authz.canAccessStudent(caller, session.studentId())) {
            throw new ToolException(
                ErrorCode.FORBIDDEN,
                "Caller " + caller.callerId() + " (" + caller.role().value()
                    + ") is not authorized to reschedule session '" + sessionId + "'."
            );
        }

        ZoneId zone = dataStore.getMeta().timezone();
        OffsetDateTime newStartIst = parseTargetDateTime(newDatetimeRaw, zone);

        Optional<String> violation = policy.validateReschedule(session, newStartIst);
        if (violation.isPresent()) {
            throw new ToolException(ErrorCode.INVALID_REQUEST, violation.get());
        }

        SessionRecord updated = dataStore.rescheduleSession(sessionId, newStartIst, caller);
        boolean includeInternal = authz.canViewInternalSessionNotes(caller);
        return Map.of("session", ToolSupport.sessionView(updated, includeInternal));
    }

    private static OffsetDateTime parseTargetDateTime(String raw, ZoneId zone) {
        try {
            return OffsetDateTime.parse(raw).atZoneSameInstant(zone).toOffsetDateTime();
        } catch (DateTimeParseException offsetEx) {
            try {
                // Valid local datetime but missing timezone offset -> ask for clarification
                LocalDateTime.parse(raw);
                throw new ToolException(
                    ErrorCode.NEEDS_CLARIFICATION,
                    "Please provide 'new_datetime' with an explicit timezone offset (e.g. '+05:30' for IST or 'Z' for UTC)."
                );
            } catch (DateTimeParseException localEx) {
                throw new ToolException(
                    ErrorCode.INVALID_REQUEST,
                    "Invalid 'new_datetime' value '" + raw + "'. Expected ISO-8601 format like '2026-12-28T17:30:00+05:30'."
                );
            }
        }
    }
}
