package com.ai.openai_api_service.workmate.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * WorkMate Homepages adapter settings.
 * Technical Cognito ID token is server-held only — never employee identity.
 */
@ConfigurationProperties(prefix = "workmate")
public class WorkMateProperties {

    private boolean enabled = true;

    /** Exact tenant codes allowed to use WorkMate (server authoritative). */
    private List<String> allowedTenantCodes = new ArrayList<>(List.of("EM47JBNURMACJZ8F_DEM"));

    private final Mcp mcp = new Mcp();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getAllowedTenantCodes() {
        return allowedTenantCodes;
    }

    public void setAllowedTenantCodes(List<String> allowedTenantCodes) {
        this.allowedTenantCodes = allowedTenantCodes != null ? allowedTenantCodes : new ArrayList<>();
    }

    public Mcp getMcp() {
        return mcp;
    }

    public static class Mcp {
        /** Static Cognito ID token (token_use=id). Prefer secret/env injection. */
        private String cognitoIdToken = "";

        /** Optional refresh token for rotating the ID token. */
        private String refreshToken = "";

        /** Cognito token endpoint, e.g. https://xxx.auth.region.amazoncognito.com/oauth2/token */
        private String tokenEndpoint = "";

        private String clientId = "";

        private String clientSecret = "";

        /** Refresh this many seconds before JWT exp. */
        private long refreshSkewSeconds = 300;

        public String getCognitoIdToken() {
            return cognitoIdToken;
        }

        public void setCognitoIdToken(String cognitoIdToken) {
            this.cognitoIdToken = cognitoIdToken != null ? cognitoIdToken : "";
        }

        public String getRefreshToken() {
            return refreshToken;
        }

        public void setRefreshToken(String refreshToken) {
            this.refreshToken = refreshToken != null ? refreshToken : "";
        }

        public String getTokenEndpoint() {
            return tokenEndpoint;
        }

        public void setTokenEndpoint(String tokenEndpoint) {
            this.tokenEndpoint = tokenEndpoint != null ? tokenEndpoint : "";
        }

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId != null ? clientId : "";
        }

        public String getClientSecret() {
            return clientSecret;
        }

        public void setClientSecret(String clientSecret) {
            this.clientSecret = clientSecret != null ? clientSecret : "";
        }

        public long getRefreshSkewSeconds() {
            return refreshSkewSeconds;
        }

        public void setRefreshSkewSeconds(long refreshSkewSeconds) {
            this.refreshSkewSeconds = refreshSkewSeconds > 0 ? refreshSkewSeconds : 300;
        }
    }
}
