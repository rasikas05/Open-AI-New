package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.dto.McpToolDefinitionDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Validates/normalizes MCP JSON schemas and maps them to OpenAI function tools.
 */
@Component
public class McpOpenAiToolMapper {

    private static final Logger log = LoggerFactory.getLogger(McpOpenAiToolMapper.class);

    public List<Map<String, Object>> toOpenAiTools(List<McpToolDefinitionDto> discovered) {
        List<Map<String, Object>> tools = new ArrayList<>();
        if (discovered == null) {
            return tools;
        }
        for (McpToolDefinitionDto dto : discovered) {
            Map<String, Object> mapped = mapOne(dto);
            if (mapped != null) {
                tools.add(mapped);
            }
        }
        return tools;
    }

    Map<String, Object> mapOne(McpToolDefinitionDto dto) {
        if (dto == null || dto.getName() == null || dto.getName().isBlank()) {
            log.warn("Skipping MCP tool with blank name");
            return null;
        }
        Map<String, Object> normalized = normalizeSchema(dto.getName(), dto.getInputSchema());
        if (normalized == null) {
            log.warn("Skipping MCP tool with unsupported schema name={}", dto.getName());
            return null;
        }

        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", dto.getName().trim());
        function.put("description", dto.getDescription() != null ? dto.getDescription() : "");
        function.put("parameters", normalized);

        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("type", "function");
        tool.put("function", function);
        return tool;
    }

    /**
     * Returns normalized object schema, or null if malformed/unsupported.
     */
    @SuppressWarnings("unchecked")
    Map<String, Object> normalizeSchema(String toolName, Map<String, Object> inputSchema) {
        Map<String, Object> source = inputSchema != null ? inputSchema : Map.of();
        Object typeObj = source.get("type");
        boolean hasProperties = source.get("properties") instanceof Map<?, ?>;

        if (typeObj != null) {
            String type = typeObj.toString().trim().toLowerCase(Locale.ROOT);
            if (!"object".equals(type)) {
                return null;
            }
        } else if (!hasProperties && !source.isEmpty()) {
            // Non-empty schema without object type or properties — reject.
            if (!source.containsKey("properties") && source.containsKey("items")) {
                return null;
            }
        }

        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("type", "object");

        if (hasProperties) {
            Map<String, Object> props = new LinkedHashMap<>();
            Map<?, ?> rawProps = (Map<?, ?>) source.get("properties");
            for (Map.Entry<?, ?> e : rawProps.entrySet()) {
                if (e.getKey() == null) {
                    continue;
                }
                String propName = e.getKey().toString();
                if (propName.isBlank()) {
                    continue;
                }
                if (e.getValue() instanceof Map<?, ?> propSchema) {
                    props.put(propName, shallowCopySupported(propSchema));
                } else {
                    props.put(propName, Map.of("type", "string"));
                }
            }
            normalized.put("properties", props);
        } else {
            normalized.put("properties", Map.of());
        }

        Object required = source.get("required");
        if (required instanceof List<?> reqList) {
            List<String> req = new ArrayList<>();
            for (Object r : reqList) {
                if (r != null && !r.toString().isBlank()) {
                    req.add(r.toString());
                }
            }
            if (!req.isEmpty()) {
                normalized.put("required", req);
            }
        }

        Object additional = source.get("additionalProperties");
        if (additional instanceof Boolean) {
            normalized.put("additionalProperties", additional);
        }

        return normalized;
    }

    private Map<String, Object> shallowCopySupported(Map<?, ?> propSchema) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : propSchema.entrySet()) {
            if (e.getKey() == null) {
                continue;
            }
            String key = e.getKey().toString();
            // Drop rarely supported / noisy keywords that can break some gateways.
            if ("$id".equals(key) || "$schema".equals(key) || "examples".equals(key)) {
                continue;
            }
            copy.put(key, e.getValue());
        }
        if (!copy.containsKey("type") && !copy.containsKey("properties") && !copy.containsKey("anyOf")
                && !copy.containsKey("oneOf") && !copy.containsKey("enum")) {
            copy.put("type", "string");
        }
        return copy;
    }
}
