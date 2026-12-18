package com.alcovia.tools.tools.internal;

import com.alcovia.tools.authz.AuthorizationService;
import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.data.Models.StudentRecord;
import com.alcovia.tools.tools.ToolHandler;
import com.alcovia.tools.tools.ToolSpec;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class EscalateToCoachTool implements ToolHandler {

    private static final Set<String> ALLOWED_ARGS = Set.of("student_id", "reason", "summary");

    private static final ToolSpec SPEC = new ToolSpec(
        "escalate_to_coach",
        "Create a follow-up task for the student's assigned coach (coach_id is always derived server-side from the "
            + "student record, never accepted from input). Use for requests that require human coach action such as "
            + "mentor changes, pausing the programme, billing/refund questions, or wellbeing concerns. "
            + "Appends an entry to actions_log.jsonl." + ToolSupport.COMMON_ERRORS_DOC,
        ToolSupport.schema(
            Map.of(
                "student_id", ToolSupport.stringProp("Student identifier, e.g. 'ST009'."),
                "reason", ToolSupport.stringProp("Short category/reason, e.g. 'mentor_change', 'pause_request', 'billing', 'wellbeing'."),
                "summary", ToolSupport.stringProp("Clear factual summary for the coach explaining what the family or teen requested.")
            ),
            List.of("student_id", "reason", "summary")
        )
    );

    private final DataStore dataStore;
    private final AuthorizationService authz;

    public EscalateToCoachTool(DataStore dataStore, AuthorizationService authz) {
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
        String reason = ToolSupport.requireString(args, "reason");
        String summary = ToolSupport.requireString(args, "summary");

        // Always derive coach_id from the authoritative student record
        String coachId = student.coachId();
        String taskId = dataStore.recordEscalation(student.studentId(), coachId, reason, summary, caller);

        Map<String, Object> task = new LinkedHashMap<>();
        task.put("task_id", taskId);
        task.put("student_id", student.studentId());
        task.put("coach_id", coachId);
        task.put("reason", reason);
        return Map.of("task", task);
    }
}
