package com.ai.openai_api_service.mcp.smoke;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Builds and validates Bedrock/OpenAI Chat Completions function-calling smoke payloads.
 * Used by the opt-in live IT; does not alter Grounded prompt-cache paths.
 */
public final class BedrockToolsSmokeSupport {

    public static final String SMOKE_TOOL_NAME = "get_weather";
    public static final String DEFAULT_PROMPT =
            "Call get_weather for Paris. Do not answer without the tool.";

    private BedrockToolsSmokeSupport() {
    }

    public static Map<String, Object> buildRound1Body(String model) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("reasoning_effort", "none");
        body.put("max_completion_tokens", 256);
        body.put("tool_choice", "auto");
        body.put("tools", List.of(minimalWeatherTool()));
        body.put("messages", List.of(Map.of("role", "user", "content", DEFAULT_PROMPT)));
        return body;
    }

    public static Map<String, Object> buildRound2Body(
            String model,
            Map<String, Object> assistantMessageWithToolCalls,
            String toolCallId,
            String toolResultContent
    ) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "user", "content", DEFAULT_PROMPT));
        messages.add(assistantMessageWithToolCalls);
        Map<String, Object> toolMsg = new LinkedHashMap<>();
        toolMsg.put("role", "tool");
        toolMsg.put("tool_call_id", toolCallId);
        toolMsg.put("content", toolResultContent);
        messages.add(toolMsg);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("reasoning_effort", "none");
        body.put("max_completion_tokens", 256);
        body.put("messages", messages);
        return body;
    }

    public static Map<String, Object> minimalWeatherTool() {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", Map.of("city", Map.of("type", "string")));
        parameters.put("required", List.of("city"));

        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", SMOKE_TOOL_NAME);
        function.put("description", "Get weather for a city");
        function.put("parameters", parameters);

        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("type", "function");
        tool.put("function", function);
        return tool;
    }

    /**
     * Asserts round-1 function-calling shape: tools definition echo via tool_calls,
     * parseable arguments, finish_reason, and usage tokens.
     *
     * @return first tool call id for round 2
     */
    @SuppressWarnings("unchecked")
    public static String assertRound1SupportsTools(Map<String, Object> response) {
        if (response == null) {
            throw new IllegalStateException("Bedrock tools smoke: empty response");
        }
        Object usageObj = response.get("usage");
        if (!(usageObj instanceof Map<?, ?> usage)) {
            throw new IllegalStateException("Bedrock tools smoke: missing usage");
        }
        if (toInt(usage.get("prompt_tokens")) < 1) {
            throw new IllegalStateException("Bedrock tools smoke: prompt_tokens missing/zero");
        }
        if (!usage.containsKey("completion_tokens")) {
            throw new IllegalStateException("Bedrock tools smoke: missing completion_tokens");
        }

        Object choicesObj = response.get("choices");
        if (!(choicesObj instanceof List<?> choices) || choices.isEmpty()) {
            throw new IllegalStateException("Bedrock tools smoke: no choices");
        }
        Object first = choices.get(0);
        if (!(first instanceof Map<?, ?> choice)) {
            throw new IllegalStateException("Bedrock tools smoke: invalid choice");
        }
        Object finishReason = choice.get("finish_reason");
        if (finishReason == null || finishReason.toString().isBlank()) {
            throw new IllegalStateException("Bedrock tools smoke: missing finish_reason");
        }
        String finish = finishReason.toString().toLowerCase(Locale.ROOT);
        if (!"tool_calls".equals(finish) && !"stop".equals(finish)) {
            throw new IllegalStateException(
                    "Bedrock tools smoke: unexpected finish_reason=" + finishReason
            );
        }
        Object messageObj = choice.get("message");
        if (!(messageObj instanceof Map<?, ?> message)) {
            throw new IllegalStateException("Bedrock tools smoke: missing message");
        }
        Object toolCallsObj = message.get("tool_calls");
        if (!(toolCallsObj instanceof List<?> toolCalls) || toolCalls.isEmpty()) {
            throw new IllegalStateException(
                    "Bedrock tools smoke: no tool_calls (finish_reason=" + finishReason + ")"
            );
        }
        Object tc0 = toolCalls.get(0);
        if (!(tc0 instanceof Map<?, ?> toolCall)) {
            throw new IllegalStateException("Bedrock tools smoke: invalid tool_call");
        }
        Object id = toolCall.get("id");
        Object fnObj = toolCall.get("function");
        if (!(fnObj instanceof Map<?, ?> fn)) {
            throw new IllegalStateException("Bedrock tools smoke: missing function on tool_call");
        }
        Object name = fn.get("name");
        Object args = fn.get("arguments");
        if (name == null || !SMOKE_TOOL_NAME.equals(name.toString())) {
            throw new IllegalStateException("Bedrock tools smoke: unexpected tool name=" + name);
        }
        if (args == null || args.toString().isBlank()) {
            throw new IllegalStateException("Bedrock tools smoke: missing tool arguments");
        }
        assertArgumentsContainCity(args.toString());
        if (id == null || id.toString().isBlank()) {
            throw new IllegalStateException("Bedrock tools smoke: missing tool_call id");
        }
        return id.toString();
    }

    /**
     * Parses OpenAI/Bedrock tool {@code function.arguments} JSON and requires a city value.
     */
    public static Map<String, Object> assertArgumentsContainCity(String argumentsJson) {
        try {
            Map<String, Object> parsed = new ObjectMapper().readValue(
                    argumentsJson,
                    new TypeReference<Map<String, Object>>() {
                    }
            );
            if (parsed == null || parsed.isEmpty()) {
                throw new IllegalStateException("Bedrock tools smoke: empty parsed arguments");
            }
            Object city = parsed.get("city");
            if (city == null || city.toString().isBlank()) {
                throw new IllegalStateException("Bedrock tools smoke: arguments missing city");
            }
            if (!city.toString().toLowerCase(Locale.ROOT).contains("paris")) {
                throw new IllegalStateException(
                        "Bedrock tools smoke: expected city containing Paris, got=" + city
                );
            }
            return parsed;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Bedrock tools smoke: arguments are not valid JSON: " + e.getMessage(),
                    e
            );
        }
    }

    public static void assertRound2AssistantText(Map<String, Object> response) {
        if (response == null) {
            throw new IllegalStateException("Bedrock tools smoke round2: empty response");
        }
        Object choicesObj = response.get("choices");
        if (!(choicesObj instanceof List<?> choices) || choices.isEmpty()) {
            throw new IllegalStateException("Bedrock tools smoke round2: no choices");
        }
        Object first = choices.get(0);
        if (!(first instanceof Map<?, ?> choice)) {
            throw new IllegalStateException("Bedrock tools smoke round2: invalid choice");
        }
        Object messageObj = choice.get("message");
        if (!(messageObj instanceof Map<?, ?> message)) {
            throw new IllegalStateException("Bedrock tools smoke round2: missing message");
        }
        Object content = message.get("content");
        if (content == null || content.toString().isBlank()) {
            throw new IllegalStateException("Bedrock tools smoke round2: empty assistant content");
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> extractAssistantMessage(Map<String, Object> response) {
        List<?> choices = (List<?>) response.get("choices");
        Map<?, ?> choice = (Map<?, ?>) choices.get(0);
        return new LinkedHashMap<>((Map<String, Object>) choice.get("message"));
    }

    private static int toInt(Object value) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        return 0;
    }
}
