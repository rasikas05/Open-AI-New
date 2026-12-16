package com.ai.openai_api_service.mcp.smoke;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BedrockToolsSmokeSupportTest {

    @Test
    void assertRound1_acceptsValidToolCallsResponse() {
        Map<String, Object> response = Map.of(
                "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20),
                "choices", List.of(Map.of(
                        "finish_reason", "tool_calls",
                        "message", Map.of(
                                "role", "assistant",
                                "content", "",
                                "tool_calls", List.of(Map.of(
                                        "id", "call_1",
                                        "type", "function",
                                        "function", Map.of(
                                                "name", "get_weather",
                                                "arguments", "{\"city\":\"Paris\"}"
                                        )
                                ))
                        )
                ))
        );

        String id = BedrockToolsSmokeSupport.assertRound1SupportsTools(response);
        assertEquals("call_1", id);
        assertEquals(
                "Paris",
                BedrockToolsSmokeSupport.assertArgumentsContainCity("{\"city\":\"Paris\"}").get("city")
        );
    }

    @Test
    void assertArgumentsContainCity_rejectsInvalidJson() {
        assertThrows(
                IllegalStateException.class,
                () -> BedrockToolsSmokeSupport.assertArgumentsContainCity("not-json")
        );
    }

    @Test
    void assertRound1_rejectsMissingToolCalls() {
        Map<String, Object> response = Map.of(
                "usage", Map.of("prompt_tokens", 10, "completion_tokens", 5),
                "choices", List.of(Map.of(
                        "finish_reason", "stop",
                        "message", Map.of("role", "assistant", "content", "hello")
                ))
        );
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> BedrockToolsSmokeSupport.assertRound1SupportsTools(response)
        );
        assertTrue(ex.getMessage().contains("no tool_calls"));
    }

    @Test
    void buildRound1Body_includesToolsAndReasoningNone() {
        Map<String, Object> body = BedrockToolsSmokeSupport.buildRound1Body("global.openai.gpt-5.6-terra");
        assertEquals("none", body.get("reasoning_effort"));
        assertTrue(body.containsKey("tools"));
        assertEquals("auto", body.get("tool_choice"));
    }
}
