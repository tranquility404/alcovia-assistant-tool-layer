package com.alcovia.tools.tools.internal;

import com.alcovia.tools.authz.AuthorizationService;
import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.data.Models.ProgressLogRecord;
import com.alcovia.tools.data.Models.StudentRecord;
import com.alcovia.tools.tools.ErrorCode;
import com.alcovia.tools.tools.ToolException;
import com.alcovia.tools.tools.ToolHandler;
import com.alcovia.tools.tools.ToolSpec;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;

@Component
public class GetProgressTool implements ToolHandler {

    private static final Set<String> ALLOWED_ARGS = Set.of("student_id", "from", "to");

    private static final ToolSpec SPEC = new ToolSpec(
        "get_progress",
        "Fetch dated progress log entries for a student, sorted by date earliest first. "
            + "Optional 'from' and 'to' filters are inclusive ISO dates (YYYY-MM-DD). Returns an empty 'entries' list "
            + "when no logs exist in the range (do not invent progress)." + ToolSupport.COMMON_ERRORS_DOC,
        ToolSupport.schema(
            Map.of(
                "student_id", ToolSupport.stringProp("Student identifier, e.g. 'ST012'."),
                "from", ToolSupport.stringProp("Optional inclusive start date in YYYY-MM-DD format."),
                "to", ToolSupport.stringProp("Optional inclusive end date in YYYY-MM-DD format.")
            ),
            List.of("student_id")
        )
    );

    private final DataStore dataStore;
    private final AuthorizationService authz;

    public GetProgressTool(DataStore dataStore, AuthorizationService authz) {
        this.dataStore = dataStore;
        this.authz = authz;
    }

    @Override
    public ToolSpec spec() {
        return SPEC;
    }

    @Override
    public Object execute(Caller caller, Map<String, Object> args) {
        ToolSupport.rejectUnknownArgs(args, ALLOWED_ARGS);
        StudentRecord student = ToolSupport.requireAuthorizedStudent(dataStore, authz, caller, args);

        String fromRaw = ToolSupport.optionalString(args, "from");
        String toRaw = ToolSupport.optionalString(args, "to");
        LocalDate from = fromRaw == null ? null : ToolSupport.parseIsoDate(fromRaw, "from");
        LocalDate to = toRaw == null ? null : ToolSupport.parseIsoDate(toRaw, "to");

        if (from != null && to != null && from.isAfter(to)) {
            throw new ToolException(
                ErrorCode.INVALID_REQUEST,
                "Invalid date range: 'from' (" + from + ") cannot be after 'to' (" + to + ")."
            );
        }

        List<Map<String, Object>> entries = dataStore.getProgressLogsForStudent(student.studentId()).stream()
            .filter(log -> from == null || !log.date().isBefore(from))
            .filter(log -> to == null || !log.date().isAfter(to))
            .sorted(Comparator.comparing(ProgressLogRecord::date).thenComparing(ProgressLogRecord::logId))
            .map(log -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("log_id", log.logId());
                m.put("student_id", log.studentId());
                m.put("date", DataStore.formatDate(log.date()));
                m.put("text", log.text());
                return m;
            })
            .toList();

        return Map.of("entries", entries);
    }
}
