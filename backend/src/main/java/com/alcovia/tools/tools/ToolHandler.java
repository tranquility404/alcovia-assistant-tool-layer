package com.alcovia.tools.tools;

import com.alcovia.tools.data.Caller;

import java.util.Map;

public interface ToolHandler {
    ToolSpec spec();

    Object execute(Caller caller, Map<String, Object> args);
}
