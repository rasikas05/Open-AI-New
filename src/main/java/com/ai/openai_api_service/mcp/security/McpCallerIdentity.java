package com.ai.openai_api_service.mcp.security;

/**
 * Authenticated caller identity for MCP tool execution.
 * Cognito ID token is for Node meta only — never logged in full.
 */
public record McpCallerIdentity(String subject, String cognitoIdToken) {

    public boolean hasToken() {
        return cognitoIdToken != null && !cognitoIdToken.isBlank();
    }

    public boolean hasSubject() {
        return subject != null && !subject.isBlank();
    }
}
