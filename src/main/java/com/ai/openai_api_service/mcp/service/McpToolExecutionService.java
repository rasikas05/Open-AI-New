package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.client.ThreeFlowMcpClient;
import com.ai.openai_api_service.mcp.exception.McpException;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.ai.openai_api_service.mcp.security.McpIdentitySupport;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Internal MCP tool execution with identity meta and argument sanitization.
 */
@Service
public class McpToolExecutionService {

    private static final Logger log = LoggerFactory.getLogger(McpToolExecutionService.class);

    public static final int MAX_ARGUMENTS_JSON_CHARS = 8_000;
    public static final int MAX_RESULT_CHARS = 12_000;

    private final ObjectProvider<ThreeFlowMcpClient> mcpClientProvider;
    private final ObjectMapper objectMapper;

    public McpToolExecutionService(ObjectProvider<ThreeFlowMcpClient> mcpClientProvider, ObjectMapper objectMapper) {
        this.mcpClientProvider = mcpClientProvider;
        this.objectMapper = objectMapper;
    }

    public McpSchema.CallToolResult execute(String toolName, Map<String, Object> arguments) {
        return execute(toolName, arguments, null);
    }

    public McpSchema.CallToolResult execute(
            String toolName,
            Map<String, Object> arguments,
            McpCallerIdentity identity
    ) {
        if (toolName == null || toolName.isBlank()) {
            throw new McpException(HttpStatus.BAD_REQUEST, "toolName is required");
        }
        if (identity == null || !identity.hasToken()) {
            throw new McpException(
                    HttpStatus.UNAUTHORIZED,
                    "Authenticated Cognito ID token is required for MCP tool execution"
            );
        }

        Map<String, Object> sanitized = McpArgumentSanitizer.sanitize(arguments);
        validateArgumentSize(sanitized);

        ThreeFlowMcpClient client = mcpClientProvider.getIfAvailable();
        if (client == null) {
            throw new McpException(HttpStatus.SERVICE_UNAVAILABLE, "MCP client is not available");
        }
        if (!client.isReady()) {
            throw new McpException(HttpStatus.SERVICE_UNAVAILABLE, "MCP client is not ready");
        }

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put(McpIdentitySupport.META_COGNITO_ID_TOKEN, identity.cognitoIdToken());
        meta.put(McpIdentitySupport.META_AUTHORIZATION, "Bearer " + identity.cognitoIdToken());

        log.info("Invoking MCP tool name={} hasIdentityMeta=true", toolName);
        McpSchema.CallToolResult result = client.callTool(toolName, sanitized, meta);
        if (result == null) {
            throw new McpException(HttpStatus.BAD_GATEWAY, "MCP tool returned no result for '" + toolName + "'");
        }
        return result;
    }

    public String resultToText(McpSchema.CallToolResult result) {
        if (result == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        if (Boolean.TRUE.equals(result.isError())) {
            sb.append("ERROR: ");
        }
        if (result.content() != null) {
            for (McpSchema.Content content : result.content()) {
                if (content instanceof McpSchema.TextContent text) {
                    if (text.text() != null) {
                        if (sb.length() > 0 && !sb.toString().equals("ERROR: ")) {
                            sb.append('\n');
                        }
                        sb.append(text.text());
                    }
                } else if (content != null) {
                    sb.append(content);
                }
            }
        }
        if (result.structuredContent() != null) {
            try {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(objectMapper.writeValueAsString(result.structuredContent()));
            } catch (JsonProcessingException e) {
                sb.append(String.valueOf(result.structuredContent()));
            }
        }
        String text = sb.toString();
        if (text.length() > MAX_RESULT_CHARS) {
            return text.substring(0, MAX_RESULT_CHARS) + "\n...[truncated]";
        }
        return text;
    }

    private void validateArgumentSize(Map<String, Object> arguments) {
        try {
            String json = objectMapper.writeValueAsString(arguments != null ? arguments : Map.of());
            if (json.length() > MAX_ARGUMENTS_JSON_CHARS) {
                throw new McpException(
                        HttpStatus.BAD_REQUEST,
                        "tool arguments exceed max size of " + MAX_ARGUMENTS_JSON_CHARS + " characters"
                );
            }
        } catch (JsonProcessingException e) {
            throw new McpException(HttpStatus.BAD_REQUEST, "tool arguments are not valid JSON", e);
        }
    }
}
