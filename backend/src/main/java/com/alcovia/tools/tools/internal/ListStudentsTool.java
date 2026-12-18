package com.alcovia.tools.tools.internal;

import com.alcovia.tools.authz.AuthorizationService;
import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.Models.StudentRecord;
import com.alcovia.tools.tools.ToolHandler;
import com.alcovia.tools.tools.ToolSpec;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class ListStudentsTool implements ToolHandler {

    private static final Set<String> ALLOWED_ARGS = Set.of("name");

    private static final ToolSpec SPEC = new ToolSpec(
        "list_students",
        "List the students this caller is allowed to view or act for (self for a teen, linked children for a parent, "
            + "assigned students for a coach). Use this first whenever you do not know the student_id or need to resolve "
            + "a student name (multiple students may share a first name, e.g., Aarav). Phone numbers and parent contact "
            + "details are intentionally omitted." + ToolSupport.COMMON_ERRORS_DOC,
        ToolSupport.schema(
            Map.of("name", ToolSupport.stringProp("Optional case-insensitive substring filter on a student's name only (omit to list all accessible students; never pass the parent's or coach's own name).")),
            List.of()
        )
    );

    private final AuthorizationService authz;

    public ListStudentsTool(AuthorizationService authz) {
        this.authz = authz;
    }

    @Override
    public ToolSpec spec() {
        return SPEC;
    }

    @Override
    public Object execute(Caller caller, Map<String, Object> args) {
        ToolSupport.rejectUnknownArgs(args, ALLOWED_ARGS);
        String nameFilter = ToolSupport.optionalString(args, "name");
        String needle = nameFilter == null ? null : nameFilter.toLowerCase(Locale.ROOT);

        List<Map<String, Object>> students = authz.accessibleStudents(caller).stream()
            .filter(s -> needle == null || s.name().toLowerCase(Locale.ROOT).contains(needle))
            .sorted(Comparator.comparing(StudentRecord::studentId))
            .map(ToolSupport::studentView)
            .toList();

        return Map.of("students", students);
    }
}
