package com.alcovia.tools.ai;

import com.alcovia.tools.data.Caller;
import com.alcovia.tools.tools.ToolException;
import com.alcovia.tools.tools.ToolRegistry;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Per-request Spring AI tool adapter bound strictly to the authenticated server-side {@link Caller}.
 * Notice {@code caller_id} and {@code role} are NOT parameters of any {@code @Tool} method, so the LLM
 * can never spoof or override identity. Every invocation emits start/result SSE events in real time.
 */
public class AlcoviaAgentTools {

    private final Caller caller;
    private final ToolRegistry toolRegistry;
    private final ObjectMapper objectMapper;
    private final BiConsumer<String, Map<String, Object>> eventSink;
    private int callCount = 0;

    public AlcoviaAgentTools(
        Caller caller,
        ToolRegistry toolRegistry,
        ObjectMapper objectMapper,
        BiConsumer<String, Map<String, Object>> eventSink
    ) {
        this.caller = caller;
        this.toolRegistry = toolRegistry;
        this.objectMapper = objectMapper;
        this.eventSink = eventSink;
    }

    public int getCallCount() {
        return callCount;
    }

    @Tool(name = "list_students", description = "List the students this caller can view or act for. Omit 'name' to list all linked children/assigned students; never pass the parent's or coach's own name.")
    public String listStudents(
        @ToolParam(required = false, description = "Optional student name filter (student names only, never parent/coach name).") String name
    ) {
        Map<String, Object> args = new LinkedHashMap<>();
        if (name != null && !name.isBlank()) {
            args.put("name", name);
        }
        return runTool("list_students", args);
    }

    @Tool(name = "get_roadmap", description = "Fetch a student's roadmap of goals, milestones, and any conflict warnings.")
    public String getRoadmap(
        @ToolParam(description = "Student identifier, e.g. 'ST001'.") String student_id
    ) {
        return runTool("get_roadmap", mapOf("student_id", student_id));
    }

    @Tool(name = "list_sessions", description = "List a student's mentor sessions sorted earliest first (status: 'upcoming', 'past', or omitted).")
    public String listSessions(
        @ToolParam(description = "Student identifier, e.g. 'ST001'.") String student_id,
        @ToolParam(required = false, description = "Optional filter: 'upcoming' or 'past'.") String status
    ) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("student_id", student_id);
        if (status != null && !status.isBlank()) {
            args.put("status", status);
        }
        return runTool("list_sessions", args);
    }

    @Tool(name = "get_progress", description = "Fetch dated progress log entries for a student in an optional inclusive YYYY-MM-DD date range.")
    public String getProgress(
        @ToolParam(description = "Student identifier, e.g. 'ST012'.") String student_id,
        @ToolParam(required = false, description = "Optional inclusive start date in YYYY-MM-DD format.") String from,
        @ToolParam(required = false, description = "Optional inclusive end date in YYYY-MM-DD format.") String to
    ) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("student_id", student_id);
        if (from != null && !from.isBlank()) {
            args.put("from", from);
        }
        if (to != null && !to.isBlank()) {
            args.put("to", to);
        }
        return runTool("get_progress", args);
    }

    @Tool(name = "search_faqs", description = "Search Alcovia program FAQs and latest policies. Internal FAQs are hidden from teens and parents.")
    public String searchFaqs(
        @ToolParam(description = "Natural-language search query.") String query
    ) {
        return runTool("search_faqs", mapOf("query", query));
    }

    @Tool(name = "reschedule_session", description = "Move an upcoming scheduled session to a new ISO-8601 datetime WITH explicit timezone offset (enforces 12h notice, 3/month cap, winter break, and conflict checks).")
    public String rescheduleSession(
        @ToolParam(description = "Session identifier, e.g. 'S005'.") String session_id,
        @ToolParam(description = "New ISO-8601 datetime with explicit offset, e.g. '2026-12-28T17:30:00+05:30'.") String new_datetime
    ) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("session_id", session_id);
        args.put("new_datetime", new_datetime);
        return runTool("reschedule_session", args);
    }

    @Tool(name = "escalate_to_coach", description = "Create a follow-up task for the student's assigned coach (coach_id is derived server-side).")
    public String escalateToCoach(
        @ToolParam(description = "Student identifier, e.g. 'ST009'.") String student_id,
        @ToolParam(description = "Short reason category, e.g. 'mentor_change', 'pause_request', 'billing'.") String reason,
        @ToolParam(description = "Clear factual summary for the coach.") String summary
    ) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("student_id", student_id);
        args.put("reason", reason);
        args.put("summary", summary);
        return runTool("escalate_to_coach", args);
    }

    @Tool(name = "log_feedback", description = "Record feedback or a complaint associated with an authorized student.")
    public String logFeedback(
        @ToolParam(description = "Student identifier, e.g. 'ST010'.") String student_id,
        @ToolParam(description = "Feedback or complaint text to record.") String text
    ) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("student_id", student_id);
        args.put("text", text);
        return runTool("log_feedback", args);
    }

    private String runTool(String name, Map<String, Object> args) {
        callCount++;
        String callId = UUID.randomUUID().toString().substring(0, 8);
        long startNanos = System.nanoTime();

        eventSink.accept("tool_call_start", Map.of(
            "id", callId,
            "tool", name,
            "args", args,
            "timestamp", Instant.now().toString()
        ));

        Map<String, Object> envelope = new LinkedHashMap<>();
        String errorCode = null;
        boolean ok;
        try {
            Object data = toolRegistry.invokeWithCaller(name, caller, args);
            ok = true;
            envelope.put("ok", true);
            envelope.put("data", data);
        } catch (ToolException ex) {
            ok = false;
            errorCode = ex.errorCode().code();
            envelope.put("ok", false);
            envelope.put("error", Map.of("code", errorCode, "message", ex.getMessage()));
        }

        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        Map<String, Object> resultEvent = new LinkedHashMap<>();
        resultEvent.put("id", callId);
        resultEvent.put("tool", name);
        resultEvent.put("ok", ok);
        resultEvent.put("errorCode", errorCode);
        resultEvent.put("durationMs", durationMs);
        resultEvent.put("result", envelope);
        eventSink.accept("tool_call_result", resultEvent);

        return objectMapper.writeValueAsString(envelope);
    }

    private static Map<String, Object> mapOf(String k, Object v) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (v != null) {
            map.put(k, v);
        }
        return map;
    }
}
