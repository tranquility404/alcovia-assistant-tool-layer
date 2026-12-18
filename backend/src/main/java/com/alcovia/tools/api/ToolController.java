package com.alcovia.tools.api;

import com.alcovia.tools.data.DataStore;
import com.alcovia.tools.tools.ErrorCode;
import com.alcovia.tools.tools.ToolException;
import com.alcovia.tools.tools.ToolRegistry;
import com.alcovia.tools.tools.ToolSpec;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
public class ToolController {

    private final ToolRegistry toolRegistry;
    private final DataStore dataStore;

    public ToolController(ToolRegistry toolRegistry, DataStore dataStore) {
        this.toolRegistry = toolRegistry;
        this.dataStore = dataStore;
    }

    @GetMapping("/tools")
    public List<ToolSpec> listTools() {
        return toolRegistry.listTools();
    }

    @PostMapping("/tools/{toolName}")
    public ToolResponse callTool(@PathVariable String toolName, @RequestBody ToolRequest request) {
        if (request == null) {
            throw new ToolException(ErrorCode.INVALID_REQUEST, "Request body is required.");
        }
        Object data = toolRegistry.invoke(toolName, request.callerId(), request.role(), request.args());
        return ToolResponse.success(data);
    }

    @PostMapping("/reset")
    public ToolResponse reset() {
        dataStore.reset();
        return ToolResponse.success(Map.of(
            "reset", true,
            "now", DataStore.formatOffset(dataStore.getMeta().now())
        ));
    }

    @GetMapping("/api/meta")
    public Map<String, Object> meta() {
        return Map.of(
            "now", DataStore.formatOffset(dataStore.getMeta().now()),
            "timezone", dataStore.getMeta().timezone().toString(),
            "action_count", dataStore.getActionLog().size()
        );
    }

    @GetMapping("/api/actions-log")
    public Map<String, Object> actionsLog() {
        return Map.of("entries", dataStore.getActionLog());
    }

    @ExceptionHandler(ToolException.class)
    public ResponseEntity<ToolResponse> handleToolException(ToolException ex) {
        return ResponseEntity.ok(ToolResponse.failure(ex.errorCode().code(), ex.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ToolResponse> handleMalformedJson(HttpMessageNotReadableException ex) {
        return ResponseEntity.ok(ToolResponse.failure(
            ErrorCode.INVALID_REQUEST.code(),
            "Malformed JSON request body."
        ));
    }
}
