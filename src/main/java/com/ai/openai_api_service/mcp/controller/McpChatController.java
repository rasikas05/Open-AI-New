package com.ai.openai_api_service.mcp.controller;

import com.ai.openai_api_service.mcp.dto.McpChatRequest;
import com.ai.openai_api_service.mcp.dto.McpChatResponse;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.ai.openai_api_service.mcp.security.McpIdentitySupport;
import com.ai.openai_api_service.mcp.service.McpOrchestratorService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Standalone MCP endpoint — independent of {@code /api/chat} and Comprehend chat.
 * Phase 2: Bedrock tool loop with Cognito identity propagation and write confirmation.
 */
@RestController
@RequestMapping("/mcp")
@Tag(name = "MCP", description = "Standalone MCP conversational tool loop (Phase 2)")
public class McpChatController {

    private static final Logger log = LoggerFactory.getLogger(McpChatController.class);

    private final McpOrchestratorService mcpOrchestratorService;

    public McpChatController(McpOrchestratorService mcpOrchestratorService) {
        this.mcpOrchestratorService = mcpOrchestratorService;
    }

    @PostMapping("/chat")
    @Operation(
            summary = "MCP conversational chat",
            description = "Authenticated Bedrock tool loop over discovered MCP tools. "
                    + "Write tools require a server-issued confirmationToken. "
                    + "Does not modify Comprehend chat or M3 Bot modes."
    )
    public ResponseEntity<McpChatResponse> chat(
            @Valid @RequestBody McpChatRequest request,
            HttpServletRequest httpRequest
    ) {
        McpCallerIdentity identity = McpIdentitySupport.fromRequest(httpRequest);
        log.debug(
                "MCP /mcp/chat entered Phase 2 subjectPresent={} tokenPresent={}",
                identity.hasSubject(),
                identity.hasToken()
        );
        McpChatResponse response = mcpOrchestratorService.handleChat(request, identity);
        return ResponseEntity.ok(response);
    }
}
