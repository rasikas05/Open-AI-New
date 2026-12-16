package com.ai.openai_api_service.mcp.service;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Strips LLM-supplied identity fields that must never authorize MCP writes.
 */
public final class McpArgumentSanitizer {

    private static final Set<String> DENYLIST = Set.of(
            "createdby",
            "created_by",
            "userid",
            "user_id",
            "cognitoid",
            "cognito_id",
            "cognitosub",
            "cognito_sub",
            "sub",
            "employeeid",
            "employee_id",
            "mongouserid",
            "mongo_user_id",
            "ownerid",
            "owner_id"
    );

    private McpArgumentSanitizer() {
    }

    public static Map<String, Object> sanitize(Map<String, Object> arguments) {
        if (arguments == null || arguments.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> clean = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : arguments.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            String key = entry.getKey().trim();
            if (key.isEmpty()) {
                continue;
            }
            if (DENYLIST.contains(key.toLowerCase(Locale.ROOT))) {
                continue;
            }
            clean.put(key, entry.getValue());
        }
        return clean;
    }
}
