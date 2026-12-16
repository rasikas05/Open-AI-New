package com.ai.openai_api_service.mcp.dto;

import java.util.Map;

/**
 * Discovered MCP tool definition preserving the original input schema shape.
 */
public class McpToolDefinitionDto {

    private String name;
    private String description;
    private Map<String, Object> inputSchema;

    public McpToolDefinitionDto() {
    }

    public McpToolDefinitionDto(String name, String description, Map<String, Object> inputSchema) {
        this.name = name;
        this.description = description;
        this.inputSchema = inputSchema;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Map<String, Object> getInputSchema() {
        return inputSchema;
    }

    public void setInputSchema(Map<String, Object> inputSchema) {
        this.inputSchema = inputSchema;
    }
}
