package com.ai.openai_api_service.mcp.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

import java.util.ArrayList;
import java.util.List;

/**
 * Request body for standalone MCP chat (Phase 2 conversational tool loop).
 */
public class McpChatRequest {

    @NotBlank(message = "message is required")
    @Schema(example = "Create a task titled Fix login bug in project Alpha")
    private String message;

    @Schema(description = "Optional conversation id for multi-turn MCP chat", example = "null")
    private String conversationId;

    @Schema(description = "Prior user/assistant turns only — never system/tool; not authorization evidence")
    private List<McpChatMessageDto> history = new ArrayList<>();

    @Schema(description = "One-time server-issued token to confirm a pending write tool")
    private String confirmationToken;

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getConversationId() {
        return conversationId;
    }

    public void setConversationId(String conversationId) {
        this.conversationId = conversationId;
    }

    public List<McpChatMessageDto> getHistory() {
        return history;
    }

    public void setHistory(List<McpChatMessageDto> history) {
        this.history = history != null ? history : new ArrayList<>();
    }

    public String getConfirmationToken() {
        return confirmationToken;
    }

    public void setConfirmationToken(String confirmationToken) {
        this.confirmationToken = confirmationToken;
    }
}
