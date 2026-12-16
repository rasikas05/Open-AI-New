package com.ai.openai_api_service.mcp.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP-scoped advice only — does not replace {@code GlobalExceptionHandler}.
 */
@RestControllerAdvice(basePackages = "com.ai.openai_api_service.mcp")
public class McpExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(McpExceptionHandler.class);

    @ExceptionHandler(McpException.class)
    public ResponseEntity<Map<String, Object>> handleMcpException(McpException e) {
        HttpStatus status = e.getStatus();
        if (status.is5xxServerError()) {
            log.warn("MCP error status={} message={}", status.value(), e.getMessage());
        } else {
            log.debug("MCP client error status={} message={}", status.value(), e.getMessage());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", e.getMessage() != null ? e.getMessage() : "MCP request failed");
        body.put("status", status.value());
        return ResponseEntity.status(status).body(body);
    }
}
