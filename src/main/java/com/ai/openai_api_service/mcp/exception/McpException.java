package com.ai.openai_api_service.mcp.exception;

import org.springframework.http.HttpStatus;

/**
 * Safe, client-facing MCP error with an associated HTTP status.
 */
public class McpException extends RuntimeException {

    private final HttpStatus status;

    public McpException(HttpStatus status, String message) {
        super(message);
        this.status = status != null ? status : HttpStatus.INTERNAL_SERVER_ERROR;
    }

    public McpException(HttpStatus status, String message, Throwable cause) {
        super(message, cause);
        this.status = status != null ? status : HttpStatus.INTERNAL_SERVER_ERROR;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
