package com.ai.openai_api_service.workmate.controller;

import com.ai.openai_api_service.mcp.dto.McpChatResponse;
import com.ai.openai_api_service.service.TenantClientBindingService;
import com.ai.openai_api_service.workmate.dto.WorkMateChatRequest;
import com.ai.openai_api_service.workmate.service.WorkMateChatService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkMateControllerTest {

    @Mock
    private WorkMateChatService workMateChatService;

    @Mock
    private TenantClientBindingService tenantClientBindingService;

    private WorkMateController controller;

    @BeforeEach
    void setUp() {
        controller = new WorkMateController(workMateChatService, tenantClientBindingService);
    }

    @Test
    void chat_ok_delegatesAfterBinding() {
        Jwt jwt = jwtWithClient("client-xyz");
        WorkMateChatRequest request = request("EM47JBNURMACJZ8F_DEM", "USER01", "List projects");
        when(workMateChatService.chat(eq(jwt), any(WorkMateChatRequest.class)))
                .thenReturn(new McpChatResponse(true, "ok", "c1", List.of()));

        ResponseEntity<McpChatResponse> response = controller.chat(jwt, request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(true, response.getBody().isSuccess());
        verify(tenantClientBindingService).assertAuthorizedForTenant(jwt, "EM47JBNURMACJZ8F_DEM");
        verify(workMateChatService).chat(eq(jwt), any(WorkMateChatRequest.class));
    }

    @Test
    void chat_bindingForbidden_propagates() {
        Jwt jwt = jwtWithClient("client-xyz");
        WorkMateChatRequest request = request("EM47JBNURMACJZ8F_DEM", "USER01", "List projects");
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Client is not authorized for this tenant"))
                .when(tenantClientBindingService)
                .assertAuthorizedForTenant(jwt, "EM47JBNURMACJZ8F_DEM");

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> controller.chat(jwt, request)
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    private static WorkMateChatRequest request(String tenant, String userId, String message) {
        WorkMateChatRequest body = new WorkMateChatRequest();
        body.setTenantCode(tenant);
        body.setUserId(userId);
        body.setMessage(message);
        return body;
    }

    private static Jwt jwtWithClient(String clientId) {
        return new Jwt(
                "token-value",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of("alg", "none"),
                Map.of("client_id", clientId, "sub", clientId)
        );
    }
}
