package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.dto.McpToolDefinitionDto;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpOpenAiToolMapperTest {

    private final McpOpenAiToolMapper mapper = new McpOpenAiToolMapper();

    @Test
    void mapsObjectSchemaAndSkipsMalformed() {
        List<Map<String, Object>> tools = mapper.toOpenAiTools(List.of(
                new McpToolDefinitionDto("createTask", "Create", Map.of(
                        "type", "object",
                        "properties", Map.of("title", Map.of("type", "string")),
                        "required", List.of("title")
                )),
                new McpToolDefinitionDto("", "bad", Map.of("type", "object")),
                new McpToolDefinitionDto("arrayTool", "bad root", Map.of("type", "array")),
                new McpToolDefinitionDto("okEmpty", "Empty", Map.of())
        ));

        assertEquals(2, tools.size());
        assertEquals("function", tools.get(0).get("type"));
        @SuppressWarnings("unchecked")
        Map<String, Object> fn = (Map<String, Object>) tools.get(0).get("function");
        assertEquals("createTask", fn.get("name"));
        assertEquals("okEmpty", ((Map<?, ?>) tools.get(1).get("function")).get("name"));
    }

    @Test
    void normalizeRejectsNonObjectRoot() {
        assertTrue(mapper.normalizeSchema("x", Map.of("type", "string")) == null);
    }
}
