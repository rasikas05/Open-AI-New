package com.ai.openai_api_service.workmate.service;

import com.ai.openai_api_service.mcp.dto.McpChatRequest;
import com.ai.openai_api_service.mcp.dto.McpChatResponse;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.ai.openai_api_service.mcp.service.McpOrchestratorService;
import com.ai.openai_api_service.workmate.config.WorkMateProperties;
import com.ai.openai_api_service.workmate.dto.WorkMateChatRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkMateChatServiceTest {

    private static final String DEM = "EM47JBNURMACJZ8F_DEM";

    @Mock
    private WorkMateIdTokenProvider idTokenProvider;

    @Mock
    private McpOrchestratorService mcpOrchestratorService;

    private WorkMateProperties properties;
    private WorkMateChatService service;

    @BeforeEach
    void setUp() {
        properties = new WorkMateProperties();
        properties.setEnabled(true);
        properties.setAllowedTenantCodes(List.of(DEM));
        service = new WorkMateChatService(properties, idTokenProvider, mcpOrchestratorService);
    }

    @Test
    void chat_buildsEmployeeSubjectAndTechnicalToken() {
        when(idTokenProvider.requireIdToken()).thenReturn("service-id-token");
        when(mcpOrchestratorService.handleChat(any(McpChatRequest.class), any(McpCallerIdentity.class)))
                .thenReturn(new McpChatResponse(true, "ok", "c1", List.of()));

        WorkMateChatRequest request = baseRequest(DEM, "USER01", "Create a task");
        Jwt jwt = jwtWithClient("client-xyz");

        service.chat(jwt, request);

        ArgumentCaptor<McpCallerIdentity> identityCaptor = ArgumentCaptor.forClass(McpCallerIdentity.class);
        verify(mcpOrchestratorService).handleChat(any(McpChatRequest.class), identityCaptor.capture());
        McpCallerIdentity identity = identityCaptor.getValue();
        assertEquals(DEM + "|USER01", identity.subject());
        assertEquals("service-id-token", identity.cognitoIdToken());
    }

    @Test
    void chat_rejectsNonAllowlistedTenant() {
        WorkMateChatRequest request = baseRequest("OTHER_TENANT", "USER01", "hi");
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.chat(jwtWithClient("client-xyz"), request)
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    void chat_rejectsMissingUserId() {
        WorkMateChatRequest request = baseRequest(DEM, "  ", "hi");
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.chat(jwtWithClient("client-xyz"), request)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void chat_rejectsUserIdWithPipe() {
        WorkMateChatRequest request = baseRequest(DEM, "bad|user", "hi");
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.chat(jwtWithClient("client-xyz"), request)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason() != null && ex.getReason().contains("userId"));
    }

    private static WorkMateChatRequest baseRequest(String tenant, String userId, String message) {
        WorkMateChatRequest request = new WorkMateChatRequest();
        request.setTenantCode(tenant);
        request.setUserId(userId);
        request.setMessage(message);
        return request;
    }

    private static Jwt jwtWithClient(String clientId) {
        return new Jwt(
                "token",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of("alg", "none"),
                Map.of("client_id", clientId, "sub", clientId)
        );
    }
}
