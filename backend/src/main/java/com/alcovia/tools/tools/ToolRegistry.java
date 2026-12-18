package com.alcovia.tools.tools;

import com.alcovia.tools.authz.AuthorizationService;
import com.alcovia.tools.data.Caller;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Auto-discovers all {@link ToolHandler} beans so {@code GET /tools} and
 * {@code POST /tools/{tool_name}} share one source of truth and can never drift out of sync.
 */
@Service
public class ToolRegistry {

    private final AuthorizationService authz;
    private final Map<String, ToolHandler> handlers;

    public ToolRegistry(AuthorizationService authz, List<ToolHandler> handlerList) {
        this.authz = authz;
        Map<String, ToolHandler> map = new LinkedHashMap<>();
        for (ToolHandler handler : handlerList) {
            map.put(handler.spec().name(), handler);
        }
        // Keep a deterministic order matching the assignment brief
        List<String> order = List.of(
            "list_students",
            "get_roadmap",
            "list_sessions",
            "get_progress",
            "search_faqs",
            "reschedule_session",
            "escalate_to_coach",
            "log_feedback"
        );
        Map<String, ToolHandler> ordered = new LinkedHashMap<>();
        for (String name : order) {
            if (map.containsKey(name)) {
                ordered.put(name, map.remove(name));
            }
        }
        ordered.putAll(map);
        this.handlers = Collections.unmodifiableMap(ordered);
    }

    public List<ToolSpec> listTools() {
        return handlers.values().stream()
            .map(ToolHandler::spec)
            .toList();
    }

    public Object invoke(String toolName, String rawCallerId, String rawRole, Map<String, Object> args) {
        ToolHandler handler = handlers.get(toolName);
        if (handler == null) {
            throw new ToolException(ErrorCode.NOT_FOUND, "Unknown tool: " + toolName);
        }
        Caller caller = authz.authenticateCaller(rawCallerId, rawRole)
            .orElseThrow(() -> new ToolException(
                ErrorCode.FORBIDDEN,
                "Invalid or unauthorized caller identity (caller_id and role do not match a known account)."
            ));
        return invokeWithCaller(toolName, caller, args);
    }

    /**
     * Used by the AI agent so the authenticated caller is bound server-side and can never be
     * overridden by model-generated arguments.
     */
    public Object invokeWithCaller(String toolName, Caller caller, Map<String, Object> args) {
        ToolHandler handler = handlers.get(toolName);
        if (handler == null) {
            throw new ToolException(ErrorCode.NOT_FOUND, "Unknown tool: " + toolName);
        }
        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        return handler.execute(caller, safeArgs);
    }
}
