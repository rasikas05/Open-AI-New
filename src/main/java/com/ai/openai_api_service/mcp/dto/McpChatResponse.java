package com.ai.openai_api_service.mcp.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * Response for standalone MCP chat. Keeps {@code tools} for Phase 1 compatibility.
 */
public class McpChatResponse {

    private boolean success;
    private String message;
    private String conversationId;
    private List<McpToolDefinitionDto> tools = new ArrayList<>();
    private List<String> toolsUsed = new ArrayList<>();
    private String confirmationToken;
    private String pendingTool;

    public McpChatResponse() {
    }

    public McpChatResponse(boolean success, String message, String conversationId, List<McpToolDefinitionDto> tools) {
        this.success = success;
        this.message = message;
        this.conversationId = conversationId;
        this.tools = tools != null ? tools : new ArrayList<>();
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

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

    public List<McpToolDefinitionDto> getTools() {
        return tools;
    }

    public void setTools(List<McpToolDefinitionDto> tools) {
        this.tools = tools != null ? tools : new ArrayList<>();
    }

    public List<String> getToolsUsed() {
        return toolsUsed;
    }

    public void setToolsUsed(List<String> toolsUsed) {
        this.toolsUsed = toolsUsed != null ? toolsUsed : new ArrayList<>();
    }

    public String getConfirmationToken() {
        return confirmationToken;
    }

    public void setConfirmationToken(String confirmationToken) {
        this.confirmationToken = confirmationToken;
    }

    public String getPendingTool() {
        return pendingTool;
    }

    public void setPendingTool(String pendingTool) {
        this.pendingTool = pendingTool;
    }
}
