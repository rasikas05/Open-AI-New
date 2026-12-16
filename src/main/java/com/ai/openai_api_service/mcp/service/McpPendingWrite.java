package com.ai.openai_api_service.mcp.service;

import java.time.Instant;
import java.util.Map;

/**
 * Server-side pending write awaiting one-time confirmation.
 */
public record McpPendingWrite(
        String confirmationToken,
        String subject,
        String toolName,
        Map<String, Object> arguments,
        Instant expiresAt,
        boolean used
) {
    public McpPendingWrite markUsed() {
        return new McpPendingWrite(confirmationToken, subject, toolName, arguments, expiresAt, true);
    }
}
