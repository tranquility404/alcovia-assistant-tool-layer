package com.alcovia.tools.tools;

public enum ErrorCode {
    FORBIDDEN("forbidden"),
    NOT_FOUND("not_found"),
    INVALID_REQUEST("invalid_request"),
    NEEDS_CLARIFICATION("needs_clarification");

    private final String code;

    ErrorCode(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
