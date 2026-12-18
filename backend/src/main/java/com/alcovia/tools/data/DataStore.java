package com.alcovia.tools.data;

import com.alcovia.tools.data.Models.*;
import com.alcovia.tools.data.internal.DataNormalizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Thread-safe in-memory store backed by the original JSON files in {@code data/}.
 * Normalizes messy data once on load and keeps {@code actions_log.jsonl} in sync with mutations.
 */
@Component
@EnableConfigurationProperties(AlcoviaProperties.class)
public class DataStore {

    private static final DateTimeFormatter OFFSET_FORMAT = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final ObjectMapper objectMapper;
    private final Path dataDir;
    private final Path actionsLogPath;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    private MetaInfo meta;
    private Map<String, StudentRecord> students;
    private Map<String, ParentRecord> parents;
    private Map<String, CoachRecord> coaches;
    private Map<String, RoadmapRecord> roadmaps;
    private Map<String, SessionRecord> sessions;
    private List<ProgressLogRecord> progressLogs;
    private List<FaqRecord> faqs;
    private List<ActionLogEntry> actionLog;
    private int taskCounter;
    private int feedbackCounter;

    public DataStore(ObjectMapper objectMapper, AlcoviaProperties properties) {
        this.objectMapper = objectMapper;
        this.dataDir = Path.of(properties.dataDir());
        this.actionsLogPath = Path.of(properties.actionsLogPath());
        loadFresh();
    }

    public void reset() {
        lock.writeLock().lock();
        try {
            loadFresh();
            clearActionsLogFile();
        } finally {
            lock.writeLock().unlock();
        }
    }

    public MetaInfo getMeta() {
        lock.readLock().lock();
        try {
            return meta;
        } finally {
            lock.readLock().unlock();
        }
    }

    public Optional<StudentRecord> findStudent(String studentId) {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(students.get(DataNormalizer.normalizeId(studentId)));
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<StudentRecord> getAllStudents() {
        lock.readLock().lock();
        try {
            return List.copyOf(students.values());
        } finally {
            lock.readLock().unlock();
        }
    }

    public Optional<ParentRecord> findParent(String parentId) {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(parents.get(DataNormalizer.normalizeId(parentId)));
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<ParentRecord> getAllParents() {
        lock.readLock().lock();
        try {
            return List.copyOf(parents.values());
        } finally {
            lock.readLock().unlock();
        }
    }

    public Optional<CoachRecord> findCoach(String coachId) {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(coaches.get(DataNormalizer.normalizeId(coachId)));
        } finally {
            lock.readLock().unlock();
        }
    }

    public Optional<RoadmapRecord> findRoadmap(String studentId) {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(roadmaps.get(DataNormalizer.normalizeId(studentId)));
        } finally {
            lock.readLock().unlock();
        }
    }

    public Optional<SessionRecord> findSession(String sessionId) {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(sessions.get(DataNormalizer.normalizeId(sessionId)));
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<SessionRecord> getAllSessions() {
        lock.readLock().lock();
        try {
            return List.copyOf(sessions.values());
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<ProgressLogRecord> getProgressLogsForStudent(String studentId) {
        String normalized = DataNormalizer.normalizeId(studentId);
        lock.readLock().lock();
        try {
            return progressLogs.stream()
                .filter(log -> log.studentId().equals(normalized))
                .toList();
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<FaqRecord> getAllFaqs() {
        lock.readLock().lock();
        try {
            return List.copyOf(faqs);
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<ActionLogEntry> getActionLog() {
        lock.readLock().lock();
        try {
            return List.copyOf(actionLog);
        } finally {
            lock.readLock().unlock();
        }
    }

    public int countReschedulesInMonth(String studentId, YearMonth month) {
        String normalized = DataNormalizer.normalizeId(studentId);
        lock.readLock().lock();
        try {
            ZoneId zone = meta.timezone();
            return (int) actionLog.stream()
                .filter(e -> "reschedule_session".equals(e.action()))
                .filter(e -> normalized.equals(e.studentId()))
                .filter(e -> {
                    OffsetDateTime ts = OffsetDateTime.parse(e.timestamp()).atZoneSameInstant(zone).toOffsetDateTime();
                    return YearMonth.from(ts).equals(month);
                })
                .count();
        } finally {
            lock.readLock().unlock();
        }
    }

    public SessionRecord rescheduleSession(String sessionId, OffsetDateTime newStartIst, Caller caller) {
        lock.writeLock().lock();
        try {
            String key = DataNormalizer.normalizeId(sessionId);
            SessionRecord current = sessions.get(key);
            if (current == null) {
                throw new IllegalArgumentException("Unknown session: " + sessionId);
            }
            OffsetDateTime oldStart = current.start();
            SessionRecord updated = current.withStart(newStartIst);
            sessions.put(key, updated);

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("session_id", updated.sessionId());
            details.put("old_start", formatOffset(oldStart));
            details.put("new_start", formatOffset(newStartIst));

            appendAction(new ActionLogEntry(
                "reschedule_session",
                formatOffset(meta.now()),
                caller.callerId(),
                caller.role().value(),
                updated.studentId(),
                details
            ));
            return updated;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public String recordEscalation(String studentId, String coachId, String reason, String summary, Caller caller) {
        lock.writeLock().lock();
        try {
            String taskId = "T-%04d".formatted(++taskCounter);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("task_id", taskId);
            details.put("coach_id", coachId);
            details.put("reason", reason);
            details.put("summary", summary);

            appendAction(new ActionLogEntry(
                "escalate_to_coach",
                formatOffset(meta.now()),
                caller.callerId(),
                caller.role().value(),
                DataNormalizer.normalizeId(studentId),
                details
            ));
            return taskId;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public String recordFeedback(String studentId, String text, Caller caller) {
        lock.writeLock().lock();
        try {
            String feedbackId = "FB-%04d".formatted(++feedbackCounter);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("feedback_id", feedbackId);
            details.put("text", text);

            appendAction(new ActionLogEntry(
                "log_feedback",
                formatOffset(meta.now()),
                caller.callerId(),
                caller.role().value(),
                DataNormalizer.normalizeId(studentId),
                details
            ));
            return feedbackId;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public static String normalizeId(String raw) {
        return DataNormalizer.normalizeId(raw);
    }

    public static String formatOffset(OffsetDateTime dt) {
        return dt.format(OFFSET_FORMAT);
    }

    public static String formatDate(LocalDate date) {
        return date.toString();
    }

    private void loadFresh() {
        JsonNode metaNode = readJson("meta.json");
        ZoneId zone = ZoneId.of(metaNode.get("timezone").asString());
        OffsetDateTime now = DataNormalizer.normalizeDateTime(metaNode.get("now").asString(), zone);
        this.meta = new MetaInfo(now, zone);

        Map<String, StudentRecord> loadedStudents = new LinkedHashMap<>();
        for (JsonNode n : readJson("students.json")) {
            String id = DataNormalizer.normalizeId(n.get("student_id").asString());
            loadedStudents.put(id, new StudentRecord(
                id,
                DataNormalizer.normalizeStudentName(n.get("name").asString()),
                n.get("grade").asInt(),
                DataNormalizer.normalizeId(n.get("coach_id").asString()),
                readNormalizedIdList(n.get("parent_ids")),
                n.get("status").asString().trim().toLowerCase(Locale.ROOT),
                DataNormalizer.parseFlexibleDate(n.get("joined_on").asString()),
                n.path("phone").asString("")
            ));
        }
        this.students = loadedStudents;

        Map<String, ParentRecord> loadedParents = new LinkedHashMap<>();
        for (JsonNode n : readJson("parents.json")) {
            String id = DataNormalizer.normalizeId(n.get("parent_id").asString());
            loadedParents.put(id, new ParentRecord(
                id,
                n.get("name").asString().trim(),
                readNormalizedIdList(n.get("student_ids")),
                n.path("phone").asString(""),
                n.path("email").asString("")
            ));
        }
        this.parents = loadedParents;

        Map<String, CoachRecord> loadedCoaches = new LinkedHashMap<>();
        for (JsonNode n : readJson("coaches.json")) {
            String id = DataNormalizer.normalizeId(n.get("coach_id").asString());
            loadedCoaches.put(id, new CoachRecord(
                id,
                n.get("name").asString().trim(),
                n.path("email").asString(""),
                readNormalizedIdList(n.get("student_ids"))
            ));
        }
        this.coaches = loadedCoaches;

        Map<String, RoadmapRecord> loadedRoadmaps = new LinkedHashMap<>();
        for (JsonNode n : readJson("roadmaps.json")) {
            String studentId = DataNormalizer.normalizeId(n.get("student_id").asString());
            LocalDate updatedAt = DataNormalizer.parseFlexibleDate(n.get("updated_at").asString());
            List<GoalRecord> goals = new ArrayList<>();
            for (JsonNode g : n.get("goals")) {
                List<MilestoneRecord> milestones = new ArrayList<>();
                for (JsonNode m : g.get("milestones")) {
                    milestones.add(new MilestoneRecord(
                        m.get("milestone_id").asString().trim(),
                        m.get("title").asString().trim(),
                        m.get("status").asString().trim().toLowerCase(Locale.ROOT),
                        DataNormalizer.parseFlexibleDate(m.get("due_date").asString())
                    ));
                }
                goals.add(new GoalRecord(
                    g.get("goal_id").asString().trim(),
                    g.get("title").asString().trim(),
                    List.copyOf(milestones)
                ));
            }
            loadedRoadmaps.put(studentId, new RoadmapRecord(studentId, updatedAt, List.copyOf(goals)));
        }
        this.roadmaps = loadedRoadmaps;

        // Deduplicate sessions by session_id (e.g. duplicate S057 in sessions.json) and normalize timestamps to IST
        Map<String, SessionRecord> loadedSessions = new LinkedHashMap<>();
        for (JsonNode n : readJson("sessions.json")) {
            String sessionId = DataNormalizer.normalizeId(n.get("session_id").asString());
            if (loadedSessions.containsKey(sessionId)) {
                continue;
            }
            loadedSessions.put(sessionId, new SessionRecord(
                sessionId,
                DataNormalizer.normalizeId(n.get("student_id").asString()),
                DataNormalizer.normalizeId(n.get("mentor_id").asString()),
                n.get("mentor_name").asString().trim(),
                n.get("type").asString().trim(),
                DataNormalizer.normalizeDateTime(n.get("start").asString(), zone),
                n.get("duration_min").asInt(),
                n.get("status").asString().trim().toLowerCase(Locale.ROOT),
                DataNormalizer.normalizeNullableText(optionalString(n, "internal_note")),
                DataNormalizer.normalizeNullableText(optionalString(n, "summary_for_family"))
            ));
        }
        this.sessions = loadedSessions;

        // Normalize lowercase student_ids (e.g. L010 "st003") and DD/MM/YYYY dates (e.g. L006, L023, L042)
        List<ProgressLogRecord> loadedLogs = new ArrayList<>();
        for (JsonNode n : readJson("progress_logs.json")) {
            loadedLogs.add(new ProgressLogRecord(
                DataNormalizer.normalizeId(n.get("log_id").asString()),
                DataNormalizer.normalizeId(n.get("student_id").asString()),
                DataNormalizer.parseFlexibleDate(n.get("date").asString()),
                n.get("text").asString().trim(),
                DataNormalizer.normalizeId(n.get("logged_by").asString())
            ));
        }
        this.progressLogs = loadedLogs;

        List<FaqRecord> loadedFaqs = new ArrayList<>();
        for (JsonNode n : readJson("faqs.json")) {
            loadedFaqs.add(new FaqRecord(
                DataNormalizer.normalizeId(n.get("faq_id").asString()),
                n.get("question").asString().trim(),
                n.get("answer").asString().trim(),
                n.get("category").asString().trim().toLowerCase(Locale.ROOT),
                DataNormalizer.parseFlexibleDate(n.get("updated_at").asString()),
                n.get("audience").asString().trim().toLowerCase(Locale.ROOT)
            ));
        }
        this.faqs = loadedFaqs;

        this.actionLog = new ArrayList<>();
        this.taskCounter = 0;
        this.feedbackCounter = 0;
    }

    private void appendAction(ActionLogEntry entry) {
        actionLog.add(entry);
        try {
            Path parent = actionsLogPath.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            String line = objectMapper.writeValueAsString(entry) + System.lineSeparator();
            Files.writeString(
                actionsLogPath,
                line,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND
            );
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to append to actions log: " + actionsLogPath, ex);
        }
    }

    private void clearActionsLogFile() {
        try {
            Files.deleteIfExists(actionsLogPath);
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to clear actions log: " + actionsLogPath, ex);
        }
    }

    private JsonNode readJson(String filename) {
        Path file = dataDir.resolve(filename);
        try {
            String content = Files.readString(file, StandardCharsets.UTF_8);
            return objectMapper.readTree(content);
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to read dataset file: " + file, ex);
        }
    }

    private List<String> readNormalizedIdList(JsonNode arrayNode) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (JsonNode item : arrayNode) {
            ids.add(DataNormalizer.normalizeId(item.asString()));
        }
        return List.copyOf(ids);
    }

    private static String optionalString(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null || child.isNull()) {
            return null;
        }
        return child.asString();
    }
}
