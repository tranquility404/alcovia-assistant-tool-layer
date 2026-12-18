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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "alcovia.actions-log-path=target/test-actions-quality.jsonl")
class DataQualityTest {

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
    void normalizesAaravKhannaAndReturnsBothAaravsForCoachC02() throws Exception {
        JsonNode r = call("list_students", "C02", "coach", Map.of("name", "Aarav"));
        assertTrue(r.get("ok").asBoolean());
        JsonNode list = r.get("data").get("students");
        assertEquals(2, list.size());
        assertEquals("Aarav Mehta", list.get(0).get("name").asString());
        assertEquals("Aarav Khanna", list.get(1).get("name").asString());
    }

    @Test
    void handlesNewStudentWithoutRoadmapOrLogs() throws Exception {
        JsonNode rm = call("get_roadmap", "ST015", "teen", Map.of("student_id", "ST015"));
        assertFalse(rm.get("ok").asBoolean());
        assertEquals("not_found", rm.get("error").get("code").asString());

        JsonNode logs = call("get_progress", "ST015", "teen", Map.of("student_id", "ST015"));
        assertTrue(logs.get("ok").asBoolean());
        assertEquals(0, logs.get("data").get("entries").size());
    }

    @Test
    void normalizesLowercaseStudentIdAndDmyProgressDates() throws Exception {
        // L010 has lowercase "st003"
        JsonNode st003 = call("get_progress", "ST003", "teen", Map.of(
            "student_id", "ST003",
            "from", "2026-11-01",
            "to", "2026-11-05"
        ));
        assertEquals(1, st003.get("data").get("entries").size());
        assertEquals("L010", st003.get("data").get("entries").get(0).get("log_id").asString());
        assertEquals("ST003", st003.get("data").get("entries").get(0).get("student_id").asString());

        // L006 has "17/12/2026"
        JsonNode st002 = call("get_progress", "ST002", "teen", Map.of(
            "student_id", "ST002",
            "from", "2026-12-17",
            "to", "2026-12-17"
        ));
        assertEquals(1, st002.get("data").get("entries").size());
        assertEquals("L006", st002.get("data").get("entries").get(0).get("log_id").asString());
        assertEquals("2026-12-17", st002.get("data").get("entries").get(0).get("date").asString());

        // L023 ("07/12/2026") and L042 ("09/11/2026")
        JsonNode st006 = call("get_progress", "ST006", "teen", Map.of("student_id", "ST006", "from", "2026-12-01"));
        assertEquals("L023", st006.get("data").get("entries").get(0).get("log_id").asString());
        assertEquals("2026-12-07", st006.get("data").get("entries").get(0).get("date").asString());

        JsonNode st011 = call("get_progress", "ST011", "teen", Map.of("student_id", "ST011", "from", "2026-11-01", "to", "2026-11-10"));
        assertEquals("L042", st011.get("data").get("entries").get(0).get("log_id").asString());
        assertEquals("2026-11-09", st011.get("data").get("entries").get(0).get("date").asString());
    }

    @Test
    void detectsRoadmapConflictWithNewerProgressLogL057() throws Exception {
        JsonNode st002 = call("get_roadmap", "ST002", "teen", Map.of("student_id", "ST002"));
        assertTrue(st002.get("ok").asBoolean());
        assertTrue(st002.get("data").has("warnings"));
        assertTrue(st002.get("data").get("warnings").get(0).asString().contains("L057"));

        JsonNode st001 = call("get_roadmap", "ST001", "teen", Map.of("student_id", "ST001"));
        assertFalse(st001.get("data").has("warnings"));
    }

    @Test
    void deduplicatesS057HandlesUtcAndStaleAndCancelledAndNullNotes() throws Exception {
        // S057 appears twice in sessions.json; must appear only once
        JsonNode st012All = call("list_sessions", "ST012", "teen", Map.of("student_id", "ST012"));
        List<String> st012Ids = new ArrayList<>();
        for (JsonNode s : st012All.get("data").get("sessions")) {
            st012Ids.add(s.get("session_id").asString());
        }
        assertEquals(1, st012Ids.stream().filter("S057"::equals).count());

        // S006 (2026-12-15, status="scheduled") is PAST, not upcoming
        assertFalse(call("list_sessions", "ST002", "teen", Map.of("student_id", "ST002", "status", "upcoming")).toString().contains("S006"));
        assertTrue(call("list_sessions", "ST002", "teen", Map.of("student_id", "ST002", "status", "past")).toString().contains("S006"));

        // S007 (2026-12-21T06:00:00Z = 11:30+05:30) is UPCOMING
        JsonNode st007Up = call("list_sessions", "ST007", "teen", Map.of("student_id", "ST007", "status", "upcoming"));
        assertEquals("S007", st007Up.get("data").get("sessions").get(0).get("session_id").asString());
        assertEquals("2026-12-21T11:30:00+05:30", st007Up.get("data").get("sessions").get(0).get("start").asString());

        // S008 (2026-12-20T12:30:00Z = 18:00+05:30) is PAST
        JsonNode st010Past = call("list_sessions", "ST010", "teen", Map.of("student_id", "ST010", "status", "past"));
        assertTrue(st010Past.toString().contains("2026-12-20T18:00:00+05:30"));

        // S009 (cancelled, future) excluded from both upcoming and past, present when omitted
        assertFalse(call("list_sessions", "ST004", "teen", Map.of("student_id", "ST004", "status", "upcoming")).toString().contains("S009"));
        assertFalse(call("list_sessions", "ST004", "teen", Map.of("student_id", "ST004", "status", "past")).toString().contains("S009"));
        assertTrue(call("list_sessions", "ST004", "teen", Map.of("student_id", "ST004")).toString().contains("S009"));

        // S011 null notes normalized to JSON null
        JsonNode st009Past = call("list_sessions", "ST009", "teen", Map.of("student_id", "ST009", "status", "past"));
        for (JsonNode s : st009Past.get("data").get("sessions")) {
            if ("S011".equals(s.get("session_id").asString())) {
                assertTrue(s.has("summary"));
                assertTrue(s.get("summary").isNull());
            }
        }
    }

    @Test
    void returnsLatestFaqVersionsAndEmptyOnUnrelatedQueries() throws Exception {
        JsonNode reschedule = call("search_faqs", "P001", "parent", Map.of("query", "how do I reschedule a session"));
        JsonNode rList = reschedule.get("data").get("results");
        assertTrue(rList.size() >= 1);
        assertEquals("F017", rList.get(0).get("faq_id").asString());
        assertFalse(reschedule.toString().contains("F002"));

        JsonNode refund = call("search_faqs", "P001", "parent", Map.of("query", "refund policy"));
        assertEquals("F018", refund.get("data").get("results").get(0).get("faq_id").asString());
        assertFalse(refund.toString().contains("F003"));

        // Unrelated topic must return empty list rather than guessing
        JsonNode unknown = call("search_faqs", "ST001", "teen", Map.of("query", "campus parking wifi password"));
        assertEquals(0, unknown.get("data").get("results").size());
    }
}
