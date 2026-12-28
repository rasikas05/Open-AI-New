package com.ai.openai_api_service.mcp.security;

/**
 * Authenticated caller identity for MCP tool execution.
 * Subject is the Spring-authenticated caller (or WorkMate tenant|user key).
 * Cognito ID token is unused by Node M2M MCP and is never logged in full.
 */
public record McpCallerIdentity(String subject, String cognitoIdToken) {

    public boolean hasToken() {
        return cognitoIdToken != null && !cognitoIdToken.isBlank();
    }

    public boolean hasSubject() {
        return subject != null && !subject.isBlank();
    }
}
