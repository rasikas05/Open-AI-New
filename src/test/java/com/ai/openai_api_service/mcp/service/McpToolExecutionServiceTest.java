package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.client.ThreeFlowMcpClient;
import com.ai.openai_api_service.mcp.exception.McpException;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.ai.openai_api_service.mcp.security.McpIdentitySupport;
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
    void execute_requiresCognitoToken() {
        McpException ex = assertThrows(
                McpException.class,
                () -> service.execute("whoAmI", Map.of(), new McpCallerIdentity("sub", null))
        );
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
    }

    @Test
    void execute_stripsIdentityArgsAndPassesMeta() {
        when(clientProvider.getIfAvailable()).thenReturn(client);
        when(client.isReady()).thenReturn(true);
        when(client.callTool(eq("whoAmI"), any(), any()))
                .thenReturn(McpSchema.CallToolResult.builder().addTextContent("ok").isError(false).build());

        McpCallerIdentity identity = new McpCallerIdentity("sub-1", "id-token");
        service.execute("whoAmI", Map.of("x", 1, "createdBy", "evil"), identity);

        ArgumentCaptor<Map<String, Object>> argsCaptor = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, Object>> metaCaptor = ArgumentCaptor.forClass(Map.class);
        verify(client).callTool(eq("whoAmI"), argsCaptor.capture(), metaCaptor.capture());
        assertEquals(1, argsCaptor.getValue().get("x"));
        assertTrue(!argsCaptor.getValue().containsKey("createdBy"));
        assertEquals("id-token", metaCaptor.getValue().get(McpIdentitySupport.META_COGNITO_ID_TOKEN));
        assertEquals("Bearer id-token", metaCaptor.getValue().get(McpIdentitySupport.META_AUTHORIZATION));
    }
}
