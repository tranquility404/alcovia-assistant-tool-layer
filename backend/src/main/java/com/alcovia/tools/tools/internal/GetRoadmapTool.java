package com.alcovia.tools.tools.internal;

import com.alcovia.tools.authz.AuthorizationService;
import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.data.Models.GoalRecord;
import com.alcovia.tools.data.Models.MilestoneRecord;
import com.alcovia.tools.data.Models.RoadmapRecord;
import com.alcovia.tools.data.Models.StudentRecord;
import com.alcovia.tools.policy.PolicyEngine;
import com.alcovia.tools.tools.ErrorCode;
import com.alcovia.tools.tools.ToolException;
import com.alcovia.tools.tools.ToolHandler;
import com.alcovia.tools.tools.ToolSpec;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class GetRoadmapTool implements ToolHandler {

    private static final Set<String> ALLOWED_ARGS = Set.of("student_id");

    private static final ToolSpec SPEC = new ToolSpec(
        "get_roadmap",
        "Fetch a student's personal roadmap of goals and milestones (with status and due_date). "
            + "Returns 'not_found' if the student does not yet have a roadmap (e.g., newly joined students) rather than "
            + "an empty goal list. If a newer progress log contradicts a milestone marked 'done', a 'warnings' array "
            + "is included — surface that discrepancy clearly to the user instead of stating the stale status as certain."
            + ToolSupport.COMMON_ERRORS_DOC,
        ToolSupport.schema(
            Map.of("student_id", ToolSupport.stringProp("Student identifier, e.g. 'ST001'. Case-insensitive.")),
            List.of("student_id")
        )
    );

    private final DataStore dataStore;
    private final AuthorizationService authz;
    private final PolicyEngine policy;

    public GetRoadmapTool(DataStore dataStore, AuthorizationService authz, PolicyEngine policy) {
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

        RoadmapRecord roadmap = dataStore.findRoadmap(student.studentId())
            .orElseThrow(() -> new ToolException(
                ErrorCode.NOT_FOUND,
                "No roadmap has been created yet for student '" + student.studentId() + "'."
            ));

        List<Map<String, Object>> goals = new ArrayList<>();
        for (GoalRecord g : roadmap.goals()) {
            List<Map<String, Object>> milestones = new ArrayList<>();
            for (MilestoneRecord m : g.milestones()) {
                Map<String, Object> mMap = new LinkedHashMap<>();
                mMap.put("milestone_id", m.milestoneId());
                mMap.put("title", m.title());
                mMap.put("status", m.status());
                mMap.put("due_date", DataStore.formatDate(m.dueDate()));
                milestones.add(mMap);
            }
            Map<String, Object> gMap = new LinkedHashMap<>();
            gMap.put("goal_id", g.goalId());
            gMap.put("title", g.title());
            gMap.put("milestones", milestones);
            goals.add(gMap);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("student_id", roadmap.studentId());
        result.put("updated_at", DataStore.formatDate(roadmap.updatedAt()));
        result.put("goals", goals);

        List<String> warnings = policy.detectRoadmapConflicts(roadmap);
        if (!warnings.isEmpty()) {
            result.put("warnings", warnings);
        }
        return result;
    }
}
