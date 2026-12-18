package com.alcovia.tools.ai;

import com.alcovia.tools.data.DataStore;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.*;

@RestController
@RequestMapping("/api")
public class AgentController {

    private final AgentService agentService;
    private final DataStore dataStore;

    public AgentController(AgentService agentService, DataStore dataStore) {
        this.agentService = agentService;
        this.dataStore = dataStore;
    }

    public record AgentChatRequest(
        @JsonProperty("caller_id") String callerId,
        String role,
        String message,
        @JsonProperty("conversation_id") String conversationId
    ) {}

    @GetMapping("/agent/status")
    public Map<String, Object> status() {
        return agentService.status();
    }

    @PostMapping(value = "/agent/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody AgentChatRequest request) {
        return agentService.streamChat(
            request.callerId(),
            request.role(),
            request.message(),
            request.conversationId()
        );
    }

    /**
     * Safe identity catalog (no phone numbers or emails) so the test frontend can switch between
     * teen, parent, and coach accounts effortlessly.
     */
    @GetMapping("/identities")
    public Map<String, Object> identities() {
        List<Map<String, Object>> teens = dataStore.getAllStudents().stream()
            .map(s -> Map.<String, Object>of(
                "caller_id", s.studentId(),
                "role", "teen",
                "name", s.name(),
                "detail", "Grade " + s.grade() + " · " + s.status() + " · Coach " + s.coachId()
            ))
            .toList();

        List<Map<String, Object>> parents = dataStore.getAllParents().stream()
            .map(p -> Map.<String, Object>of(
                "caller_id", p.parentId(),
                "role", "parent",
                "name", p.name(),
                "detail", "Children: " + String.join(", ", p.studentIds())
            ))
            .toList();

        List<Map<String, Object>> coaches = new ArrayList<>();
        for (String coachId : List.of("C01", "C02", "C03")) {
            dataStore.findCoach(coachId).ifPresent(c -> coaches.add(Map.of(
                "caller_id", c.coachId(),
                "role", "coach",
                "name", c.name(),
                "detail", "Students: " + String.join(", ", c.studentIds())
            )));
        }

        return Map.of(
            "teens", teens,
            "parents", parents,
            "coaches", coaches
        );
    }
}
