package com.ai.openai_api_service.mcp.service;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class McpArgumentSanitizerTest {

    @Test
    void stripsIdentityFields() {
        Map<String, Object> clean = McpArgumentSanitizer.sanitize(Map.of(
                "title", "Bug",
                "createdBy", "evil-id",
                "userId", "u1",
                "cognito_sub", "sub",
                "projectId", "p1"
        ));
        assertEquals("Bug", clean.get("title"));
        assertEquals("p1", clean.get("projectId"));
        assertFalse(clean.containsKey("createdBy"));
        assertFalse(clean.containsKey("userId"));
        assertFalse(clean.containsKey("cognito_sub"));
    }
}
