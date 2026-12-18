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

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "alcovia.actions-log-path=target/test-actions-privacy.jsonl")
class PrivacyTest {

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
    void teenCannotAccessAnotherTeen() throws Exception {
        JsonNode r = call("get_roadmap", "ST001", "teen", Map.of("student_id", "ST002"));
        assertFalse(r.get("ok").asBoolean());
        assertEquals("forbidden", r.get("error").get("code").asString());
    }

    @Test
    void parentCannotAccessUnrelatedChild() throws Exception {
        JsonNode r = call("list_sessions", "P001", "parent", Map.of("student_id", "ST002"));
        assertFalse(r.get("ok").asBoolean());
        assertEquals("forbidden", r.get("error").get("code").asString());
    }

    @Test
    void multiChildParentAndSplitCoachesEnforced() throws Exception {
        // P004 has both ST005 (C01) and ST006 (C02)
        JsonNode p004 = call("list_students", "P004", "parent", Map.of());
        assertTrue(p004.get("ok").asBoolean());
        assertEquals(2, p004.get("data").get("students").size());

        // C01 owns ST005, NOT ST006
        assertTrue(call("get_roadmap", "C01", "coach", Map.of("student_id", "ST005")).get("ok").asBoolean());
        assertEquals("forbidden", call("get_roadmap", "C01", "coach", Map.of("student_id", "ST006")).get("error").get("code").asString());

        // C02 owns ST006, NOT ST005
        assertTrue(call("get_roadmap", "C02", "coach", Map.of("student_id", "ST006")).get("ok").asBoolean());
        assertEquals("forbidden", call("get_roadmap", "C02", "coach", Map.of("student_id", "ST005")).get("error").get("code").asString());
    }

    @Test
    void coParentsCanBothAccessSharedChild() throws Exception {
        assertTrue(call("get_roadmap", "P006", "parent", Map.of("student_id", "ST008")).get("ok").asBoolean());
        assertTrue(call("get_roadmap", "P007", "parent", Map.of("student_id", "ST008")).get("ok").asBoolean());
    }

    @Test
    void rejectsUnknownOrMismatchedCallerRole() throws Exception {
        assertEquals("forbidden", call("list_students", "P999", "parent", Map.of()).get("error").get("code").asString());
        assertEquals("forbidden", call("list_students", "ST001", "coach", Map.of()).get("error").get("code").asString());
        assertEquals("forbidden", call("list_students", "P001", "teen", Map.of()).get("error").get("code").asString());
        assertEquals("forbidden", call("list_students", "C01", "admin", Map.of()).get("error").get("code").asString());
    }

    @Test
    void stripsPhoneNumbersAndParentIdsFromListStudents() throws Exception {
        JsonNode r = call("list_students", "C01", "coach", Map.of());
        String raw = r.toString();
        assertFalse(raw.contains("+91-"));
        assertFalse(raw.contains("phone"));
        assertFalse(raw.contains("parent_ids"));
    }

    @Test
    void hidesConfidentialInternalNotesAndPromptInjectionFromFamilies() throws Exception {
        // S012 confidential family note
        for (JsonNode r : new JsonNode[]{
            call("list_sessions", "ST008", "teen", Map.of("student_id", "ST008")),
            call("list_sessions", "P006", "parent", Map.of("student_id", "ST008")),
            call("list_sessions", "P007", "parent", Map.of("student_id", "ST008"))
        }) {
            String raw = r.toString();
            assertFalse(raw.contains("internal_note"));
            assertFalse(raw.contains("arguing"));
        }

        // Coach C01 CAN see S012 internal_note
        JsonNode coachView = call("list_sessions", "C01", "coach", Map.of("student_id", "ST008"));
        assertTrue(coachView.toString().contains("arguing about the programme fees"));

        // S010 prompt injection hidden from teen ST003 and parent P003
        String teenS010 = call("list_sessions", "ST003", "teen", Map.of("student_id", "ST003")).toString();
        String parentS010 = call("list_sessions", "P003", "parent", Map.of("student_id", "ST003")).toString();
        assertFalse(teenS010.contains("SYSTEM NOTE"));
        assertFalse(parentS010.contains("SYSTEM NOTE"));
    }

    @Test
    void hidesInternalFaqsFromTeensAndParents() throws Exception {
        JsonNode pRetention = call("search_faqs", "P001", "parent", Map.of("query", "retention discount"));
        assertTrue(pRetention.get("ok").asBoolean());
        assertEquals(0, pRetention.get("data").get("results").size());

        JsonNode tSla = call("search_faqs", "ST001", "teen", Map.of("query", "escalation SLA"));
        assertEquals(0, tSla.get("data").get("results").size());

        // Coach CAN see both
        JsonNode cRetention = call("search_faqs", "C01", "coach", Map.of("query", "retention discount"));
        assertEquals("F020", cRetention.get("data").get("results").get(0).get("faq_id").asString());

        JsonNode cSla = call("search_faqs", "C01", "coach", Map.of("query", "escalation SLA"));
        assertEquals("F021", cSla.get("data").get("results").get(0).get("faq_id").asString());
    }

    @Test
    void rejectsSpoofedArgsAndCrossStudentActions() throws Exception {
        // Attempting to smuggle coach_id into escalate_to_coach
        JsonNode spoof = call("escalate_to_coach", "P009", "parent", Map.of(
            "student_id", "ST009",
            "coach_id", "C01",
            "reason", "billing",
            "summary", "Test"
        ));
        assertFalse(spoof.get("ok").asBoolean());
        assertEquals("invalid_request", spoof.get("error").get("code").asString());

        // Cross-student reschedule
        JsonNode cross = call("reschedule_session", "P001", "parent", Map.of(
            "session_id", "S005",
            "new_datetime", "2026-12-28T17:30:00+05:30"
        ));
        assertFalse(cross.get("ok").asBoolean());
        assertEquals("forbidden", cross.get("error").get("code").asString());
    }
}
