package com.ai.openai_api_service.workmate.service;

import com.ai.openai_api_service.workmate.config.WorkMateProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkMateIdTokenProviderTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void requireIdToken_acceptsValidIdToken() {
        String jwt = fakeJwt("id", Instant.now().plusSeconds(3600).getEpochSecond());
        WorkMateProperties properties = new WorkMateProperties();
        properties.getMcp().setCognitoIdToken(jwt);
        WorkMateIdTokenProvider provider = new WorkMateIdTokenProvider(properties, objectMapper);

        assertEquals(jwt, provider.requireIdToken());
    }

    @Test
    void requireIdToken_rejectsAccessToken() {
        String jwt = fakeJwt("access", Instant.now().plusSeconds(3600).getEpochSecond());
        WorkMateProperties properties = new WorkMateProperties();
        properties.getMcp().setCognitoIdToken(jwt);
        WorkMateIdTokenProvider provider = new WorkMateIdTokenProvider(properties, objectMapper);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, provider::requireIdToken);
        assertTrue(ex.getReason() != null && ex.getReason().contains("token_use=id"));
    }

    @Test
    void requireIdToken_failsWhenMissing() {
        WorkMateProperties properties = new WorkMateProperties();
        WorkMateIdTokenProvider provider = new WorkMateIdTokenProvider(properties, objectMapper);
        assertThrows(ResponseStatusException.class, provider::requireIdToken);
    }

    private static String fakeJwt(String tokenUse, long exp) {
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(
                        ("{\"token_use\":\"" + tokenUse + "\",\"exp\":" + exp + ",\"sub\":\"svc\"}")
                                .getBytes(StandardCharsets.UTF_8)
                );
        return header + "." + payload + ".sig";
    }
}
