package com.alcovia.tools.ai;

import com.alcovia.tools.authz.AuthorizationService;
import com.alcovia.tools.data.AlcoviaProperties;
import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.tools.ToolRegistry;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
public class AgentService {

    private final ChatClient chatClient;
    private final ToolRegistry toolRegistry;
    private final AuthorizationService authz;
    private final AgentGuardrails guardrails;
    private final DataStore dataStore;
    private final AlcoviaProperties properties;
    private final ObjectMapper objectMapper;
    private final Resource systemPromptResource;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public AgentService(
        ChatClient.Builder chatClientBuilder,
        ToolRegistry toolRegistry,
        AuthorizationService authz,
        AgentGuardrails guardrails,
        DataStore dataStore,
        AlcoviaProperties properties,
        ObjectMapper objectMapper,
        @Value("classpath:prompts/alcovia-assistant.st") Resource systemPromptResource
    ) {
        int maxMessages = properties.ai() != null && properties.ai().maxMessages() > 0
            ? properties.ai().maxMessages()
            : 12;
        ChatMemory chatMemory = MessageWindowChatMemory.builder()
            .maxMessages(maxMessages)
            .build();
        this.chatClient = chatClientBuilder
            .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
            .build();
        this.toolRegistry = toolRegistry;
        this.authz = authz;
        this.guardrails = guardrails;
        this.dataStore = dataStore;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.systemPromptResource = systemPromptResource;
    }

    public Map<String, Object> status() {
        return Map.of(
            "configured", properties.ai() != null && properties.ai().isConfigured(),
            "api", "responses",
            "model", properties.ai() != null ? properties.ai().model() : "unconfigured",
            "now", DataStore.formatOffset(dataStore.getMeta().now()),
            "timezone", dataStore.getMeta().timezone().toString()
        );
    }

    public SseEmitter streamChat(String rawCallerId, String rawRole, String message, String conversationId) {
        SseEmitter emitter = new SseEmitter(120_000L);
        String convId = (conversationId == null || conversationId.isBlank())
            ? UUID.randomUUID().toString()
            : conversationId.trim();

        executor.submit(() -> runStream(emitter, rawCallerId, rawRole, message, convId));
        return emitter;
    }

    private void runStream(SseEmitter emitter, String rawCallerId, String rawRole, String message, String convId) {
        Object writeLock = new Object();
        try {
            Optional<Caller> maybeCaller = authz.authenticateCaller(rawCallerId, rawRole);
            if (maybeCaller.isEmpty()) {
                emit(emitter, writeLock, "error", Map.of(
                    "code", "forbidden",
                    "message", "Invalid or unauthorized caller identity (caller_id and role do not match a known account)."
                ));
                emitter.complete();
                return;
            }
            Caller caller = maybeCaller.get();
            // Scope conversation memory to the authenticated caller so histories can never bleed across users
            String scopedConvId = caller.role().value() + ":" + caller.callerId() + ":" + convId;

            emit(emitter, writeLock, "meta", Map.of(
                "caller_id", caller.callerId(),
                "role", caller.role().value(),
                "conversation_id", convId,
                "model", properties.ai() != null ? properties.ai().model() : "unconfigured",
                "now", DataStore.formatOffset(dataStore.getMeta().now())
            ));

            AgentGuardrails.GuardrailResult inputCheck = guardrails.inspectInput(caller, message);
            Map<String, Object> inputPayload = new LinkedHashMap<>();
            inputPayload.put("passed", inputCheck.passed());
            inputPayload.put("checks", inputCheck.checks());
            inputPayload.put("blockedReason", inputCheck.reason());
            emit(emitter, writeLock, "guardrail_input", inputPayload);

            if (!inputCheck.passed()) {
                emit(emitter, writeLock, "token", Map.of("delta", inputCheck.reason()));
                emit(emitter, writeLock, "done", Map.of(
                    "fullText", inputCheck.reason(),
                    "toolCallCount", 0,
                    "blocked", true
                ));
                emitter.complete();
                return;
            }

            if (properties.ai() == null || !properties.ai().isConfigured()) {
                emit(emitter, writeLock, "error", Map.of(
                    "code", "ai_not_configured",
                    "message", "No OPENAI_API_KEY configured on the backend. Set OPENAI_API_KEY (and optionally OPENAI_BASE_URL / OPENAI_MODEL) and restart to enable live LLM responses. You can still test all 8 tools instantly in the Direct Tool Playground tab."
                ));
                emitter.complete();
                return;
            }

            AlcoviaAgentTools toolAdapter = new AlcoviaAgentTools(
                caller,
                toolRegistry,
                objectMapper,
                (event, payload) -> emit(emitter, writeLock, event, payload)
            );

            String callerName = resolveCallerName(caller);
            StringBuilder fullBuffer = new StringBuilder();
            chatClient.prompt()
                .system(s -> s.text(systemPromptResource)
                    .param("now", DataStore.formatOffset(dataStore.getMeta().now()))
                    .param("timezone", dataStore.getMeta().timezone().toString())
                    .param("callerName", callerName)
                    .param("callerId", caller.callerId())
                    .param("role", caller.role().value()))
                .user(inputCheck.sanitizedText())
                .tools(toolAdapter)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, scopedConvId))
                .stream()
                .content()
                .doOnNext(chunk -> {
                    fullBuffer.append(chunk);
                    emit(emitter, writeLock, "token", Map.of("delta", chunk));
                })
                .blockLast();

            AgentGuardrails.GuardrailResult outputCheck = guardrails.inspectOutput(caller, fullBuffer.toString());
            Map<String, Object> outputPayload = new LinkedHashMap<>();
            outputPayload.put("passed", outputCheck.passed());
            outputPayload.put("checks", outputCheck.checks());
            outputPayload.put("redacted", outputCheck.redacted());
            outputPayload.put("findings", outputCheck.reason());
            emit(emitter, writeLock, "guardrail_output", outputPayload);

            emit(emitter, writeLock, "done", Map.of(
                "fullText", outputCheck.sanitizedText(),
                "toolCallCount", toolAdapter.getCallCount(),
                "blocked", !outputCheck.passed(),
                "redacted", outputCheck.redacted()
            ));
            emitter.complete();
        } catch (Exception ex) {
            emit(emitter, writeLock, "error", Map.of(
                "code", "agent_error",
                "message", ex.getMessage() != null ? ex.getMessage() : "Unexpected error while streaming agent response."
            ));
            emitter.complete();
        }
    }

    private String resolveCallerName(Caller caller) {
        return switch (caller.role()) {
            case TEEN -> dataStore.findStudent(caller.callerId()).map(s -> s.name()).orElse(caller.callerId());
            case PARENT -> dataStore.findParent(caller.callerId()).map(p -> p.name()).orElse(caller.callerId());
            case COACH -> dataStore.findCoach(caller.callerId()).map(c -> c.name()).orElse(caller.callerId());
        };
    }

    private void emit(SseEmitter emitter, Object lock, String eventName, Map<String, Object> payload) {
        synchronized (lock) {
            try {
                emitter.send(SseEmitter.event()
                    .name(eventName)
                    .data(objectMapper.writeValueAsString(payload)));
            } catch (IOException ignored) {
                // Client disconnected mid-stream
            }
        }
    }
}
