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
public class LogFeedbackTool implements ToolHandler {

    private static final Set<String> ALLOWED_ARGS = Set.of("student_id", "text");

    private static final ToolSpec SPEC = new ToolSpec(
        "log_feedback",
        "Record feedback or a complaint associated with an authorized student. "
            + "Only call when the user explicitly shares feedback to record. "
            + "Appends an entry to actions_log.jsonl." + ToolSupport.COMMON_ERRORS_DOC,
        ToolSupport.schema(
            Map.of(
                "student_id", ToolSupport.stringProp("Student identifier, e.g. 'ST010'."),
                "text", ToolSupport.stringProp("The feedback or complaint text to log.")
            ),
            List.of("student_id", "text")
        )
    );

    private final DataStore dataStore;
    private final AuthorizationService authz;

    public LogFeedbackTool(DataStore dataStore, AuthorizationService authz) {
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
        String text = ToolSupport.requireString(args, "text");

        String feedbackId = dataStore.recordFeedback(student.studentId(), text, caller);
        Map<String, Object> feedback = new LinkedHashMap<>();
        feedback.put("feedback_id", feedbackId);
        feedback.put("student_id", student.studentId());
        return Map.of("feedback", feedback);
    }
}
