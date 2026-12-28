package com.ai.openai_api_service.mcp.controller;

import com.ai.openai_api_service.mcp.dto.McpChatRequest;
import com.ai.openai_api_service.mcp.dto.McpChatResponse;
import com.ai.openai_api_service.mcp.exception.McpException;
import com.ai.openai_api_service.mcp.exception.McpExceptionHandler;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.ai.openai_api_service.mcp.service.McpOrchestratorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class McpChatControllerTest {

    @Mock
    private McpOrchestratorService mcpOrchestratorService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders
                .standaloneSetup(new McpChatController(mcpOrchestratorService))
                .setControllerAdvice(new McpExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void chat_whenDisabled_returns503() throws Exception {
        when(mcpOrchestratorService.handleChat(any(McpChatRequest.class), any(McpCallerIdentity.class)))
                .thenThrow(new McpException(HttpStatus.SERVICE_UNAVAILABLE, McpOrchestratorService.DISABLED_MESSAGE));

        mockMvc.perform(post("/mcp/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer test-token")
                        .content("{\"message\":\"Show me the status of my ticket TKT1234\",\"conversationId\":null}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value(McpOrchestratorService.DISABLED_MESSAGE))
                .andExpect(jsonPath("$.status").value(503));
    }

    @Test
    void chat_propagatesBearerTokenToOrchestrator() throws Exception {
        McpChatResponse response = new McpChatResponse(true, "ok", "c1", List.of());
        when(mcpOrchestratorService.handleChat(any(McpChatRequest.class), any(McpCallerIdentity.class)))
                .thenReturn(response);

        mockMvc.perform(post("/mcp/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer cognito-id-token-xyz")
                        .content("{\"message\":\"ping\",\"conversationId\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("ok"));

        ArgumentCaptor<McpCallerIdentity> identityCaptor = ArgumentCaptor.forClass(McpCallerIdentity.class);
        verify(mcpOrchestratorService).handleChat(any(McpChatRequest.class), identityCaptor.capture());
        assertEquals("cognito-id-token-xyz", identityCaptor.getValue().cognitoIdToken());
        assertTrue(identityCaptor.getValue().hasToken());
        // Node M2M MCP does not consume this token; Spring still authenticates the caller.
    }

    @Test
    void chat_whenMessageMissing_returns400() throws Exception {
        mockMvc.perform(post("/mcp/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conversationId\":null}"))
                .andExpect(status().isBadRequest());
    }
}
