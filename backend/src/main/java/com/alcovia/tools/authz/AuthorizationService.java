package com.alcovia.tools.authz;

import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.data.Models.CoachRecord;
import com.alcovia.tools.data.Models.FaqRecord;
import com.alcovia.tools.data.Models.ParentRecord;
import com.alcovia.tools.data.Models.StudentRecord;
import com.alcovia.tools.data.Role;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Single source of truth for identity verification, student-level access control,
 * and field/audience visibility. Default-deny on every check.
 */
@Service
public class AuthorizationService {

    private final DataStore dataStore;

    public AuthorizationService(DataStore dataStore) {
        this.dataStore = dataStore;
    }

    /**
     * Verifies caller_id exists in the exact table matching role (never blindly trusts role).
     */
    public Optional<Caller> authenticateCaller(String rawCallerId, String rawRole) {
        if (rawCallerId == null || rawCallerId.isBlank()) {
            return Optional.empty();
        }
        Optional<Role> maybeRole = Role.fromString(rawRole);
        if (maybeRole.isEmpty()) {
            return Optional.empty();
        }
        String callerId = DataStore.normalizeId(rawCallerId);
        Role role = maybeRole.get();

        boolean exists = switch (role) {
            case TEEN -> dataStore.findStudent(callerId).isPresent();
            case PARENT -> dataStore.findParent(callerId).isPresent();
            case COACH -> dataStore.findCoach(callerId).isPresent();
        };
        return exists ? Optional.of(new Caller(callerId, role)) : Optional.empty();
    }

    public Set<String> accessibleStudentIds(Caller caller) {
        return switch (caller.role()) {
            case TEEN -> dataStore.findStudent(caller.callerId())
                .map(s -> Set.of(s.studentId()))
                .orElse(Set.of());
            case PARENT -> dataStore.findParent(caller.callerId())
                .map(parent -> parent.studentIds().stream()
                    .filter(sid -> isMutualParentLink(parent, sid))
                    .collect(Collectors.toUnmodifiableSet()))
                .orElse(Set.of());
            case COACH -> dataStore.findCoach(caller.callerId())
                .map(coach -> coach.studentIds().stream()
                    .filter(sid -> isMutualCoachLink(coach, sid))
                    .collect(Collectors.toUnmodifiableSet()))
                .orElse(Set.of());
        };
    }

    public List<StudentRecord> accessibleStudents(Caller caller) {
        Set<String> allowed = accessibleStudentIds(caller);
        return dataStore.getAllStudents().stream()
            .filter(s -> allowed.contains(s.studentId()))
            .toList();
    }

    public boolean canAccessStudent(Caller caller, String studentId) {
        if (studentId == null || studentId.isBlank()) {
            return false;
        }
        return accessibleStudentIds(caller).contains(DataStore.normalizeId(studentId));
    }

    public boolean canViewInternalSessionNotes(Caller caller) {
        return caller.role() == Role.COACH;
    }

    public boolean canViewFaq(Caller caller, FaqRecord faq) {
        if ("all".equalsIgnoreCase(faq.audience())) {
            return true;
        }
        if ("internal".equalsIgnoreCase(faq.audience())) {
            return caller.role() == Role.COACH;
        }
        return false;
    }

    private boolean isMutualParentLink(ParentRecord parent, String studentId) {
        return dataStore.findStudent(studentId)
            .map(student -> student.parentIds().contains(parent.parentId()))
            .orElse(false);
    }

    private boolean isMutualCoachLink(CoachRecord coach, String studentId) {
        return dataStore.findStudent(studentId)
            .map(student -> student.coachId().equals(coach.coachId()))
            .orElse(false);
    }
}
