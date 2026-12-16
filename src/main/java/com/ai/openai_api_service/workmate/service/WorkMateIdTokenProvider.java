package com.ai.openai_api_service.workmate.service;

import com.ai.openai_api_service.workmate.config.WorkMateProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Resolves the TechnicalMcpPrincipal Cognito ID token (server-held).
 * Never treats this token as the Homepages employee.
 */
@Service
public class WorkMateIdTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(WorkMateIdTokenProvider.class);

    private final WorkMateProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final AtomicReference<CachedToken> cache = new AtomicReference<>();

    @Autowired
    public WorkMateIdTokenProvider(WorkMateProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, HttpClient.newHttpClient());
    }

    /** Test-visible constructor with injectable HttpClient. */
    WorkMateIdTokenProvider(WorkMateProperties properties, ObjectMapper objectMapper, HttpClient httpClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    /**
     * Returns a Cognito ID token with {@code token_use=id}. Fail closed if unavailable.
     */
    public String requireIdToken() {
        CachedToken cached = cache.get();
        if (cached != null && cached.isUsable(properties.getMcp().getRefreshSkewSeconds())) {
            return cached.token();
        }
        synchronized (this) {
            cached = cache.get();
            if (cached != null && cached.isUsable(properties.getMcp().getRefreshSkewSeconds())) {
                return cached.token();
            }
            String configured = trim(properties.getMcp().getCognitoIdToken());
            if (!configured.isEmpty()) {
                CachedToken fromConfig = parseAndValidate(configured);
                if (fromConfig.isUsable(properties.getMcp().getRefreshSkewSeconds())) {
                    cache.set(fromConfig);
                    return fromConfig.token();
                }
                log.info("WorkMate configured Cognito ID token near expiry or expired; attempting refresh");
            }
            if (canRefresh()) {
                CachedToken refreshed = refreshIdToken();
                cache.set(refreshed);
                return refreshed.token();
            }
            if (!configured.isEmpty()) {
                // Last resort: still valid until hard exp (skew already failed)
                CachedToken hard = parseAndValidate(configured);
                if (hard.expiresAt().isAfter(Instant.now())) {
                    cache.set(hard);
                    return hard.token();
                }
            }
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "WorkMate technical Cognito ID token is not configured or expired"
            );
        }
    }

    /** Force drop cache (e.g. after downstream 401). */
    public void invalidate() {
        cache.set(null);
    }

    private boolean canRefresh() {
        WorkMateProperties.Mcp mcp = properties.getMcp();
        return !trim(mcp.getRefreshToken()).isEmpty()
                && !trim(mcp.getTokenEndpoint()).isEmpty()
                && !trim(mcp.getClientId()).isEmpty();
    }

    private CachedToken refreshIdToken() {
        WorkMateProperties.Mcp mcp = properties.getMcp();
        try {
            String body = "grant_type=refresh_token"
                    + "&refresh_token=" + URLEncoder.encode(trim(mcp.getRefreshToken()), StandardCharsets.UTF_8)
                    + "&client_id=" + URLEncoder.encode(trim(mcp.getClientId()), StandardCharsets.UTF_8);
            if (!trim(mcp.getClientSecret()).isEmpty()) {
                body += "&client_secret=" + URLEncoder.encode(trim(mcp.getClientSecret()), StandardCharsets.UTF_8);
            }
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(trim(mcp.getTokenEndpoint())))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "WorkMate Cognito ID token refresh failed"
                );
            }
            JsonNode json = objectMapper.readTree(response.body());
            String idToken = json.path("id_token").asText(null);
            if (idToken == null || idToken.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "WorkMate Cognito refresh did not return id_token"
                );
            }
            return parseAndValidate(idToken.trim());
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("WorkMate Cognito ID token refresh error: {}", ex.toString());
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "WorkMate Cognito ID token refresh failed"
            );
        }
    }

    private CachedToken parseAndValidate(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) {
                throw new IllegalArgumentException("not a JWT");
            }
            byte[] payloadBytes = Base64.getUrlDecoder().decode(padBase64(parts[1]));
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = objectMapper.readValue(payloadBytes, Map.class);
            Object tokenUse = payload.get("token_use");
            if (tokenUse == null || !"id".equalsIgnoreCase(String.valueOf(tokenUse))) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "WorkMate technical token must be a Cognito ID token (token_use=id)"
                );
            }
            long exp = payload.get("exp") instanceof Number n ? n.longValue() : 0L;
            if (exp <= 0) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "WorkMate technical Cognito ID token missing exp"
                );
            }
            return new CachedToken(jwt, Instant.ofEpochSecond(exp));
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "WorkMate technical Cognito ID token is invalid"
            );
        }
    }

    private static String padBase64(String value) {
        int mod = value.length() % 4;
        if (mod == 0) {
            return value;
        }
        return value + "====".substring(mod);
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    record CachedToken(String token, Instant expiresAt) {
        boolean isUsable(long skewSeconds) {
            return expiresAt.isAfter(Instant.now().plusSeconds(Math.max(0, skewSeconds)));
        }
    }
}
