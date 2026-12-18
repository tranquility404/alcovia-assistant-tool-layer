package com.alcovia.tools.api;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ToolResponse(
    boolean ok,
    Object data,
    ToolError error
) {
    public record ToolError(String code, String message) {}

    public static ToolResponse success(Object data) {
        return new ToolResponse(true, data, null);
    }

    public static ToolResponse failure(String code, String message) {
        return new ToolResponse(false, null, new ToolError(code, message));
    }
}
