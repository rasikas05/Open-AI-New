package com.ai.openai_api_service.mcp.service;

import java.util.Locale;
import java.util.Set;

/**
 * Write tools that require server-side confirmation before MCP execution.
 */
public final class McpWriteTools {

    public static final String CREATE_TASK = "createTask";
    public static final String CREATE_INCIDENT = "createIncidentTicket";

    private static final Set<String> WRITE_TOOLS = Set.of(
            CREATE_TASK.toLowerCase(Locale.ROOT),
            CREATE_INCIDENT.toLowerCase(Locale.ROOT)
    );

    private McpWriteTools() {
    }

    public static boolean isWriteTool(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return false;
        }
        return WRITE_TOOLS.contains(toolName.trim().toLowerCase(Locale.ROOT));
    }
}
