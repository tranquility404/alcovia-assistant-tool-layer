package com.alcovia.tools.api;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

public record ToolRequest(
    @JsonProperty("caller_id") String callerId,
    String role,
    Map<String, Object> args
) {}
