package com.alcovia.tools.policy;

import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.data.Models.GoalRecord;
import com.alcovia.tools.data.Models.MilestoneRecord;
import com.alcovia.tools.data.Models.ProgressLogRecord;
import com.alcovia.tools.data.Models.RoadmapRecord;
import com.alcovia.tools.data.Models.SessionRecord;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Single source of truth for programme business rules (using the authoritative clock in meta.json
 * and the latest FAQ policies F016 and F017).
 */
@Service
public class PolicyEngine {

    /** Latest reschedule policy from FAQ F017 (2026-09-01), superseding F002 (2025-08-10). */
    public static final Duration MIN_RESCHEDULE_NOTICE = Duration.ofHours(12);
    public static final int MAX_RESCHEDULES_PER_MONTH = 3;

    /** Winter break from FAQ F016 (2026-11-15), inclusive in Asia/Kolkata. */
    public static final LocalDate WINTER_BREAK_START = LocalDate.of(2026, 12, 30);
    public static final LocalDate WINTER_BREAK_END = LocalDate.of(2027, 1, 3);

    private static final Pattern QUOTED_MILESTONE = Pattern.compile("'([^']+)'");

    private final DataStore dataStore;

    public PolicyEngine(DataStore dataStore) {
        this.dataStore = dataStore;
    }

    public OffsetDateTime now() {
        return dataStore.getMeta().now();
    }

    public boolean isUpcoming(SessionRecord session) {
        return "scheduled".equals(session.status()) && !session.start().isBefore(now());
    }

    public boolean isPast(SessionRecord session) {
        if ("cancelled".equals(session.status())) {
            return false;
        }
        return session.start().isBefore(now());
    }

    public boolean isInWinterBreak(OffsetDateTime dateTimeIst) {
        LocalDate date = dateTimeIst.toLocalDate();
        return !date.isBefore(WINTER_BREAK_START) && !date.isAfter(WINTER_BREAK_END);
    }

    public Optional<String> validateReschedule(SessionRecord session, OffsetDateTime newStartIst) {
        if ("cancelled".equals(session.status())) {
            return Optional.of("Cannot reschedule a cancelled session (" + session.sessionId() + ").");
        }
        if ("completed".equals(session.status())) {
            return Optional.of("Cannot reschedule a completed session (" + session.sessionId() + ").");
        }
        if (!"scheduled".equals(session.status())) {
            return Optional.of("Session " + session.sessionId() + " cannot be rescheduled from status '" + session.status() + "'.");
        }

        OffsetDateTime currentNow = now();
        if (session.start().isBefore(currentNow)) {
            return Optional.of("Cannot reschedule session " + session.sessionId() + " because its scheduled time ("
                + DataStore.formatOffset(session.start()) + ") is already in the past.");
        }

        Duration noticeBeforeCurrent = Duration.between(currentNow, session.start());
        if (noticeBeforeCurrent.compareTo(MIN_RESCHEDULE_NOTICE) < 0) {
            return Optional.of("Sessions require at least 12 hours' notice to reschedule (per policy F017). Session "
                + session.sessionId() + " starts in less than 12 hours.");
        }

        if (!newStartIst.isAfter(currentNow)) {
            return Optional.of("New session time must be in the future (after " + DataStore.formatOffset(currentNow) + ").");
        }

        if (Duration.between(currentNow, newStartIst).compareTo(MIN_RESCHEDULE_NOTICE) < 0) {
            return Optional.of("New session time must be at least 12 hours from now (per policy F017).");
        }

        if (isInWinterBreak(newStartIst)) {
            return Optional.of("Cannot schedule sessions during the winter break ("
                + WINTER_BREAK_START + " to " + WINTER_BREAK_END + " inclusive, per policy F016).");
        }

        YearMonth month = YearMonth.from(currentNow);
        int usedThisMonth = dataStore.countReschedulesInMonth(session.studentId(), month);
        if (usedThisMonth >= MAX_RESCHEDULES_PER_MONTH) {
            return Optional.of("Monthly reschedule limit reached: student " + session.studentId()
                + " has already rescheduled " + usedThisMonth + " of " + MAX_RESCHEDULES_PER_MONTH
                + " allowed sessions in " + month + " (per policy F017).");
        }

        OffsetDateTime newEndIst = newStartIst.plusMinutes(session.durationMin());
        for (SessionRecord other : dataStore.getAllSessions()) {
            if (other.sessionId().equals(session.sessionId()) || "cancelled".equals(other.status())) {
                continue;
            }
            if (overlaps(newStartIst, newEndIst, other.start(), other.end())) {
                if (other.mentorId().equals(session.mentorId())) {
                    return Optional.of("Time conflict: mentor " + session.mentorName()
                        + " already has session " + other.sessionId()
                        + " at " + DataStore.formatOffset(other.start()) + ".");
                }
                if (other.studentId().equals(session.studentId())) {
                    return Optional.of("Time conflict: student " + session.studentId()
                        + " already has session " + other.sessionId()
                        + " at " + DataStore.formatOffset(other.start()) + ".");
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Detects cases where a progress log logged AFTER roadmap.updated_at indicates a milestone
     * marked "done" is actually still pending/not submitted (e.g. L057 vs ST002-G1-M2).
     */
    public List<String> detectRoadmapConflicts(RoadmapRecord roadmap) {
        List<ProgressLogRecord> newerLogs = dataStore.getProgressLogsForStudent(roadmap.studentId()).stream()
            .filter(log -> log.date().isAfter(roadmap.updatedAt()))
            .toList();
        if (newerLogs.isEmpty()) {
            return List.of();
        }

        List<String> warnings = new ArrayList<>();
        for (GoalRecord goal : roadmap.goals()) {
            for (MilestoneRecord milestone : goal.milestones()) {
                if (!"done".equals(milestone.status())) {
                    continue;
                }
                String titleLower = milestone.title().toLowerCase(Locale.ROOT);
                for (ProgressLogRecord log : newerLogs) {
                    String textLower = log.text().toLowerCase(Locale.ROOT);
                    boolean mentionsPending = textLower.contains("still pending")
                        || textLower.contains("not submitted")
                        || textLower.contains("not done")
                        || textLower.contains("incomplete");
                    if (mentionsPending && mentionsMilestone(textLower, titleLower)) {
                        warnings.add("Conflict detected: milestone " + milestone.milestoneId()
                            + " ('" + milestone.title() + "') is marked 'done' in the roadmap (updated "
                            + roadmap.updatedAt() + "), but progress log " + log.logId()
                            + " (" + log.date() + ") says: " + log.text());
                    }
                }
            }
        }
        return List.copyOf(warnings);
    }

    private boolean mentionsMilestone(String logTextLower, String milestoneTitleLower) {
        if (logTextLower.contains(milestoneTitleLower)) {
            return true;
        }
        Matcher matcher = QUOTED_MILESTONE.matcher(logTextLower);
        while (matcher.find()) {
            if (milestoneTitleLower.equals(matcher.group(1).trim())) {
                return true;
            }
        }
        return false;
    }

    private static boolean overlaps(OffsetDateTime aStart, OffsetDateTime aEnd, OffsetDateTime bStart, OffsetDateTime bEnd) {
        OffsetDateTime maxStart = aStart.isAfter(bStart) ? aStart : bStart;
        OffsetDateTime minEnd = aEnd.isBefore(bEnd) ? aEnd : bEnd;
        return maxStart.isBefore(minEnd);
    }
}
