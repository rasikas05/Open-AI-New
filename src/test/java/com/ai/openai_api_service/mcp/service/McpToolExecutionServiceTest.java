package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.client.ThreeFlowMcpClient;
import com.ai.openai_api_service.mcp.exception.McpException;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class McpToolExecutionServiceTest {

    @Mock
    private ObjectProvider<ThreeFlowMcpClient> clientProvider;

    @Mock
    private ThreeFlowMcpClient client;

    private McpToolExecutionService service;

    @BeforeEach
    void setUp() {
        service = new McpToolExecutionService(clientProvider, new ObjectMapper());
    }

    @Test
    void execute_requiresAuthenticatedSubject() {
        McpException ex = assertThrows(
                McpException.class,
                () -> service.execute("listTenantProjects", Map.of(), new McpCallerIdentity(null, null))
        );
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
    }

    @Test
    void execute_stripsIdentityArgsAndDoesNotForwardIdToken() {
        when(clientProvider.getIfAvailable()).thenReturn(client);
        when(client.isReady()).thenReturn(true);
        when(client.callTool(eq("listTenantProjects"), any(), any()))
                .thenReturn(McpSchema.CallToolResult.builder().addTextContent("ok").isError(false).build());

        McpCallerIdentity identity = new McpCallerIdentity("sub-1", null);
        service.execute("listTenantProjects", Map.of("x", 1, "createdBy", "evil"), identity);

        ArgumentCaptor<Map<String, Object>> argsCaptor = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, Object>> metaCaptor = ArgumentCaptor.forClass(Map.class);
        verify(client).callTool(eq("listTenantProjects"), argsCaptor.capture(), metaCaptor.capture());
        assertEquals(1, argsCaptor.getValue().get("x"));
        assertTrue(!argsCaptor.getValue().containsKey("createdBy"));
        assertTrue(metaCaptor.getValue() == null || metaCaptor.getValue().isEmpty());
    }
}
