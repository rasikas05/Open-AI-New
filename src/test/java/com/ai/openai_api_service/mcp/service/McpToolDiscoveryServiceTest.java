package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.client.ThreeFlowMcpClient;
import com.ai.openai_api_service.mcp.dto.McpToolDefinitionDto;
import com.ai.openai_api_service.mcp.exception.McpException;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class McpToolDiscoveryServiceTest {

    @Mock
    private ObjectProvider<ThreeFlowMcpClient> mcpClientProvider;

    @Mock
    private ThreeFlowMcpClient mcpClient;

    @Test
    void discoverTools_mapsRealToolNamesAndSchemas() {
        when(mcpClientProvider.getIfAvailable()).thenReturn(mcpClient);
        when(mcpClient.isReady()).thenReturn(true);

        McpSchema.Tool tool = McpSchema.Tool.builder("createTask")
                .description("Creates a task")
                .inputSchema(Map.of("type", "object", "properties", Map.of("title", Map.of("type", "string"))))
                .build();
        when(mcpClient.listTools()).thenReturn(new McpSchema.ListToolsResult(List.of(tool), null));

        McpToolDiscoveryService service = new McpToolDiscoveryService(mcpClientProvider);
        List<McpToolDefinitionDto> tools = service.discoverTools();

        assertEquals(1, tools.size());
        assertEquals("createTask", tools.get(0).getName());
        assertEquals("Creates a task", tools.get(0).getDescription());
        assertEquals("object", tools.get(0).getInputSchema().get("type"));
    }

    @Test
    void discoverTools_emptyList_returnsEmptySuccess() {
        when(mcpClientProvider.getIfAvailable()).thenReturn(mcpClient);
        when(mcpClient.isReady()).thenReturn(true);
        when(mcpClient.listTools()).thenReturn(new McpSchema.ListToolsResult(List.of(), null));

        McpToolDiscoveryService service = new McpToolDiscoveryService(mcpClientProvider);
        List<McpToolDefinitionDto> tools = service.discoverTools();

        assertTrue(tools.isEmpty());
    }

    @Test
    void discoverTools_whenClientMissing_throws503() {
        when(mcpClientProvider.getIfAvailable()).thenReturn(null);

        McpToolDiscoveryService service = new McpToolDiscoveryService(mcpClientProvider);
        McpException ex = assertThrows(McpException.class, service::discoverTools);

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
    }
}
