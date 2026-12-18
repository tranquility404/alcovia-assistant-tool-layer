package com.alcovia.tools.data;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

public final class Models {

    private Models() {}

    public record MetaInfo(OffsetDateTime now, ZoneId timezone) {}

    public record StudentRecord(
        String studentId,
        String name,
        int grade,
        String coachId,
        List<String> parentIds,
        String status,
        LocalDate joinedOn,
        String phone
    ) {}

    public record ParentRecord(
        String parentId,
        String name,
        List<String> studentIds,
        String phone,
        String email
    ) {}

    public record CoachRecord(
        String coachId,
        String name,
        String email,
        List<String> studentIds
    ) {}

    public record MilestoneRecord(
        String milestoneId,
        String title,
        String status,
        LocalDate dueDate
    ) {}

    public record GoalRecord(
        String goalId,
        String title,
        List<MilestoneRecord> milestones
    ) {}

    public record RoadmapRecord(
        String studentId,
        LocalDate updatedAt,
        List<GoalRecord> goals
    ) {}

    public record SessionRecord(
        String sessionId,
        String studentId,
        String mentorId,
        String mentorName,
        String type,
        OffsetDateTime start,
        int durationMin,
        String status,
        String internalNote,
        String summaryForFamily
    ) {
        public SessionRecord withStart(OffsetDateTime newStart) {
            return new SessionRecord(
                sessionId, studentId, mentorId, mentorName, type,
                newStart, durationMin, status, internalNote, summaryForFamily
            );
        }

        public OffsetDateTime end() {
            return start.plusMinutes(durationMin);
        }
    }

    public record ProgressLogRecord(
        String logId,
        String studentId,
        LocalDate date,
        String text,
        String loggedBy
    ) {}

    public record FaqRecord(
        String faqId,
        String question,
        String answer,
        String category,
        LocalDate updatedAt,
        String audience
    ) {}

    public record ActionLogEntry(
        String action,
        String timestamp,
        String callerId,
        String role,
        String studentId,
        Map<String, Object> details
    ) {}
}
