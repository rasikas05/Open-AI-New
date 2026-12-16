package com.ai.openai_api_service.mcp.smoke;

import com.ai.openai_api_service.config.RestTemplateFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.io.InputStream;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Opt-in live Bedrock Chat Completions function-calling smoke against this project's
 * configured endpoint ({@code bedrock.runtime.url} /
 * {@code global.openai.gpt-5.6-terra} in {@code application.properties}).
 *
 * <p>Run (PowerShell):
 * <pre>
 *   $env:BEDROCK_API_KEY="..."
 *   .\mvnw.cmd -Dtest=BedrockToolsSmokeIT test
 * </pre>
 * Optional overrides: {@code BEDROCK_RUNTIME_URL}, {@code BEDROCK_RUNTIME_MODEL}.
 * Skips when {@code BEDROCK_API_KEY} is unset. Never logs the API key.
 */
@EnabledIfEnvironmentVariable(named = "BEDROCK_API_KEY", matches = ".+")
class BedrockToolsSmokeIT {

    private static final Logger log = LoggerFactory.getLogger(BedrockToolsSmokeIT.class);

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void liveBedrock_supportsToolsToolCallsFinishReasonAndUsage() {
        String apiKey = System.getenv("BEDROCK_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            fail("BEDROCK_API_KEY required for live IT");
        }

        Properties props = loadApplicationProperties();
        String model = firstNonBlank(
                System.getenv("BEDROCK_RUNTIME_MODEL"),
                props.getProperty("bedrock.runtime.model"),
                "global.openai.gpt-5.6-terra"
        );
        String url = firstNonBlank(
                System.getenv("BEDROCK_RUNTIME_URL"),
                props.getProperty("bedrock.runtime.url"),
                "https://bedrock-runtime.eu-west-1.amazonaws.com/openai/v1/chat/completions"
        );
        int timeoutMs = parseTimeout(props.getProperty("bedrock.runtime.timeout-ms"), 120_000);

        RestTemplate restTemplate = RestTemplateFactory.create(timeoutMs);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(apiKey);

        Map<String, Object> round1Body = BedrockToolsSmokeSupport.buildRound1Body(model);
        long start = System.currentTimeMillis();
        try {
            ResponseEntity<Map> round1Entity = restTemplate.exchange(
                    url,
                    HttpMethod.POST,
                    new HttpEntity<>(round1Body, headers),
                    Map.class
            );
            Map<String, Object> round1 = round1Entity.getBody();
            String toolCallId = BedrockToolsSmokeSupport.assertRound1SupportsTools(round1);
            Map<String, Object> assistantMsg = BedrockToolsSmokeSupport.extractAssistantMessage(round1);

            Map<String, Object> round2Body = BedrockToolsSmokeSupport.buildRound2Body(
                    model,
                    assistantMsg,
                    toolCallId,
                    "{\"city\":\"Paris\",\"tempC\":18,\"conditions\":\"clear\"}"
            );
            ResponseEntity<Map> round2Entity = restTemplate.exchange(
                    url,
                    HttpMethod.POST,
                    new HttpEntity<>(round2Body, headers),
                    Map.class
            );
            BedrockToolsSmokeSupport.assertRound2AssistantText(round2Entity.getBody());

            log.info(
                    "Bedrock tools smoke OK | model={} elapsedMs={} finish_reason present, tool_calls+usage+round2 text verified",
                    model,
                    System.currentTimeMillis() - start
            );
        } catch (HttpClientErrorException e) {
            fail("Bedrock tools smoke HTTP " + e.getStatusCode().value() + ": " + e.getStatusText()
                    + " — stop Phase 2 if tools unsupported. bodyChars="
                    + (e.getResponseBodyAsString() != null ? e.getResponseBodyAsString().length() : 0));
        } catch (IllegalStateException e) {
            fail("Bedrock tools smoke assertion failed (stop Phase 2): " + e.getMessage());
        }
    }

    private static Properties loadApplicationProperties() {
        Properties props = new Properties();
        try (InputStream in = BedrockToolsSmokeIT.class.getResourceAsStream("/application.properties")) {
            if (in != null) {
                props.load(in);
            }
        } catch (Exception ignored) {
            // defaults used
        }
        return props;
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static int parseTimeout(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
