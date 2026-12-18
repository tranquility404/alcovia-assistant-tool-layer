package com.alcovia.tools.tools;

public class ToolException extends RuntimeException {

    private final ErrorCode errorCode;

    public ToolException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }
}
