package com.alcovia.tools;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "alcovia.actions-log-path=target/test-actions-ops.jsonl")
class ActionsTest {

    private static final Path LOG_PATH = Path.of("target/test-actions-ops.jsonl");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void resetState() throws Exception {
        mockMvc.perform(post("/reset")).andExpect(status().isOk());
    }

    private JsonNode call(String tool, String callerId, String role, Map<String, Object> args) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
            "caller_id", callerId,
            "role", role,
            "args", args
        ));
        String resp = mockMvc.perform(post("/tools/" + tool)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
        return objectMapper.readTree(resp);
    }

    @Test
    void reschedulePersistsInSubsequentReadsLogsAndResets() throws Exception {
        JsonNode moved = call("reschedule_session", "P014", "parent", Map.of(
            "session_id", "S005",
            "new_datetime", "2026-12-28T12:00:00Z" // 17:30 IST
        ));
        assertTrue(moved.get("ok").asBoolean());
        assertEquals("2026-12-28T17:30:00+05:30", moved.get("data").get("session").get("start").asString());

        JsonNode sessions = call("list_sessions", "P014", "parent", Map.of("student_id", "ST014", "status", "upcoming"));
        assertTrue(sessions.toString().contains("2026-12-28T17:30:00+05:30"));

        assertTrue(Files.exists(LOG_PATH));
        List<String> lines = Files.readAllLines(LOG_PATH);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("reschedule_session"));

        // Reset restores original S005 time and removes actions_log.jsonl
        mockMvc.perform(post("/reset")).andExpect(status().isOk());
        assertFalse(Files.exists(LOG_PATH));
        JsonNode restored = call("list_sessions", "P014", "parent", Map.of("student_id", "ST014", "status", "upcoming"));
        assertTrue(restored.toString().contains("2026-12-29T16:30:00+05:30"));
    }

    @Test
    void enforcesNoticePeriodWinterBreakStatusAndMissingTimezone() throws Exception {
        // S007 starts in 1.5h (< 12h policy F017)
        assertEquals("invalid_request", call("reschedule_session", "P008", "parent", Map.of(
            "session_id", "S007",
            "new_datetime", "2026-12-28T17:00:00+05:30"
        )).get("error").get("code").asString());

        // S006 past stale scheduled
        assertEquals("invalid_request", call("reschedule_session", "P002", "parent", Map.of(
            "session_id", "S006",
            "new_datetime", "2026-12-28T17:00:00+05:30"
        )).get("error").get("code").asString());

        // S009 cancelled
        assertEquals("invalid_request", call("reschedule_session", "P005", "parent", Map.of(
            "session_id", "S009",
            "new_datetime", "2026-12-28T17:00:00+05:30"
        )).get("error").get("code").asString());

        // Winter break (2026-12-30 to 2027-01-03, policy F016)
        assertEquals("invalid_request", call("reschedule_session", "P014", "parent", Map.of(
            "session_id", "S005",
            "new_datetime", "2026-12-31T17:00:00+05:30"
        )).get("error").get("code").asString());

        // Missing timezone offset -> needs_clarification
        assertEquals("needs_clarification", call("reschedule_session", "P014", "parent", Map.of(
            "session_id", "S005",
            "new_datetime", "2026-12-28T17:00:00"
        )).get("error").get("code").asString());
    }

    @Test
    void rejectsMentorAndStudentTimeConflicts() throws Exception {
        // S002 (ST005, M01) moved onto S001 (ST001, M01, 2026-12-22T18:00:00+05:30) -> mentor conflict
        JsonNode mentorClash = call("reschedule_session", "P004", "parent", Map.of(
            "session_id", "S002",
            "new_datetime", "2026-12-22T18:15:00+05:30"
        ));
        assertFalse(mentorClash.get("ok").asBoolean());
        assertEquals("invalid_request", mentorClash.get("error").get("code").asString());
        assertTrue(mentorClash.get("error").get("message").asString().contains("mentor"));

        // S003 (ST006, M02) moved onto S004 (ST006, M03, 2026-12-24T17:00:00+05:30) -> student conflict
        JsonNode studentClash = call("reschedule_session", "P004", "parent", Map.of(
            "session_id", "S003",
            "new_datetime", "2026-12-24T17:00:00+05:30"
        ));
        assertFalse(studentClash.get("ok").asBoolean());
        assertEquals("invalid_request", studentClash.get("error").get("code").asString());
        assertTrue(studentClash.get("error").get("message").asString().contains("student"));
    }

    @Test
    void enforcesThreeReschedulesPerStudentPerMonthCap() throws Exception {
        assertTrue(call("reschedule_session", "P014", "parent", Map.of("session_id", "S005", "new_datetime", "2026-12-28T14:00:00+05:30")).get("ok").asBoolean());
        assertTrue(call("reschedule_session", "P014", "parent", Map.of("session_id", "S005", "new_datetime", "2026-12-28T15:00:00+05:30")).get("ok").asBoolean());
        assertTrue(call("reschedule_session", "P014", "parent", Map.of("session_id", "S005", "new_datetime", "2026-12-28T16:00:00+05:30")).get("ok").asBoolean());

        JsonNode fourth = call("reschedule_session", "P014", "parent", Map.of("session_id", "S005", "new_datetime", "2026-12-28T17:00:00+05:30"));
        assertFalse(fourth.get("ok").asBoolean());
        assertEquals("invalid_request", fourth.get("error").get("code").asString());
        assertTrue(fourth.get("error").get("message").asString().contains("limit"));
    }

    @Test
    void clarifiesMissingStudentForMultiChildParentAndHandlesUnknownTool() throws Exception {
        JsonNode clarify = call("get_roadmap", "P004", "parent", Map.of());
        assertEquals("needs_clarification", clarify.get("error").get("code").asString());

        JsonNode unknown = call("nonexistent_tool", "P001", "parent", Map.of());
        assertEquals("not_found", unknown.get("error").get("code").asString());
    }
}
