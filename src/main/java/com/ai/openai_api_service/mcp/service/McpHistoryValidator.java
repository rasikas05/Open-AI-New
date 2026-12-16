package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.dto.McpChatMessageDto;
import com.ai.openai_api_service.mcp.exception.McpException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Validates client history: user/assistant only; enforces size limits.
 * History is context only — never authorization evidence.
 */
@Component
public class McpHistoryValidator {

    public static final int MAX_MESSAGES = 12;
    public static final int MAX_CONTENT_CHARS = 4000;
    public static final int MAX_TOTAL_CHARS = 24_000;

    public List<McpChatMessageDto> validate(List<McpChatMessageDto> history) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        if (history.size() > MAX_MESSAGES) {
            throw new McpException(
                    HttpStatus.BAD_REQUEST,
                    "history exceeds max of " + MAX_MESSAGES + " messages"
            );
        }
        List<McpChatMessageDto> cleaned = new ArrayList<>(history.size());
        int total = 0;
        for (McpChatMessageDto msg : history) {
            if (msg == null) {
                throw new McpException(HttpStatus.BAD_REQUEST, "history contains a null message");
            }
            String role = msg.getRole() != null ? msg.getRole().trim().toLowerCase(Locale.ROOT) : "";
            if (!"user".equals(role) && !"assistant".equals(role)) {
                throw new McpException(
                        HttpStatus.BAD_REQUEST,
                        "history allows only user and assistant roles; rejected role='" + msg.getRole() + "'"
                );
            }
            String content = msg.getContent() != null ? msg.getContent() : "";
            if (content.length() > MAX_CONTENT_CHARS) {
                throw new McpException(
                        HttpStatus.BAD_REQUEST,
                        "history message exceeds max content length of " + MAX_CONTENT_CHARS
                );
            }
            total += content.length();
            if (total > MAX_TOTAL_CHARS) {
                throw new McpException(
                        HttpStatus.BAD_REQUEST,
                        "history exceeds max total content length of " + MAX_TOTAL_CHARS
                );
            }
            cleaned.add(new McpChatMessageDto(role, content));
        }
        return cleaned;
    }
}
