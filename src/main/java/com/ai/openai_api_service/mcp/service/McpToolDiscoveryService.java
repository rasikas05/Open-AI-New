package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.client.ThreeFlowMcpClient;
import com.ai.openai_api_service.mcp.dto.McpToolDefinitionDto;
import com.ai.openai_api_service.mcp.exception.McpException;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Discovers tools from the connected Node.js MCP server. Does not hardcode tool definitions.
 */
@Service
public class McpToolDiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(McpToolDiscoveryService.class);

    private final ObjectProvider<ThreeFlowMcpClient> mcpClientProvider;

    public McpToolDiscoveryService(ObjectProvider<ThreeFlowMcpClient> mcpClientProvider) {
        this.mcpClientProvider = mcpClientProvider;
    }

    /**
     * Performs actual {@code listTools()} against the MCP server.
     * Caller must ensure MCP is enabled before invoking.
     */
    public List<McpToolDefinitionDto> discoverTools() {
        ThreeFlowMcpClient client = mcpClientProvider.getIfAvailable();
        if (client == null) {
            throw new McpException(HttpStatus.SERVICE_UNAVAILABLE, "MCP client is not available");
        }
        if (!client.isReady()) {
            throw new McpException(HttpStatus.SERVICE_UNAVAILABLE, "MCP client is not ready");
        }

        McpSchema.ListToolsResult result = client.listTools();
        List<McpSchema.Tool> tools = result != null && result.tools() != null
                ? result.tools()
                : Collections.emptyList();

        List<McpToolDefinitionDto> mapped = new ArrayList<>(tools.size());
        for (McpSchema.Tool tool : tools) {
            if (tool == null) {
                continue;
            }
            Map<String, Object> inputSchema = tool.inputSchema();
            mapped.add(new McpToolDefinitionDto(
                    tool.name(),
                    tool.description(),
                    inputSchema != null ? inputSchema : Map.of()
            ));
        }

        log.info("MCP tool discovery completed: toolCount={}", mapped.size());
        return mapped;
    }
}
