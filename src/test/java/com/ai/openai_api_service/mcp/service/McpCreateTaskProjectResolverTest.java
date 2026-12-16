package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.exception.McpException;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class McpCreateTaskProjectResolverTest {

    @Mock
    private McpToolExecutionService toolExecutionService;

    private McpCreateTaskProjectResolver resolver;
    private final McpCallerIdentity identity = new McpCallerIdentity("sub-1", "token");

    @BeforeEach
    void setUp() {
        resolver = new McpCreateTaskProjectResolver(toolExecutionService, new ObjectMapper());
    }

    private void stubProjects(String json) {
        when(toolExecutionService.execute(eq("listTenantProjects"), any(), eq(identity)))
                .thenReturn(McpSchema.CallToolResult.builder()
                        .addTextContent(json)
                        .isError(false)
                        .build());
        when(toolExecutionService.resultToText(any())).thenReturn(json);
    }

    @Test
    void resolveForPending_success_byProjectName() {
        stubProjects("""
                {"projects":[
                  {"projectId":"6a7304829cbb9a834e5fc188","projectName":"GFT-PUNE"},
                  {"projectId":"6a0f1089c55cce55bf0e0da9","projectName":"GFT france"}
                ]}
                """);

        Map<String, Object> resolved = resolver.resolveForPending(
                Map.of("projectName", "GFT-PUNE", "title", "Fix login"),
                identity
        );

        assertEquals("GFT-PUNE", resolved.get("projectName"));
        assertEquals("6a7304829cbb9a834e5fc188", resolved.get("projectId"));
        assertEquals("Fix login", resolved.get("title"));
    }

    @Test
    void resolveForPending_unknownProject_asksUserToSelect() {
        stubProjects("""
                {"projects":[
                  {"projectId":"6a7304829cbb9a834e5fc188","projectName":"GFT-PUNE"}
                ]}
                """);

        McpException ex = assertThrows(
                McpException.class,
                () -> resolver.resolveForPending(Map.of("projectName", "NOPE"), identity)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertTrue(ex.getMessage().contains("Unknown project"));
        assertTrue(ex.getMessage().contains("GFT-PUNE"));
    }

    @Test
    void resolveForPending_ambiguousProject_asksUserToSelect() {
        stubProjects("""
                {"projects":[
                  {"projectId":"aaaaaaaaaaaaaaaaaaaaaaaa","projectName":"Shared"},
                  {"projectId":"bbbbbbbbbbbbbbbbbbbbbbbb","projectName":"Shared"}
                ]}
                """);

        McpException ex = assertThrows(
                McpException.class,
                () -> resolver.resolveForPending(Map.of("projectName", "Shared"), identity)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertTrue(ex.getMessage().contains("ambiguous"));
    }

    @Test
    void resolveForPending_crossTenantId_rejected() {
        stubProjects("""
                {"projects":[
                  {"projectId":"6a7304829cbb9a834e5fc188","projectName":"GFT-PUNE"}
                ]}
                """);

        McpException ex = assertThrows(
                McpException.class,
                () -> resolver.resolveForPending(
                        Map.of("projectId", "6a59f271871acfaaedde7772"),
                        identity
                )
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertTrue(ex.getMessage().contains("does not belong"));
    }
}
