package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.exception.OpenAIException;
import com.ai.openai_api_service.mcp.config.McpClientProperties;
import com.ai.openai_api_service.mcp.dto.McpChatMessageDto;
import com.ai.openai_api_service.mcp.dto.McpChatRequest;
import com.ai.openai_api_service.mcp.dto.McpChatResponse;
import com.ai.openai_api_service.mcp.dto.McpToolDefinitionDto;
import com.ai.openai_api_service.mcp.exception.McpException;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.ai.openai_api_service.service.LlmChatCompletionsClient;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Phase 2 MCP coordinator: Bedrock tool loop with confirmation and identity safeguards.
 */
@Service
public class McpOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(McpOrchestratorService.class);

    public static final String DISABLED_MESSAGE = "MCP client is disabled";
    /** Retained for Phase 1 test compatibility when discovery-only path is needed. */
    public static final String READY_MESSAGE = "MCP client connected; tools discovered.";

    public static final int MAX_LLM_ROUNDS = 4;
    public static final int MAX_TOOL_CALLS_PER_ROUND = 3;
    public static final int MAX_TOOL_CALLS_PER_REQUEST = 6;

    /**
     * Instructs the model to emit write tool calls; server owns user-facing confirmation.
     * Package-visible for regression tests that assert verbal-only confirmation is forbidden.
     */
    static final String SYSTEM_PROMPT = """
            You are the M3 MCP assistant. Use the provided tools to help the authenticated user.
            Never invent user IDs, Cognito IDs, createdBy, or claim a write succeeded unless a tool result confirms it.
            When the user wants to create a task or incident and required arguments are known, you MUST call \
            createTask or createIncidentTicket with those arguments. Do NOT ask the user to confirm in prose \
            and do NOT summarize a proposed write without a tool call — the server intercepts the tool call \
            and issues a confirmationToken. If required arguments are missing, ask only for the missing fields.
            Prefer read tools (whoAmI, listTenantProjects, getEmployeeDetails) when gathering context.
            For createTask, call listTenantProjects first, then pass projectName (readable name such as GFT-PUNE). \
            Never ask the user for MongoDB project IDs and never invent project IDs.
            Keep replies concise and factual based on tool results.
            """;

    static final String VERBAL_CONFIRMATION_NUDGE = """
            Do not ask the user to confirm in prose. If createTask or createIncidentTicket arguments are complete, \
            call that tool now. If arguments are incomplete, ask only for the missing fields. Never claim the write succeeded.
            """;

    private final McpClientProperties properties;
    private final McpToolDiscoveryService toolDiscoveryService;
    private final McpOpenAiToolMapper toolMapper;
    private final McpHistoryValidator historyValidator;
    private final McpToolExecutionService toolExecutionService;
    private final McpPendingConfirmationStore pendingConfirmationStore;
    private final McpCreateTaskProjectResolver createTaskProjectResolver;
    private final LlmChatCompletionsClient llmClient;
    private final ObjectMapper objectMapper;

    public McpOrchestratorService(
            McpClientProperties properties,
            McpToolDiscoveryService toolDiscoveryService,
            McpOpenAiToolMapper toolMapper,
            McpHistoryValidator historyValidator,
            McpToolExecutionService toolExecutionService,
            McpPendingConfirmationStore pendingConfirmationStore,
            McpCreateTaskProjectResolver createTaskProjectResolver,
            LlmChatCompletionsClient llmClient,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.toolDiscoveryService = toolDiscoveryService;
        this.toolMapper = toolMapper;
        this.historyValidator = historyValidator;
        this.toolExecutionService = toolExecutionService;
        this.pendingConfirmationStore = pendingConfirmationStore;
        this.createTaskProjectResolver = createTaskProjectResolver;
        this.llmClient = llmClient;
        this.objectMapper = objectMapper;
    }

    public McpChatResponse handleChat(McpChatRequest request) {
        return handleChat(request, null);
    }

    public McpChatResponse handleChat(McpChatRequest request, McpCallerIdentity identity) {
        if (!properties.isEnabled()) {
            throw new McpException(HttpStatus.SERVICE_UNAVAILABLE, DISABLED_MESSAGE);
        }
        if (request == null || request.getMessage() == null || request.getMessage().isBlank()) {
            throw new McpException(HttpStatus.BAD_REQUEST, "message is required");
        }
        if (identity == null || !identity.hasSubject()) {
            throw new McpException(HttpStatus.UNAUTHORIZED, "Authenticated user is required for MCP chat");
        }
        if (!identity.hasToken()) {
            throw new McpException(
                    HttpStatus.UNAUTHORIZED,
                    "Cognito Bearer ID token is required for MCP chat (do not rely on static USER_ID_TOKEN)"
            );
        }

        List<McpChatMessageDto> history = historyValidator.validate(request.getHistory());
        List<McpToolDefinitionDto> discovered = toolDiscoveryService.discoverTools();
        List<Map<String, Object>> openAiTools = toolMapper.toOpenAiTools(discovered);

        String conversationId = request.getConversationId();
        if (conversationId == null || conversationId.isBlank()) {
            conversationId = UUID.randomUUID().toString();
        }

        List<String> toolsUsed = new ArrayList<>();
        List<Map<String, Object>> messages = buildInitialMessages(history, request.getMessage());

        // Confirm path: execute pending write with server-stored args (not client history).
        if (request.getConfirmationToken() != null && !request.getConfirmationToken().isBlank()) {
            return handleConfirmation(
                    request.getConfirmationToken(),
                    identity,
                    messages,
                    openAiTools,
                    discovered,
                    conversationId,
                    toolsUsed
            );
        }

        return runToolLoop(messages, openAiTools, discovered, conversationId, identity, toolsUsed);
    }

    private McpChatResponse handleConfirmation(
            String confirmationToken,
            McpCallerIdentity identity,
            List<Map<String, Object>> messages,
            List<Map<String, Object>> openAiTools,
            List<McpToolDefinitionDto> discovered,
            String conversationId,
            List<String> toolsUsed
    ) {
        Optional<McpPendingWrite> pendingOpt =
                pendingConfirmationStore.consume(confirmationToken, identity.subject());
        if (pendingOpt.isEmpty()) {
            throw new McpException(
                    HttpStatus.CONFLICT,
                    "Invalid, expired, or already-used confirmation token"
            );
        }
        McpPendingWrite pending = pendingOpt.get();
        try {
            McpSchema.CallToolResult result = toolExecutionService.execute(
                    pending.toolName(),
                    pending.arguments(),
                    identity
            );
            String resultText = toolExecutionService.resultToText(result);
            boolean error = Boolean.TRUE.equals(result.isError());
            toolsUsed.add(pending.toolName());
            messages.add(Map.of(
                    "role", "assistant",
                    "content", "Confirmed execution of " + pending.toolName() + "."
            ));
            messages.add(Map.of(
                    "role", "user",
                    "content", "Tool " + pending.toolName() + " result (isError=" + error + "):\n" + resultText
                            + (error ? "\nDo not claim success." : "\nSummarize the outcome for the user.")
            ));
        } catch (McpException e) {
            throw e;
        } catch (Exception e) {
            throw new McpException(HttpStatus.BAD_GATEWAY, "Confirmed tool execution failed", e);
        }

        // Finalize with Bedrock (no tools needed for summary).
        try {
            LlmChatCompletionsClient.ToolChatCompletionResult finalResult = llmClient.completeWithTools(
                    messages,
                    List.of(),
                    0.2,
                    1024,
                    "McpFinalize"
            );
            return conversationalResponse(
                    finalResult.content() != null && !finalResult.content().isBlank()
                            ? finalResult.content()
                            : "The confirmed operation completed.",
                    conversationId,
                    discovered,
                    toolsUsed,
                    null,
                    null
            );
        } catch (OpenAIException e) {
            throw new McpException(mapLlmStatus(e.getStatusCode()), e.getMessage(), e);
        }
    }

    private McpChatResponse runToolLoop(
            List<Map<String, Object>> messages,
            List<Map<String, Object>> openAiTools,
            List<McpToolDefinitionDto> discovered,
            String conversationId,
            McpCallerIdentity identity,
            List<String> toolsUsed
    ) {
        int toolCallsThisRequest = 0;
        boolean verbalWriteNudgeUsed = false;

        for (int round = 1; round <= MAX_LLM_ROUNDS; round++) {
            LlmChatCompletionsClient.ToolChatCompletionResult completion;
            try {
                // Main loop always offers tools; McpFinalize is reserved for post-tool summary / confirmation phrasing.
                completion = llmClient.completeWithTools(
                        messages,
                        openAiTools,
                        0.2,
                        2048,
                        "McpTool"
                );
            } catch (OpenAIException e) {
                throw new McpException(mapLlmStatus(e.getStatusCode()), e.getMessage(), e);
            }

            if (!completion.hasToolCalls()) {
                String text = completion.content() != null ? completion.content() : "";
                if (text.isBlank()) {
                    text = "I could not produce a reply. Please try again.";
                }
                // Model asked for confirmation in prose without a write tool_call — nudge once to call the tool.
                // Never invent confirmationToken or parse write args from assistant text.
                if (!verbalWriteNudgeUsed && looksLikeVerbalWriteConfirmation(text)) {
                    verbalWriteNudgeUsed = true;
                    messages.add(Map.of("role", "assistant", "content", text));
                    messages.add(Map.of("role", "user", "content", VERBAL_CONFIRMATION_NUDGE));
                    log.info("MCP re-prompting after verbal write confirmation without tool_calls");
                    continue;
                }
                return conversationalResponse(text, conversationId, discovered, toolsUsed, null, null);
            }

            List<LlmChatCompletionsClient.ToolCall> toolCalls = completion.toolCalls();
            if (toolCalls.size() > MAX_TOOL_CALLS_PER_ROUND) {
                toolCalls = toolCalls.subList(0, MAX_TOOL_CALLS_PER_ROUND);
            }

            messages.add(completion.assistantMessage());

            List<Map<String, Object>> toolResultMessages = new ArrayList<>();
            String pendingToken = null;
            String pendingTool = null;
            String pendingSummary = null;

            for (LlmChatCompletionsClient.ToolCall call : toolCalls) {
                if (toolCallsThisRequest >= MAX_TOOL_CALLS_PER_REQUEST) {
                    toolResultMessages.add(toolMessage(
                            call.id(),
                            "Tool-call limit reached for this request. Stop calling tools."
                    ));
                    continue;
                }

                Map<String, Object> args = parseArguments(call.argumentsJson());
                args = McpArgumentSanitizer.sanitize(args);

                if (McpWriteTools.isWriteTool(call.name())) {
                    if (identity.subject() == null || identity.subject().isBlank()) {
                        throw new McpException(HttpStatus.UNAUTHORIZED, "Authenticated user required for write tools");
                    }
                    Map<String, Object> pendingArgs = args;
                    if (McpWriteTools.CREATE_TASK.equalsIgnoreCase(call.name())) {
                        // Resolve name→ID via listTenantProjects before storing pending.
                        // Confirmation UI shows projectName; pending stores resolved projectId.
                        pendingArgs = createTaskProjectResolver.resolveForPending(args, identity);
                    }
                    McpPendingWrite pending = pendingConfirmationStore.create(
                            identity.subject(),
                            call.name(),
                            pendingArgs
                    );
                    pendingToken = pending.confirmationToken();
                    pendingTool = call.name();
                    pendingSummary = buildPendingSummary(call.name(), pendingArgs);
                    String displayName = createTaskProjectResolver.displayProjectName(pendingArgs);
                    toolResultMessages.add(toolMessage(
                            call.id(),
                            "WRITE_PENDING_CONFIRMATION: Tool '" + call.name()
                                    + "' was NOT executed. Server issued confirmationToken="
                                    + pendingToken
                                    + (displayName != null ? ". Project: " + displayName : "")
                                    + ". Tell the user to confirm using the project name; do not claim success; do not show MongoDB IDs."
                    ));
                    // Only one pending write per response.
                    break;
                }

                toolCallsThisRequest++;
                toolsUsed.add(call.name());
                try {
                    McpSchema.CallToolResult result = toolExecutionService.execute(call.name(), args, identity);
                    String text = toolExecutionService.resultToText(result);
                    if (Boolean.TRUE.equals(result.isError())) {
                        toolResultMessages.add(toolMessage(
                                call.id(),
                                "Tool error (do not fabricate success): " + text
                        ));
                    } else {
                        toolResultMessages.add(toolMessage(call.id(), text));
                    }
                } catch (McpException e) {
                    toolResultMessages.add(toolMessage(
                            call.id(),
                            "Tool execution failed (do not fabricate success): " + e.getMessage()
                    ));
                } catch (Exception e) {
                    toolResultMessages.add(toolMessage(
                            call.id(),
                            "Tool execution failed (do not fabricate success): unexpected error"
                    ));
                }
            }

            messages.addAll(toolResultMessages);

            if (pendingToken != null) {
                // One more LLM turn to phrase the confirmation request (no tools).
                try {
                    LlmChatCompletionsClient.ToolChatCompletionResult ask = llmClient.completeWithTools(
                            messages,
                            List.of(),
                            0.2,
                            1024,
                            "McpFinalize"
                    );
                    String msg = ask.content() != null && !ask.content().isBlank()
                            ? ask.content()
                            : pendingSummary;
                    return conversationalResponse(
                            msg,
                            conversationId,
                            discovered,
                            toolsUsed,
                            pendingToken,
                            pendingTool
                    );
                } catch (OpenAIException e) {
                    return conversationalResponse(
                            pendingSummary,
                            conversationId,
                            discovered,
                            toolsUsed,
                            pendingToken,
                            pendingTool
                    );
                }
            }
        }

        return conversationalResponse(
                "I reached the maximum number of reasoning steps for this request. Please try a simpler question.",
                conversationId,
                discovered,
                toolsUsed,
                null,
                null
        );
    }

    private List<Map<String, Object>> buildInitialMessages(List<McpChatMessageDto> history, String userMessage) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", SYSTEM_PROMPT));
        for (McpChatMessageDto turn : history) {
            messages.add(Map.of("role", turn.getRole(), "content", turn.getContent() != null ? turn.getContent() : ""));
        }
        messages.add(Map.of("role", "user", "content", userMessage));
        return messages;
    }

    /**
     * Detects assistant prose that proposes a write / asks the user to confirm without a tool_call.
     * Used only to re-prompt the model — never to invent pending confirmation state.
     */
    static boolean looksLikeVerbalWriteConfirmation(String assistantText) {
        if (assistantText == null || assistantText.isBlank()) {
            return false;
        }
        String lower = assistantText.toLowerCase(java.util.Locale.ROOT);
        boolean asksConfirm = lower.contains("confirm")
                || lower.contains("proceed")
                || lower.contains("shall i")
                || lower.contains("should i");
        boolean mentionsWrite = lower.contains("create the task")
                || lower.contains("create a task")
                || lower.contains("creating the task")
                || lower.contains("create task")
                || lower.contains("incident")
                || lower.contains("create the ticket")
                || lower.contains("create a ticket");
        return asksConfirm && mentionsWrite;
    }

    private Map<String, Object> toolMessage(String toolCallId, String content) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", "tool");
        msg.put("tool_call_id", toolCallId != null ? toolCallId : "");
        msg.put("content", content != null ? content : "");
        return msg;
    }

    private Map<String, Object> parseArguments(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(
                    argumentsJson,
                    new TypeReference<Map<String, Object>>() {
                    }
            );
            return parsed != null ? new LinkedHashMap<>(parsed) : new LinkedHashMap<>();
        } catch (Exception e) {
            log.warn("Failed to parse tool arguments JSON; using empty map");
            return new LinkedHashMap<>();
        }
    }

    private String buildPendingSummary(String toolName, Map<String, Object> args) {
        try {
            Map<String, Object> displayArgs = new LinkedHashMap<>(args != null ? args : Map.of());
            // Prefer human-readable project name in confirmation copy; keep ID only server-side.
            if (displayArgs.containsKey("projectName")) {
                displayArgs.remove("projectId");
            }
            String argsJson = objectMapper.writeValueAsString(displayArgs);
            String projectLabel = createTaskProjectResolver.displayProjectName(args);
            String prefix = projectLabel != null
                    ? "Confirmation required before executing " + toolName + " for project " + projectLabel
                    : "Confirmation required before executing " + toolName;
            return prefix + " with arguments: " + argsJson
                    + ". Reply with confirmation and include the confirmationToken from this response.";
        } catch (Exception e) {
            return "Confirmation required before executing " + toolName + ".";
        }
    }

    private static HttpStatus mapLlmStatus(int statusCode) {
        if (statusCode == 401) {
            return HttpStatus.UNAUTHORIZED;
        }
        if (statusCode == 403) {
            return HttpStatus.FORBIDDEN;
        }
        if (statusCode == 429) {
            return HttpStatus.TOO_MANY_REQUESTS;
        }
        if (statusCode >= 500 && statusCode < 600) {
            return HttpStatus.BAD_GATEWAY;
        }
        if (statusCode == 504) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        return HttpStatus.BAD_GATEWAY;
    }

    private McpChatResponse conversationalResponse(
            String message,
            String conversationId,
            List<McpToolDefinitionDto> discovered,
            List<String> toolsUsed,
            String confirmationToken,
            String pendingTool
    ) {
        McpChatResponse response = new McpChatResponse();
        response.setSuccess(true);
        response.setMessage(message);
        response.setConversationId(conversationId);
        // Keep tools field for Phase 1 API compatibility; empty on conversational turns.
        response.setTools(List.of());
        response.setToolsUsed(toolsUsed != null ? new ArrayList<>(toolsUsed) : new ArrayList<>());
        response.setConfirmationToken(confirmationToken);
        response.setPendingTool(pendingTool);
        // discovered retained for logging/debug — not dumped into tools on conversational replies
        log.debug("MCP chat complete conversationId={} toolsUsed={} pendingTool={} discoveredCount={}",
                conversationId,
                toolsUsed,
                pendingTool,
                discovered != null ? discovered.size() : 0);
        return response;
    }
}
