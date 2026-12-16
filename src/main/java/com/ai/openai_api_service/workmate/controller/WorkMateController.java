package com.ai.openai_api_service.workmate.controller;

import com.ai.openai_api_service.mcp.dto.McpChatResponse;
import com.ai.openai_api_service.security.AuthPrincipalLabels;
import com.ai.openai_api_service.service.TenantClientBindingService;
import com.ai.openai_api_service.workmate.dto.WorkMateChatRequest;
import com.ai.openai_api_service.workmate.service.WorkMateChatService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Homepages CustomerApi entry for WorkMate.
 * Auth: ION M2M JWT + TenantClientBinding + tenant allowlist.
 * Does not expose or accept Cognito service ID tokens from the client.
 */
@RestController
@RequestMapping("/api/workmate")
@Tag(name = "WorkMate", description = "Homepages WorkMate MCP chat adapter (M2M + dual identity)")
@CrossOrigin(origins = "*")
public class WorkMateController {

    private static final Logger log = LoggerFactory.getLogger(WorkMateController.class);

    private final WorkMateChatService workMateChatService;
    private final TenantClientBindingService tenantClientBindingService;

    public WorkMateController(
            WorkMateChatService workMateChatService,
            TenantClientBindingService tenantClientBindingService
    ) {
        this.workMateChatService = workMateChatService;
        this.tenantClientBindingService = tenantClientBindingService;
    }

    @PostMapping("/chat")
    @PreAuthorize("hasAuthority(@requiredM2mScope.authority)")
    @Operation(
            summary = "WorkMate chat",
            description = "M2M-authenticated WorkMate chat. Employee attribution via userId; "
                    + "technical Cognito ID token is injected server-side. "
                    + "Confirmation tokens bind to tenantCode|userId."
    )
    public ResponseEntity<McpChatResponse> chat(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody WorkMateChatRequest request
    ) {
        log.info("WorkMate request from auth: {}", AuthPrincipalLabels.forLog(jwt));
        tenantClientBindingService.assertAuthorizedForTenant(jwt, request.getTenantCode());
        McpChatResponse response = workMateChatService.chat(jwt, request);
        return ResponseEntity.ok(response);
    }
}
