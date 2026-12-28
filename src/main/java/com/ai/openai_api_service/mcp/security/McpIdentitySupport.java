package com.ai.openai_api_service.mcp.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Extracts the Spring-authenticated caller subject for MCP.
 * Bearer token extraction is retained for diagnostics only; Node M2M MCP does not use it.
 */
public final class McpIdentitySupport {

    public static final String META_COGNITO_ID_TOKEN = "cognito_id_token";
    public static final String META_AUTHORIZATION = "authorization";

    private McpIdentitySupport() {
    }

    public static McpCallerIdentity fromRequest(HttpServletRequest request) {
        String token = extractBearerToken(request);
        String subject = extractSubject();
        return new McpCallerIdentity(subject, token);
    }

    public static String extractBearerToken(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String authorization = request.getHeader("Authorization");
        if (authorization == null || authorization.isBlank()) {
            return null;
        }
        if (authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = authorization.substring(7).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }

    public static String extractSubject() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            if (jwt != null && jwt.getSubject() != null && !jwt.getSubject().isBlank()) {
                return jwt.getSubject();
            }
        }
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            if (jwt.getSubject() != null && !jwt.getSubject().isBlank()) {
                return jwt.getSubject();
            }
        }
        if (authentication != null && authentication.getName() != null && !authentication.getName().isBlank()
                && !"anonymousUser".equalsIgnoreCase(authentication.getName())) {
            return authentication.getName();
        }
        return null;
    }
}
