package com.alcovia.tools.tools.internal;

import com.alcovia.tools.authz.AuthorizationService;
import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.data.Models.SessionRecord;
import com.alcovia.tools.data.Models.StudentRecord;
import com.alcovia.tools.policy.PolicyEngine;
import com.alcovia.tools.tools.ErrorCode;
import com.alcovia.tools.tools.ToolException;
import com.alcovia.tools.tools.ToolHandler;
import com.alcovia.tools.tools.ToolSpec;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class ListSessionsTool implements ToolHandler {

    private static final Set<String> ALLOWED_ARGS = Set.of("student_id", "status");

    private static final ToolSpec SPEC = new ToolSpec(
        "list_sessions",
        "List a student's mentor sessions sorted by start time (earliest first, normalized to Asia/Kolkata +05:30). "
            + "Filter with status='upcoming' (scheduled sessions at or after 'now'; excludes cancelled and stale past "
            + "sessions), status='past' (sessions before 'now', excluding cancelled), or omit status for all sessions "
            + "including cancelled ones. Family callers receive 'summary' only; 'internal_note' is strictly restricted "
            + "to coaches." + ToolSupport.COMMON_ERRORS_DOC,
        ToolSupport.schema(
            Map.of(
                "student_id", ToolSupport.stringProp("Student identifier, e.g. 'ST001'."),
                "status", ToolSupport.enumProp(
                    "Optional filter: 'upcoming' or 'past'. Omit to include all sessions (including cancelled).",
                    List.of("upcoming", "past")
                )
            ),
            List.of("student_id")
        )
    );

    private final DataStore dataStore;
    private final AuthorizationService authz;
    private final PolicyEngine policy;

    public ListSessionsTool(DataStore dataStore, AuthorizationService authz, PolicyEngine policy) {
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
        StudentRecord student = ToolSupport.requireAuthorizedStudent(dataStore, authz, caller, args);
        String status = ToolSupport.optionalString(args, "status");
        if (status != null) {
            status = status.toLowerCase(Locale.ROOT);
            if (!status.equals("upcoming") && !status.equals("past")) {
                throw new ToolException(
                    ErrorCode.INVALID_REQUEST,
                    "Argument 'status' must be 'upcoming', 'past', or omitted."
                );
            }
        }

        final String filter = status;
        boolean includeInternal = authz.canViewInternalSessionNotes(caller);

        List<Map<String, Object>> sessions = dataStore.getAllSessions().stream()
            .filter(s -> s.studentId().equals(student.studentId()))
            .filter(s -> {
                if (filter == null) {
                    return true;
                }
                return filter.equals("upcoming") ? policy.isUpcoming(s) : policy.isPast(s);
            })
            .sorted(Comparator.comparing(SessionRecord::start).thenComparing(SessionRecord::sessionId))
            .map(s -> ToolSupport.sessionView(s, includeInternal))
            .toList();

        return Map.of("sessions", sessions);
    }
}
