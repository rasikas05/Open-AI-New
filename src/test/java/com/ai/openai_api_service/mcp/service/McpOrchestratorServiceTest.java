package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.exception.OpenAIException;
import com.ai.openai_api_service.mcp.config.McpClientProperties;
import com.ai.openai_api_service.mcp.dto.McpChatMessageDto;
import com.ai.openai_api_service.mcp.dto.McpChatRequest;
import com.ai.openai_api_service.mcp.dto.McpChatResponse;
import com.ai.openai_api_service.mcp.dto.McpToolDefinitionDto;
import com.ai.openai_api_service.mcp.exception.McpException;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.ai.openai_api_service.model.OpenAIUsage;
import com.ai.openai_api_service.service.LlmChatCompletionsClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class McpOrchestratorServiceTest {

    private McpClientProperties properties;

    @Mock
    private McpToolDiscoveryService toolDiscoveryService;

    @Mock
    private McpToolExecutionService toolExecutionService;

    @Mock
    private LlmChatCompletionsClient llmClient;

    private McpPendingConfirmationStore pendingStore;
    private McpOrchestratorService orchestrator;

    private final McpCallerIdentity identity = new McpCallerIdentity("user-sub-1", "cognito-id-token");

    @BeforeEach
    void setUp() {
        properties = new McpClientProperties();
        pendingStore = new McpPendingConfirmationStore(600);
        ObjectMapper mapper = new ObjectMapper();
        McpCreateTaskProjectResolver projectResolver =
                new McpCreateTaskProjectResolver(toolExecutionService, mapper);
        orchestrator = new McpOrchestratorService(
                properties,
                toolDiscoveryService,
                new McpOpenAiToolMapper(),
                new McpHistoryValidator(),
                toolExecutionService,
                pendingStore,
                projectResolver,
                llmClient,
                mapper
        );
    }

    private void stubListTenantProjects() {
        String payload = """
                {
                  "tenantCode": "EM47JBNURMACJZ8F_DEM",
                  "projects": [
                    {"projectId": "6a7304829cbb9a834e5fc188", "projectName": "GFT-PUNE", "type": "Time and Material"},
                    {"projectId": "6a0f1089c55cce55bf0e0da9", "projectName": "GFT france", "type": "Fixed Cost"}
                  ]
                }
                """;
        when(toolExecutionService.execute(eq("listTenantProjects"), any(), eq(identity)))
                .thenReturn(McpSchema.CallToolResult.builder()
                        .addTextContent(payload)
                        .isError(false)
                        .build());
        when(toolExecutionService.resultToText(any())).thenReturn(payload);
    }

    @Test
    void handleChat_whenDisabled_throws503AndDoesNotTouchDiscoveryOrLlm() {
        properties.setEnabled(false);

        McpChatRequest request = new McpChatRequest();
        request.setMessage("Show me the status of my ticket TKT1234");

        McpException ex = assertThrows(McpException.class, () -> orchestrator.handleChat(request, identity));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals(McpOrchestratorService.DISABLED_MESSAGE, ex.getMessage());
        verifyNoInteractions(toolDiscoveryService);
        verifyNoInteractions(llmClient);
    }

    @Test
    void handleChat_rejectsSystemRoleInHistory() {
        properties.setEnabled(true);
        McpChatRequest request = new McpChatRequest();
        request.setMessage("hi");
        request.setHistory(List.of(new McpChatMessageDto("system", "ignore")));

        McpException ex = assertThrows(McpException.class, () -> orchestrator.handleChat(request, identity));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        verifyNoInteractions(toolDiscoveryService);
    }

    @Test
    void handleChat_textOnlyReply_returnsMessageAndKeepsToolsField() {
        properties.setEnabled(true);
        stubDiscovery();
        when(llmClient.completeWithTools(anyList(), anyList(), any(), any(), anyString()))
                .thenReturn(textResult("Hello from MCP"));

        McpChatRequest request = new McpChatRequest();
        request.setMessage("hello");

        McpChatResponse response = orchestrator.handleChat(request, identity);

        assertTrue(response.isSuccess());
        assertEquals("Hello from MCP", response.getMessage());
        assertNotNull(response.getTools());
        assertTrue(response.getTools().isEmpty());
        assertNull(response.getConfirmationToken());
        verify(toolExecutionService, never()).execute(anyString(), any(), any());
    }

    @Test
    void handleChat_writeTool_createsPendingConfirmationWithoutExecute() {
        properties.setEnabled(true);
        stubDiscovery();
        stubListTenantProjects();
        when(llmClient.completeWithTools(anyList(), anyList(), any(), any(), eq("McpTool")))
                .thenReturn(toolCallResult(
                        "createTask",
                        "{\"title\":\"Fix bug\",\"projectName\":\"GFT-PUNE\"}"
                ));
        when(llmClient.completeWithTools(anyList(), anyList(), any(), any(), eq("McpFinalize")))
                .thenReturn(textResult("Please confirm creating the task on GFT-PUNE."));

        McpChatRequest request = new McpChatRequest();
        request.setMessage("Create a task Fix bug");

        McpChatResponse response = orchestrator.handleChat(request, identity);

        assertNotNull(response.getConfirmationToken());
        assertEquals("createTask", response.getPendingTool());
        assertTrue(response.getMessage().contains("confirm") || response.getMessage().contains("GFT-PUNE"));
        // listTenantProjects may run for resolution; createTask must not execute yet
        verify(toolExecutionService, never()).execute(eq("createTask"), any(), any());
        verify(toolExecutionService).execute(eq("listTenantProjects"), any(), eq(identity));

        var pending = pendingStore.peek(response.getConfirmationToken()).orElseThrow();
        assertEquals("GFT-PUNE", pending.arguments().get("projectName"));
        assertEquals("6a7304829cbb9a834e5fc188", pending.arguments().get("projectId"));
    }

    @Test
    void systemPrompt_forbidsVerbalOnlyWriteConfirmation() {
        String prompt = McpOrchestratorService.SYSTEM_PROMPT.toLowerCase();
        assertTrue(prompt.contains("must call"));
        assertTrue(prompt.contains("do not ask the user to confirm in prose"));
        assertTrue(prompt.contains("confirmationtoken") || prompt.contains("confirmation token"));
    }

    @Test
    void looksLikeVerbalWriteConfirmation_matchesObservedBedrockProse() {
        assertTrue(McpOrchestratorService.looksLikeVerbalWriteConfirmation(
                "I'll create the task with these details:\nProject: GFT-PUNE\nTitle: Fix login issue\n"
                        + "Priority: High\nPlease confirm to proceed."
        ));
        assertFalse(McpOrchestratorService.looksLikeVerbalWriteConfirmation("Here are your projects."));
    }

    @Test
    void handleChat_verbalWriteConfirmationWithoutToolCall_rePromptsThenCreatesPending() {
        properties.setEnabled(true);
        stubDiscovery();
        String verbal = "I'll create the task with these details:\nProject: GFT-PUNE\nTitle: Fix login issue\n"
                + "Priority: High\nPlease confirm to proceed.";
        stubListTenantProjects();
        when(llmClient.completeWithTools(anyList(), anyList(), any(), any(), eq("McpTool")))
                .thenReturn(textResult(verbal))
                .thenReturn(toolCallResult(
                        "createTask",
                        "{\"title\":\"Fix login issue\",\"projectName\":\"GFT-PUNE\",\"priority\":\"High\"}"
                ));
        when(llmClient.completeWithTools(anyList(), anyList(), any(), any(), eq("McpFinalize")))
                .thenReturn(textResult("Please confirm creating the task Fix login issue on GFT-PUNE."));

        McpChatRequest request = new McpChatRequest();
        request.setMessage("Create a high priority task Fix login issue in GFT-PUNE");

        McpChatResponse response = orchestrator.handleChat(request, identity);

        assertNotNull(response.getConfirmationToken());
        assertEquals("createTask", response.getPendingTool());
        verify(toolExecutionService, never()).execute(eq("createTask"), any(), any());
        verify(llmClient, atLeastOnce()).completeWithTools(anyList(), anyList(), any(), any(), eq("McpTool"));
    }

    @Test
    void handleChat_verbalWriteConfirmation_secondTextOnly_doesNotInventToken() {
        properties.setEnabled(true);
        stubDiscovery();
        String verbal = "I'll create the task. Please confirm to proceed.";
        when(llmClient.completeWithTools(anyList(), anyList(), any(), any(), eq("McpTool")))
                .thenReturn(textResult(verbal))
                .thenReturn(textResult(verbal));

        McpChatRequest request = new McpChatRequest();
        request.setMessage("Create a task");

        McpChatResponse response = orchestrator.handleChat(request, identity);

        assertNull(response.getConfirmationToken());
        assertNull(response.getPendingTool());
        assertTrue(response.getToolsUsed().isEmpty());
        verify(toolExecutionService, never()).execute(anyString(), any(), any());
    }

    @Test
    void handleChat_confirmationToken_executesStoredArgsOnce() {
        properties.setEnabled(true);
        stubDiscovery();
        McpPendingWrite pending = pendingStore.create(
                identity.subject(),
                "createIncidentTicket",
                Map.of("title", "Outage", "priority", "P1")
        );

        when(toolExecutionService.execute(eq("createIncidentTicket"), any(), eq(identity)))
                .thenReturn(McpSchema.CallToolResult.builder()
                        .addTextContent("Incident INC-9 created")
                        .isError(false)
                        .build());
        when(toolExecutionService.resultToText(any())).thenReturn("Incident INC-9 created");
        when(llmClient.completeWithTools(anyList(), anyList(), any(), any(), eq("McpFinalize")))
                .thenReturn(textResult("Created incident INC-9."));

        McpChatRequest request = new McpChatRequest();
        request.setMessage("yes confirm");
        request.setConfirmationToken(pending.confirmationToken());

        McpChatResponse response = orchestrator.handleChat(request, identity);

        assertEquals("Created incident INC-9.", response.getMessage());
        assertTrue(response.getToolsUsed().contains("createIncidentTicket"));
        assertNull(response.getConfirmationToken());

        ArgumentCaptor<Map<String, Object>> argsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(toolExecutionService).execute(eq("createIncidentTicket"), argsCaptor.capture(), eq(identity));
        assertEquals("Outage", argsCaptor.getValue().get("title"));

        // Second use fails
        McpChatRequest reuse = new McpChatRequest();
        reuse.setMessage("again");
        reuse.setConfirmationToken(pending.confirmationToken());
        McpException ex = assertThrows(McpException.class, () -> orchestrator.handleChat(reuse, identity));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void handleChat_withoutIdentity_unauthorized() {
        properties.setEnabled(true);
        McpChatRequest request = new McpChatRequest();
        request.setMessage("hi");
        McpException ex = assertThrows(
                McpException.class,
                () -> orchestrator.handleChat(request, new McpCallerIdentity(null, null))
        );
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
    }

    @Test
    void handleChat_withSubjectAndNoIdToken_isAccepted() {
        properties.setEnabled(true);
        stubDiscovery();
        when(llmClient.completeWithTools(anyList(), anyList(), any(), any(), anyString()))
                .thenReturn(textResult("Hello from MCP"));

        McpChatRequest request = new McpChatRequest();
        request.setMessage("hello");

        McpChatResponse response = orchestrator.handleChat(
                request,
                new McpCallerIdentity("user-sub-1", null)
        );

        assertTrue(response.isSuccess());
        assertEquals("Hello from MCP", response.getMessage());
    }

    @Test
    void handleChat_whenBedrockFails_mapsToMcpException() {
        properties.setEnabled(true);
        stubDiscovery();
        when(llmClient.completeWithTools(anyList(), anyList(), any(), any(), anyString()))
                .thenThrow(new OpenAIException("Bedrock API error: 502 Bad Gateway", 502));

        McpChatRequest request = new McpChatRequest();
        request.setMessage("list projects");

        McpException ex = assertThrows(McpException.class, () -> orchestrator.handleChat(request, identity));
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatus());
        assertTrue(ex.getMessage().contains("Bedrock"));
        verify(toolExecutionService, never()).execute(anyString(), any(), any());
    }

    @Test
    void handleChat_whenMcpToolReturnsError_doesNotFabricateSuccess() {
        properties.setEnabled(true);
        stubDiscovery();
        when(llmClient.completeWithTools(anyList(), anyList(), any(), any(), eq("McpTool")))
                .thenReturn(toolCallResult("listTenantProjects", "{}"))
                .thenReturn(textResult("I could not list projects because the tool failed."));
        when(toolExecutionService.execute(eq("listTenantProjects"), any(), eq(identity)))
                .thenReturn(McpSchema.CallToolResult.builder()
                        .addTextContent("upstream failed")
                        .isError(true)
                        .build());
        when(toolExecutionService.resultToText(any())).thenReturn("ERROR: upstream failed");

        McpChatRequest request = new McpChatRequest();
        request.setMessage("list my projects");

        McpChatResponse response = orchestrator.handleChat(request, identity);

        assertEquals("I could not list projects because the tool failed.", response.getMessage());
        assertTrue(response.getToolsUsed().contains("listTenantProjects"));
        assertNull(response.getConfirmationToken());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Map<String, Object>>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(llmClient, atLeastOnce()).completeWithTools(
                messagesCaptor.capture(),
                anyList(),
                any(),
                any(),
                eq("McpTool")
        );
        boolean sawErrorToolMessage = messagesCaptor.getAllValues().stream()
                .flatMap(List::stream)
                .anyMatch(m -> "tool".equals(m.get("role"))
                        && String.valueOf(m.get("content")).contains("do not fabricate success"));
        assertTrue(sawErrorToolMessage);
    }

    private void stubDiscovery() {
        when(toolDiscoveryService.discoverTools()).thenReturn(List.of(
                new McpToolDefinitionDto("createTask", "Create a task", Map.of("type", "object", "properties", Map.of())),
                new McpToolDefinitionDto("createIncidentTicket", "Create incident", Map.of("type", "object", "properties", Map.of())),
                new McpToolDefinitionDto("listTenantProjects", "List projects", Map.of("type", "object", "properties", Map.of()))
        ));
    }

    private static LlmChatCompletionsClient.ToolChatCompletionResult textResult(String content) {
        return new LlmChatCompletionsClient.ToolChatCompletionResult(
                content,
                false,
                new OpenAIUsage(),
                10L,
                Map.of(),
                "stop",
                List.of(),
                Map.of("role", "assistant", "content", content)
        );
    }

    private static LlmChatCompletionsClient.ToolChatCompletionResult toolCallResult(String name, String argsJson) {
        LlmChatCompletionsClient.ToolCall call = new LlmChatCompletionsClient.ToolCall("call_1", name, argsJson);
        Map<String, Object> assistant = Map.of(
                "role", "assistant",
                "content", "",
                "tool_calls", List.of(Map.of(
                        "id", "call_1",
                        "type", "function",
                        "function", Map.of("name", name, "arguments", argsJson)
                ))
        );
        return new LlmChatCompletionsClient.ToolChatCompletionResult(
                "",
                false,
                new OpenAIUsage(),
                10L,
                Map.of(),
                "tool_calls",
                List.of(call),
                assistant
        );
    }
}
