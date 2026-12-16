package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.dto.McpChatMessageDto;
import com.ai.openai_api_service.mcp.exception.McpException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class McpHistoryValidatorTest {

    private final McpHistoryValidator validator = new McpHistoryValidator();

    @Test
    void acceptsUserAndAssistant() {
        List<McpChatMessageDto> cleaned = validator.validate(List.of(
                new McpChatMessageDto("user", "hi"),
                new McpChatMessageDto("assistant", "hello")
        ));
        assertEquals(2, cleaned.size());
        assertEquals("user", cleaned.get(0).getRole());
    }

    @Test
    void rejectsToolRole() {
        McpException ex = assertThrows(
                McpException.class,
                () -> validator.validate(List.of(new McpChatMessageDto("tool", "secret")))
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    @Test
    void rejectsTooManyMessages() {
        List<McpChatMessageDto> many = java.util.stream.IntStream.range(0, 13)
                .mapToObj(i -> new McpChatMessageDto("user", "m" + i))
                .toList();
        McpException ex = assertThrows(McpException.class, () -> validator.validate(many));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }
}
