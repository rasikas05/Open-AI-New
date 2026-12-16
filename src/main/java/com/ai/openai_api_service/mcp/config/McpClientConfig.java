package com.ai.openai_api_service.mcp.config;

import com.ai.openai_api_service.mcp.client.ThreeFlowMcpClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers MCP properties always; creates the STDIO client bean only when enabled.
 */
@Configuration
@EnableConfigurationProperties(McpClientProperties.class)
public class McpClientConfig {

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "mcp.client.enabled", havingValue = "true")
    public ThreeFlowMcpClient threeFlowMcpClient(McpClientProperties properties, ObjectMapper objectMapper) {
        return new ThreeFlowMcpClient(properties, objectMapper);
    }
}
