package com.ai.openai_api_service.workmate.service;

import com.ai.openai_api_service.mcp.dto.McpChatRequest;
import com.ai.openai_api_service.mcp.dto.McpChatResponse;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.ai.openai_api_service.mcp.service.McpOrchestratorService;
import com.ai.openai_api_service.workmate.config.WorkMateProperties;
import com.ai.openai_api_service.workmate.dto.WorkMateChatRequest;
import com.ai.openai_api_service.workmate.security.WorkMateIdentitySupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.regex.Pattern;

/**
 * WorkMate adapter: tenant allowlist + dual identity + delegate to MCP orchestrator.
 * Does not modify MCP orchestration internals.
 */
@Service
public class WorkMateChatService {

    private static final Logger log = LoggerFactory.getLogger(WorkMateChatService.class);
    private static final Pattern USER_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._@\\-]{1,128}$");

    private final WorkMateProperties properties;
    private final WorkMateIdTokenProvider idTokenProvider;
    private final McpOrchestratorService mcpOrchestratorService;

    public WorkMateChatService(
            WorkMateProperties properties,
            WorkMateIdTokenProvider idTokenProvider,
            McpOrchestratorService mcpOrchestratorService
    ) {
        this.properties = properties;
        this.idTokenProvider = idTokenProvider;
        this.mcpOrchestratorService = mcpOrchestratorService;
    }

    public McpChatResponse chat(Jwt jwt, WorkMateChatRequest request) {
        if (!properties.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "WorkMate is disabled");
        }
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "request is required");
        }

        String tenantCode = requireTrimmed(request.getTenantCode(), "tenantCode");
        String userId = requireTrimmed(request.getUserId(), "userId");
        assertAllowedTenant(tenantCode);
        assertValidUserId(userId);

        String employeeSubject = WorkMateIdentitySupport.employeeSubjectKey(tenantCode, userId);
        String technicalIdToken = idTokenProvider.requireIdToken();

        // Dual identity: subject = employee key for confirmation; token = technical MCP ID token.
        McpCallerIdentity identity = new McpCallerIdentity(employeeSubject, technicalIdToken);

        McpChatRequest mcpRequest = toMcpRequest(request);

        String clientId = jwt != null ? jwt.getClaimAsString("client_id") : null;
        log.info(
                "WorkMate chat tenantCode={} userId={} clientIdPresent={} conversationIdPresent={} confirmationPresent={}",
                tenantCode,
                userId,
                clientId != null && !clientId.isBlank(),
                request.getConversationId() != null && !request.getConversationId().isBlank(),
                request.getConfirmationToken() != null && !request.getConfirmationToken().isBlank()
        );

        McpChatResponse response = mcpOrchestratorService.handleChat(mcpRequest, identity);

        log.info(
                "WorkMate chat complete tenantCode={} userId={} conversationId={} toolsUsed={} pendingTool={}",
                tenantCode,
                userId,
                response != null ? response.getConversationId() : null,
                response != null ? response.getToolsUsed() : null,
                response != null ? response.getPendingTool() : null
        );
        return response;
    }

    private void assertAllowedTenant(String tenantCode) {
        boolean allowed = properties.getAllowedTenantCodes().stream()
                .filter(c -> c != null && !c.isBlank())
                .map(c -> c.trim())
                .anyMatch(c -> c.equals(tenantCode));
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "WorkMate is not enabled for this tenant");
        }
    }

    private void assertValidUserId(String userId) {
        if (!USER_ID_PATTERN.matcher(userId).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userId format is invalid");
        }
        // Reject accidental embedding of tenant delimiter abuse for subject key
        if (userId.contains("|")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userId format is invalid");
        }
    }

    private static McpChatRequest toMcpRequest(WorkMateChatRequest request) {
        McpChatRequest mcp = new McpChatRequest();
        mcp.setMessage(request.getMessage());
        mcp.setConversationId(request.getConversationId());
        mcp.setHistory(request.getHistory());
        mcp.setConfirmationToken(request.getConfirmationToken());
        return mcp;
    }

    private static String requireTrimmed(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required");
        }
        return value.trim();
    }
}
