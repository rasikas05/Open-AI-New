package com.ai.openai_api_service.workmate.dto;

import com.ai.openai_api_service.mcp.dto.McpChatMessageDto;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.List;

/**
 * Homepages WorkMate chat body.
 * {@code tenantCode}/{@code userId} are EmployeePrincipal attribution after M2M binding —
 * not Cognito login proof.
 */
public class WorkMateChatRequest {

    @NotBlank(message = "tenantCode is required")
    @Size(max = 64)
    @Schema(example = "EM47JBNURMACJZ8F_DEM")
    private String tenantCode;

    @NotBlank(message = "userId is required")
    @Size(max = 128)
    @Schema(description = "Infor Homepages / M3 employee id for audit and confirmation binding")
    private String userId;

    @Size(max = 128)
    private String sessionId;

    @NotBlank(message = "message is required")
    @Size(max = 8000)
    private String message;

    private String conversationId;

    private List<McpChatMessageDto> history = new ArrayList<>();

    private String confirmationToken;

    public String getTenantCode() {
        return tenantCode;
    }

    public void setTenantCode(String tenantCode) {
        this.tenantCode = tenantCode;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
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
