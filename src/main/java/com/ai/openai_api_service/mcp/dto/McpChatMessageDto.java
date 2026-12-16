package com.ai.openai_api_service.mcp.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Client-supplied conversation turn. Only {@code user} and {@code assistant} are accepted.
 */
public class McpChatMessageDto {

    @Schema(allowableValues = {"user", "assistant"}, example = "user")
    private String role;

    @Schema(example = "Create a task for project Alpha")
    private String content;

    public McpChatMessageDto() {
    }

    public McpChatMessageDto(String role, String content) {
        this.role = role;
        this.content = content;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }
}
