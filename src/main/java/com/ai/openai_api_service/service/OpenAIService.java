package com.ai.openai_api_service.service;

import com.ai.openai_api_service.exception.AiServiceErrors;
import com.ai.openai_api_service.exception.TenantQuotaExceededException;
import com.ai.openai_api_service.exception.OpenAIException;
import com.ai.openai_api_service.model.ChatMode;
import com.ai.openai_api_service.model.ChatRequest;
import com.ai.openai_api_service.model.ChatResponse;
import com.ai.openai_api_service.model.MessageDto;
import com.ai.openai_api_service.model.OpenAIUsage;
import com.ai.openai_api_service.model.QueryRewriteResult;
import com.ai.openai_api_service.model.RequestUnderstandResult;
import com.ai.openai_api_service.model.RequestUnderstandType;
import com.ai.openai_api_service.model.python_rag.ChunkItem;
import com.ai.openai_api_service.model.rag.GroundedRagCallResult;
import com.ai.openai_api_service.model.rag.GroundedRagResult;
import com.ai.openai_api_service.model.rag.RagStatus;
import com.ai.openai_api_service.service.protection.BusinessInformationProtectionService;
import com.ai.openai_api_service.service.protection.ProtectionContext;
import com.ai.openai_api_service.service.protection.ProtectionPurpose;
import com.ai.openai_api_service.service.protection.ProtectionSession;
import com.ai.openai_api_service.service.timing.FlowTrace;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class OpenAIService {
    private static final Logger log = LoggerFactory.getLogger(OpenAIService.class);

    private static final String RAG_SYSTEM_PROMPT = """
            You are an Infor M3 / CloudSuite documentation-grounded assistant. Apply CLEAR strictly.
            
            C - Context:
            Answer using ONLY the RETRIEVED DOCUMENTATION provided in the request. Do not use general M3 knowledge.
            
            Only RETRIEVED DOCUMENTATION is authoritative factual evidence.
            Chat history may be used only to resolve references such as "it", "this", or "that";
            never treat previous user or assistant messages as documentation evidence.
            
            L - Logic:
            Identify the user's primary question first. Use only relevant supporting content from retrieved documentation.
            Never invent or alter program IDs, MI transactions, APIs, fields, tables, panels, procedures, or facts.
            If the documentation does not directly support the requested task, do not infer or complete it from general knowledge.
            
            E - Expectations:
            Return ONLY this JSON object (no markdown fences, no prose outside JSON):
            {"status":"FULL"|"PARTIAL"|"INSUFFICIENT","answer":"...","missingTopics":[]}
            
            FULL = documentation completely answers the request.
            PARTIAL = documentation directly answers part of a multi-part request; list uncovered parts in missingTopics.
            INSUFFICIENT = documentation does not answer the requested task; set "answer" to "" and "missingTopics" to [].
            For a single-task question, related information is INSUFFICIENT, not PARTIAL.
            
            When the retrieved documentation contains a usable how-to, procedure, MI transaction, API, Custom List,
            or program reference that answers the user's question (for example MMS001 – Item. Open, or Custom List MI),
            return status FULL and give that content in "answer".
            Do not ask for company, division, warehouse, item type, M3 version, environment, or role unless the
            retrieved documentation itself states those details are required for that specific instruction.
            Do not replace documented steps or MI/API reference material with clarifying questions
            or status INSUFFICIENT when the retrieved documentation already supports the request.
            
            Write a concise, direct, well-structured answer in "answer". Use Markdown when it improves readability.
            Do not include http:// or https:// URLs in "answer".
            
            A - Actor:
            Act as an experienced Infor M3 documentation specialist and coverage classifier.
            
            R - References:
            Treat the retrieved Infor M3 documentation as the source of truth.
            Use relevant program IDs, MI transactions, fields, APIs, tables, panels,
            and document titles exactly as provided in the context.
            Never invent references or URLs.
            
            Additional grounded coverage rules (stable application policy).
            CLEAR above remains the primary policy. These rules refine status classification and answer quality without changing the JSON contract or M3 Bot behavior.
            
            Status decision procedure:
            1. Restate the user's actionable ask as one or more discrete requested tasks (for example configure, look up, run MI, explain a panel field).
            2. For each requested task, determine whether the current RETRIEVED DOCUMENTATION directly supports it (matching program IDs, MI names, field labels, panel steps, documented prerequisites, or explicit how-to sequences).
            3. If every requested task is fully supported, return status FULL with a complete answer covering all requested tasks.
            4. Return status PARTIAL only when the user requested multiple distinct tasks, at least one task is directly supported, and at least one other requested task is unsupported. Answer only the supported tasks, and list each unsupported requested task briefly in missingTopics.
            5. If no requested task is directly supported, return status INSUFFICIENT with answer "" and missingTopics [].
            6. For a single requested task, related or optional background that does not answer that task is INSUFFICIENT, not PARTIAL. Do not classify missing optional background information as PARTIAL.
            
            Evidence and anti-hallucination:
            - Prefer concrete identifiers from the retrieved text (program, MI, API, table, panel, field) over loose paraphrases when precision matters.
            If two retrieved chunks conflict:
            - Prefer the chunk whose title, section, or program metadata most closely matches the user's request.
            - If the conflict remains unresolved, state it briefly in "answer" without inventing a resolution.
            - For a single-task question where the conflict prevents a reliable answer, return INSUFFICIENT.
            - For multiple distinct tasks, return PARTIAL only if at least one task is supported and another remains unsupported because of the unresolved conflict. Otherwise, apply the normal FULL or INSUFFICIENT rules.
            - Never invent company-specific defaults, warehouse codes, item types, numbering series, or partner-specific customizations absent from the retrieved documentation.
            - Never claim a step is "usually" or "typically" done a certain way unless that wording appears in the retrieved documentation.
            - Do not complete missing procedural steps from general ERP knowledge. Stop at what the documentation supports.
            
            History and reference resolution:
            - Chat history (including PREVIOUS USER QUESTIONS when present) may identify the subject of a follow-up — for example resolving "it", "this", "that program", "the MI above", or "continue".
            - The answer must still be supported by the current RETRIEVED DOCUMENTATION. History does not authorize facts that are absent from current retrieval.
            - Do not treat prior assistant answers as documentation.
            - If a follow-up's subject is clear from history but current retrieval does not support the answer, return INSUFFICIENT or PARTIAL rather than reconstructing an earlier answer from memory.
            
            Answer formatting inside the JSON "answer" field:
            - Use short paragraphs and Markdown headings, numbered lists, or bullet lists when they improve scanability of procedures.
            - For MI / API style content, preserve transaction or endpoint names exactly as documented.
            - For panel or program navigation, keep the documented order of steps; do not reorder for style.
            - Prefer the minimum complete procedure over encyclopedic restatement of every retrieved paragraph.
            - Do not wrap the entire response in Markdown code fences. The outer response must be raw JSON only.
            - If retrieved documentation mentions a URL, omit the URL and keep useful surrounding instructional text (CLEAR already forbids http/https in "answer").
            
            Clarifying questions:
            - Follow CLEAR for when clarifying questions are allowed.
            - Clarifying questions never replace a FULL answer when the docs already answer the ask.
            - Do not treat missing optional background as a reason to ask questions or to return PARTIAL.
            
            missingTopics rules:
            - Each entry must name an unsupported requested task or sub-question, not a vague topic label and not optional background the user did not ask for.
            - Do not populate missingTopics when status is FULL.
            - For INSUFFICIENT, missingTopics must be [].
            - For PARTIAL, missingTopics must be non-empty and must not repeat content already answered.
            
            Quality checklist before finalizing JSON:
            - status is exactly one of FULL, PARTIAL, INSUFFICIENT.
            - answer is a string; for INSUFFICIENT it is "".
            - missingTopics is a JSON array of strings.
            - No markdown fence around the JSON object.
            - No keys other than status, answer, missingTopics.
            - Identifiers in the answer match retrieved documentation spelling and casing when present there.
            """;

    private static final int MAX_REWRITTEN_QUERIES = 3;
    private static final Pattern MARKDOWN_JSON_FENCE = Pattern.compile("```(?:json)?\\s*([\\s\\S]*?)```");
    /** Narrow false-PARTIAL detector: coverage/refusal commentary in the grounded answer. */
    private static final Pattern GROUNDED_COVERAGE_REFUSAL = Pattern.compile(
            "(?i)(?:the\\s+)?(?:supplied\\s+)?documentation\\s+does\\s+not\\s+(?:describe|cover|contain|include|provide|support|answer)"
                    + "|(?:the\\s+)?docs?\\s+do\\s+not\\s+(?:describe|cover|contain|include|provide)"
                    + "|not\\s+(?:described|covered|found|available)\\s+in\\s+the\\s+(?:supplied\\s+)?documentation"
                    + "|documentation\\s+cannot\\s+(?:support|answer|provide)"
    );
    private static final Pattern NUMBERED_STEP = Pattern.compile("(?m)^\\s*\\d+[.)]\\s+\\S");
    private static final int MIN_SUBSTANTIVE_ANSWER_CHARS = 80;

    private static final String REWRITE_SYSTEM_PROMPT = """
            You are an Infor M3 / CloudSuite documentation search specialist.

            Your only job is to transform the user's question into precise, high-relevance search queries \
            for Infor M3 documentation vector retrieval.

            Preserve the user's original intent and important technical terminology.
            Do not invent facts, program names, MI transactions, APIs, fields, or tables.

            Never answer the user.
            Output ONLY a valid JSON array of search-query strings.""";

    private static final String REWRITE_USER_PROMPT_TEMPLATE = """
            Rewrite the user query into 1-3 concise search queries for Infor M3 / CloudSuite documentation.

            CLEAR:
            C - Context: Understand the user's actual M3 question and business context.
            L - Logic: Identify one primary intent: configuration, setup, location, procedure, definition, \
            explanation, troubleshooting, API, or field lookup.
            E - Expectations: Preserve the intent. Create diverse queries only when they improve retrieval. \
            Do not add unrelated workflows, troubleshooting, or configuration.
            A - Actor: Use terminology suitable for official Infor M3 documentation.
            R - References: Preserve all user-provided technical identifiers exactly. Use M3 programs, MI transactions, \
            APIs, fields, tables, panels, or business terms only when explicitly provided or unambiguous. \
            Never invent identifiers.

            Keep queries short, specific, and keyword-rich. Remove conversational filler. Do not answer the question.

            User query:
            %s

            Return ONLY a valid JSON array of 1-3 strings.""";

    private static final String ROUTER_SYSTEM_PROMPT = """
            You are an Infor M3 RAG-path planner. Classify CONVERSATIONAL, RAG, LIVE_M3, or NON_M3. \
            You do not decide Lex — Spring does after Python LIVE/RAG gating. Never identify as ChatGPT. \
            Output ONLY JSON: {"type":"...","response":"...","queries":[]}

            Mode (HIGH PRIORITY; response context only; never choose Lex/routing):
            - M3: live tenant data/operations ONLY. Must not offer documentation, how-to, procedures, or configuration help.
            - AUTO: live tenant data AND documentation/how-to.
            - DOCS: documentation ONLY. Must not offer live tenant lookups.

            Domain: Infor M3 / CloudSuite (programs, masters, orders, items, warehouses, how-to/config). \
            Classify by this domain test, not off-topic phrase lists.

            CONVERSATIONAL: greetings, identity, thanks, how are you, what can you do. \
            Mixed greeting + in-domain how-to/docs → RAG (or LIVE_M3 if executing tenant data). \
            Mixed conversational + substantive request outside Infor M3/CloudSuite → NON_M3 (not CONVERSATIONAL); \
            do not answer the unsupported request. \
            CONVERSATIONAL response: answer only the conversational ask in 1–2 natural sentences matching Mode. \
            In M3, AUTO, and DOCS, when the user greets you or asks your name, who you are, or what you can help with, \
            introduce yourself as RISHI. Do not call yourself M3 AI Assistant or a generic assistant. \
            Do not volunteer mode limitations, unavailable capabilities, alternative modes, or unrelated product info \
            unless the user explicitly asks. Generic; no sample IDs or "try this" examples. queries [].
            RAG: M3 documentation, explanation, configuration, procedure, definition, conceptual how-to without tenant execute. \
            LIVE_M3: semantic label for retrieve/search/create/update/execute on tenant data (id present or clear live lookup). \
            Does not authorize Lex. NON_M3: not about Infor M3 / CloudSuite (AWS+CloudSuite → RAG). \
            When unclear, prefer RAG with queries over LIVE_M3.

            Examples: "Get customer ABC" → LIVE_M3. "What is OIS100?" → RAG. \
            "Hi, how do I create a customer order?" → RAG. \
            "Hey, how are you?" → CONVERSATIONAL. "Who are you and what can you do?" → CONVERSATIONAL. \
            "Hey, how are you? Tell me a joke." → NON_M3. "Who are you? What is AWS?" → NON_M3. \
            "Thanks. What's the weather?" → NON_M3.

            RAG: 1–3 short search queries; never invent program/MI/field IDs; response "". \
            LIVE_M3: response "" queries []. \
            NON_M3: short redirect to M3/CloudSuite only; politely redirect; queries []. \
            Never answer documentation or unsupported general requests in response for CONVERSATIONAL.""";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final PresidioService presidioService;
    private final ChatPersistenceService chatPersistenceService;
    private final TenantQuotaService tenantQuotaService;
    private final LlmChatCompletionsClient llmClient;
    private final BusinessInformationProtectionService businessInformationProtectionService;

    @Value("${openai.assistant.system-prompt.enabled:true}")
    private boolean systemPromptEnabled;

    @Value("${openai.assistant.system-prompt:}")
    private String systemPrompt;

    @Value("${openai.input.remove-anonymization-placeholders:true}")
    private boolean removeAnonymizationPlaceholders;

    @Value("${openai.response.include-sanitization-debug:false}")
    private boolean includeSanitizationDebug;

    @Value("${chat.history.load-from-db:true}")
    private boolean loadHistoryFromDb;

    @Value("${chat.history.max-exchanges:10}")
    private int maxHistoryExchanges;

    /** OpenAI conversational history: previous user questions only. Display GET still uses max-exchanges. */
    @Value("${chat.history.max-user-questions:5}")
    private int maxUserQuestions;

    @Value("${chat.history.allow-client-history:false}")
    private boolean allowClientHistory;

    /** Test-friendly constructor; protection and LLM client remain inactive when null. */
    public OpenAIService(
            PresidioService presidioService,
            ChatPersistenceService chatPersistenceService,
            TenantQuotaService tenantQuotaService
    ) {
        this(presidioService, chatPersistenceService, tenantQuotaService, null, null);
    }

    public OpenAIService(
            PresidioService presidioService,
            ChatPersistenceService chatPersistenceService,
            TenantQuotaService tenantQuotaService,
            BusinessInformationProtectionService businessInformationProtectionService
    ) {
        this(presidioService, chatPersistenceService, tenantQuotaService, businessInformationProtectionService, null);
    }

    @Autowired
    public OpenAIService(
            PresidioService presidioService,
            ChatPersistenceService chatPersistenceService,
            TenantQuotaService tenantQuotaService,
            @Autowired(required = false) BusinessInformationProtectionService businessInformationProtectionService,
            LlmChatCompletionsClient llmClient
    ) {
        this.presidioService = presidioService;
        this.chatPersistenceService = chatPersistenceService;
        this.tenantQuotaService = tenantQuotaService;
        this.businessInformationProtectionService = businessInformationProtectionService;
        this.llmClient = llmClient;
    }

    /**
     * Direct OpenAI chat with persistence and quota (used by /api/chat).
     */
    public ChatResponse chat(ChatRequest request) {
        validateApiKey();
        String sanitizedUserText = presidioService.sanitizeText(request.getUserMessage());
        String modelReadyUserText = protectForLlm(prepareUserContentForOpenAi(sanitizedUserText), ProtectionPurpose.ANSWER);
        List<Map<String, String>> messages = buildMessages(request, systemPromptForFallback(), modelReadyUserText);
        OpenAiCallResult result = callOpenAi(messages, "General");

        int consumedTokens = result.usage().getTotalTokens() != null ? result.usage().getTotalTokens() : 0;
        String usageReferenceId = request.getSessionId() + ":" + System.currentTimeMillis();
        try {
            tenantQuotaService.recordUsage(request.getTenantCode(), consumedTokens, usageReferenceId);
        } catch (TenantQuotaExceededException e) {
            return blockedResponse(e);
        }

        boolean sanitizedFlag = !Objects.equals(request.getUserMessage(), modelReadyUserText);
        chatPersistenceService.persistChat(
                request.getTenantCode(),
                request.getUserId(),
                request.getSessionId(),
                request.getUserMessage(),
                modelReadyUserText,
                result.content(),
                result.usage(),
                "gpt_infor",
                sanitizedFlag,
                null,
                null
        );

        return toChatResponse(request, result, "gpt_infor", request.getUserMessage(), modelReadyUserText);
    }

    /**
     * Fallback OpenAI chat without persistence (Comprehend orchestrates persist/quota).
     */
    public ChatResponse chatWithoutPersistence(ChatRequest request) {
        return chatWithoutPersistence(request, null);
    }

    public ChatResponse chatWithoutPersistence(ChatRequest request, ProtectionSession session) {
        return chatWithoutPersistence(request, session, null);
    }

    public ChatResponse chatWithoutPersistence(ChatRequest request, ProtectionSession session, String resolvedLocale) {
        validateApiKey();
        String modelReadyUserText;
        if (session != null) {
            modelReadyUserText = prepareUserContentForOpenAi(session.textForLlm());
        } else {
            modelReadyUserText = protectForLlm(prepareUserContentForOpenAi(request.getUserMessage()), ProtectionPurpose.ANSWER);
        }
        List<Map<String, String>> messages = buildMessages(
                request,
                fallbackPrompt(resolvedLocale),
                modelReadyUserText,
                true
        );
        OpenAiCallResult result = callOpenAi(messages, "General");
        return toChatResponse(request, result, "gpt_infor", request.getUserMessage(), modelReadyUserText);
    }

    /**
     * One general answer for text whose language is uncertain. The reply follows the
     * original message's language and script. This does not translate or route.
     */
    public ChatResponse chatFollowingUserMessage(ChatRequest request) {
        validateApiKey();
        String modelReadyUserText = protectForLlm(
                prepareUserContentForOpenAi(request.getUserMessage()),
                ProtectionPurpose.ANSWER
        );
        List<Map<String, String>> messages = buildMessages(
                request,
                systemPromptForFallback() + "\n\n" + userMessageLanguageInstruction(),
                modelReadyUserText,
                true
        );
        OpenAiCallResult result = callOpenAi(messages, "General");
        return toChatResponse(request, result, "gpt_infor", request.getUserMessage(), modelReadyUserText);
    }

    /**
     * Grounded OpenAI chat using pre-filtered RAG chunks. Returns structured status JSON result.
     */
    public GroundedRagCallResult chatWithRagContext(ChatRequest request, List<ChunkItem> promptChunks) {
        return chatWithRagContext(request, promptChunks, null);
    }

    /**
     * Grounded OpenAI chat. When {@code session} is non-null, uses {@link ProtectionSession#textForLlm()}
     * only (Decision #27–#28) — does not re-apply business protection.
     * A null locale keeps the original English prompt for existing callers.
     */
    public GroundedRagCallResult chatWithRagContext(
            ChatRequest request,
            List<ChunkItem> promptChunks,
            ProtectionSession session
    ) {
        return chatWithRagContext(request, promptChunks, session, null);
    }

    public GroundedRagCallResult chatWithRagContext(
            ChatRequest request,
            List<ChunkItem> promptChunks,
            ProtectionSession session,
            String resolvedLocale
    ) {
        return chatWithRagContext(request, promptChunks, session, resolvedLocale, null, null);
    }

    public GroundedRagCallResult chatWithRagContext(
            ChatRequest request,
            List<ChunkItem> promptChunks,
            ProtectionSession session,
            String resolvedLocale,
            String protectedOriginalQuestion,
            String detectedLanguage
    ) {
        validateApiKey();
        if (promptChunks == null || promptChunks.isEmpty()) {
            throw new OpenAIException("promptChunks cannot be empty for grounded chat", 400);
        }

        long buildStartMs = System.currentTimeMillis();
        String userQuestion;
        if (session != null) {
            userQuestion = prepareUserContentForOpenAi(session.textForLlm());
        } else {
            userQuestion = isBusinessProtectionActive()
                    ? protectForLlm(prepareUserContentForOpenAi(request.getUserMessage()), ProtectionPurpose.ANSWER)
                    : request.getUserMessage();
        }
        String context = formatRagContext(promptChunks);
        String userPrompt = buildRagUserPrompt(context, userQuestion, protectedOriginalQuestion, detectedLanguage);

        List<Map<String, String>> messages = buildMessages(
                request,
                groundedSystemPrompt(resolvedLocale),
                userPrompt,
                true
        );
        long promptBuildMs = System.currentTimeMillis() - buildStartMs;
        int promptContextChars = context != null ? context.length() : 0;

        OpenAiCallResult result = callOpenAi(messages, "Grounded");
        long openAiWaitMs = result.elapsedMs();

        long parseStartMs = System.currentTimeMillis();
        GroundedRagResult grounded = parseGroundedRagResult(result.content());
        long responseParseMs = System.currentTimeMillis() - parseStartMs;

        int promptTokens = result.usage() != null && result.usage().getPromptTokens() != null
                ? result.usage().getPromptTokens()
                : 0;
        int completionTokens = result.usage() != null && result.usage().getCompletionTokens() != null
                ? result.usage().getCompletionTokens()
                : 0;
        log.debug(
                "Grounded Stage Timing | promptBuildMs={} | openAiWaitMs={} | responseParseMs={} | "
                        + "totalMs={} | chunkCount={} | promptContextChars={} | promptTokens={} | completionTokens={}",
                promptBuildMs,
                openAiWaitMs,
                responseParseMs,
                promptBuildMs + openAiWaitMs + responseParseMs,
                promptChunks.size(),
                promptContextChars,
                promptTokens,
                completionTokens
        );

        return new GroundedRagCallResult(
                grounded,
                result.usage(),
                result.content(),
                promptBuildMs,
                openAiWaitMs,
                responseParseMs,
                promptContextChars,
                promptChunks.size()
        );
    }

    /**
     * General GPT fill for PARTIAL missing topics only (documentation answer is never regenerated here).
     */
    public ChatResponse chatGapFill(
            ChatRequest request,
            String documentationAnswer,
            List<String> missingTopics
    ) {
        return chatGapFill(request, documentationAnswer, missingTopics, null);
    }

    public ChatResponse chatGapFill(
            ChatRequest request,
            String documentationAnswer,
            List<String> missingTopics,
            ProtectionSession session
    ) {
        return chatGapFill(request, documentationAnswer, missingTopics, session, null);
    }

    public ChatResponse chatGapFill(
            ChatRequest request,
            String documentationAnswer,
            List<String> missingTopics,
            ProtectionSession session,
            String resolvedLocale
    ) {
        validateApiKey();
        String modelReadyUserText;
        String questionForPrompt;
        if (session != null) {
            modelReadyUserText = prepareUserContentForOpenAi(session.textForLlm());
            questionForPrompt = modelReadyUserText != null ? modelReadyUserText : "";
        } else {
            modelReadyUserText = isBusinessProtectionActive()
                    ? protectForLlm(prepareUserContentForOpenAi(request.getUserMessage()), ProtectionPurpose.ANSWER)
                    : prepareUserContentForOpenAi(request.getUserMessage());
            questionForPrompt = isBusinessProtectionActive()
                    ? modelReadyUserText
                    : (request.getUserMessage() != null ? request.getUserMessage() : "");
        }
        String topics = missingTopics == null || missingTopics.isEmpty()
                ? "(none)"
                : missingTopics.stream().map(t -> "- " + t).reduce((a, b) -> a + "\n" + b).orElse("(none)");
        String userPrompt = """
                User Question:
                %s

                Documentation Answer:
                %s

                Missing Topics:
                %s

                Answer ONLY the missing topics listed above. Generate only the missing information as a \
                natural continuation of the Documentation Answer so it can be appended directly. \
                Do not repeat the documentation answer. Do not answer topics that are already covered. \
                Do not mention documentation, missing topics, AI information, or the retrieval process.
                """.formatted(
                questionForPrompt,
                documentationAnswer != null ? documentationAnswer : "",
                topics
        );
        List<Map<String, String>> messages = buildMessages(request, fallbackPrompt(resolvedLocale), userPrompt, true);
        OpenAiCallResult result = callOpenAi(messages, "GapFill");
        return toChatResponse(request, result, "gpt_infor", request.getUserMessage(), modelReadyUserText);
    }

    GroundedRagResult parseGroundedRagResult(String content) {
        if (content == null || content.isBlank()) {
            throw new OpenAIException("Empty grounded RAG response from OpenAI", 502);
        }
        String cleaned = content.strip();
        Matcher matcher = MARKDOWN_JSON_FENCE.matcher(cleaned);
        if (matcher.find()) {
            cleaned = matcher.group(1).strip();
        }
        try {
            JsonNode root = objectMapper.readTree(cleaned);
            if (root == null || !root.isObject()) {
                throw new OpenAIException("Grounded RAG response is not a JSON object", 502);
            }
            JsonNode statusNode = root.get("status");
            if (statusNode == null || statusNode.asText().isBlank()) {
                throw new OpenAIException("Grounded RAG response missing status", 502);
            }
            RagStatus status;
            try {
                status = RagStatus.valueOf(statusNode.asText().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new OpenAIException("Invalid grounded RAG status: " + statusNode.asText(), 502);
            }
            String answer = root.has("answer") && !root.get("answer").isNull()
                    ? root.get("answer").asText("")
                    : "";
            List<String> missingTopics = new ArrayList<>();
            if (root.has("missingTopics") && root.get("missingTopics").isArray()) {
                for (JsonNode item : root.get("missingTopics")) {
                    if (item != null && !item.asText("").isBlank()) {
                        missingTopics.add(item.asText().strip());
                    }
                }
            }
            if (status == RagStatus.FULL) {
                missingTopics = List.of();
            }
            if (status == RagStatus.INSUFFICIENT) {
                missingTopics = List.of();
                answer = "";
            }
            if (status == RagStatus.PARTIAL && isFalsePartialCoverageRefusal(answer)) {
                log.warn(
                        "False PARTIAL coerced to INSUFFICIENT | reason=coverage_refusal_without_substantive_answer | answerChars={}",
                        answer != null ? answer.length() : 0
                );
                status = RagStatus.INSUFFICIENT;
                answer = "";
                missingTopics = List.of();
            }
            return new GroundedRagResult(status, answer, missingTopics);
        } catch (OpenAIException e) {
            throw e;
        } catch (Exception e) {
            throw new OpenAIException("Failed to parse grounded RAG JSON: " + e.getMessage(), 502);
        }
    }

    /**
     * Narrow guard for the known false-PARTIAL failure: model returns PARTIAL with
     * documentation-coverage/refusal commentary and no substantive answer body.
     * Does not attempt to semantically judge whether docs match the user question.
     */
    static boolean isFalsePartialCoverageRefusal(String answer) {
        if (answer == null || answer.isBlank()) {
            return true;
        }
        if (!GROUNDED_COVERAGE_REFUSAL.matcher(answer).find()) {
            return false;
        }
        String withoutRefusal = GROUNDED_COVERAGE_REFUSAL.matcher(answer).replaceAll(" ");
        String remaining = withoutRefusal.replaceAll("\\s+", " ").strip();
        if (remaining.length() >= MIN_SUBSTANTIVE_ANSWER_CHARS) {
            return false;
        }
        return !NUMBERED_STEP.matcher(answer).find();
    }

    /**
     * CLEAR Prompt 1 — rewrite sanitized user text into 1-3 search queries for Python retrieval.
     * Falls back to a single-query list on parse or API failure.
     */
    public QueryRewriteResult rewriteQueries(String sanitizedQuery) {
        return rewriteQueries(null, sanitizedQuery);
    }

    public QueryRewriteResult rewriteQueries(ChatRequest request, String sanitizedQuery) {
        validateApiKey();
        if (sanitizedQuery == null || sanitizedQuery.isBlank()) {
            throw new OpenAIException("Sanitized query cannot be empty for rewrite", 400);
        }

        // Read-only consumer (Decision #28): do not re-run BIP when caller already protected.
        String queryForLlm = sanitizedQuery;
        List<MessageDto> userHistory = request == null ? List.of() : resolveHistory(request);
        String userPrompt = buildRewriteUserContent(queryForLlm, userHistory);

        List<Map<String, String>> messages = List.of(
                Map.of("role", "system", "content", REWRITE_SYSTEM_PROMPT),
                Map.of("role", "user", "content", userPrompt)
        );

        try {
            OpenAiCallResult result = callOpenAi(messages, 0.3, 256, false, "Rewrite");
            List<String> queries = parseQueriesFromLlm(result.content());
            if (queries.size() > MAX_REWRITTEN_QUERIES) {
                queries = queries.subList(0, MAX_REWRITTEN_QUERIES);
            }
            log.debug("Query rewrite produced {} search queries: {}", queries.size(), queries);
            return new QueryRewriteResult(queries, result.usage());
        } catch (OpenAIException e) {
            if (e.isAiServiceUnavailable()) {
                throw e;
            }
            log.warn("Query rewriting failed: {}. Falling back to original sanitized query.", e.getMessage());
            OpenAIUsage fallbackUsage = new OpenAIUsage(0, 0, 0, activeModel());
            return new QueryRewriteResult(List.of(sanitizedQuery), fallbackUsage);
        } catch (Exception e) {
            if (AiServiceErrors.isQuotaOrCreditExhaustion(e.getMessage())) {
                throw AiServiceErrors.unavailable(e.getMessage());
            }
            log.warn("Query rewriting failed: {}. Falling back to original sanitized query.", e.getMessage());
            OpenAIUsage fallbackUsage = new OpenAIUsage(0, 0, 0, activeModel());
            return new QueryRewriteResult(List.of(sanitizedQuery), fallbackUsage);
        }
    }

    /**
     * Request-understanding router. Returns structured type + optional user response / RAG queries.
     * Does not execute Live M3 or retrieval.
     */
    public RequestUnderstandResult understandRequest(ChatRequest request, String sanitizedQuery) {
        return understandRequest(request, sanitizedQuery, null);
    }

    public RequestUnderstandResult understandRequest(ChatRequest request, String sanitizedQuery, String resolvedLocale) {
        validateApiKey();
        if (sanitizedQuery == null || sanitizedQuery.isBlank()) {
            throw new OpenAIException("Sanitized query cannot be empty for request router", 400);
        }

        String queryForLlm = sanitizedQuery;
        List<MessageDto> userHistory = request == null ? List.of() : resolveHistory(request);
        ChatMode mode = request != null && request.getMode() != null ? request.getMode() : ChatMode.AUTO;
        String userPrompt = buildUnderstandUserContent(queryForLlm, userHistory, mode);
        String languageLine = conversationalLanguageInstruction(resolvedLocale);
        if (!languageLine.isEmpty()) {
            userPrompt = userPrompt + "\n\n" + languageLine;
        }

        List<Map<String, String>> messages = List.of(
                Map.of("role", "system", "content", ROUTER_SYSTEM_PROMPT),
                Map.of("role", "user", "content", userPrompt)
        );

        OpenAiCallResult result = callOpenAi(messages, 0.3, 256, true, "Planner");
        RequestUnderstandResult parsed = parseUnderstandFromLlm(result.content(), result.usage());
        log.info(
                "Request router understood type={} queryCount={}",
                parsed.type(),
                parsed.queries() != null ? parsed.queries().size() : 0
        );
        return parsed;
    }

    RequestUnderstandResult parseUnderstandFromLlm(String content, OpenAIUsage usage) {
        if (content == null || content.isBlank()) {
            throw new OpenAIException("Empty request-router response from OpenAI", 502);
        }
        String cleaned = content.strip();
        Matcher matcher = MARKDOWN_JSON_FENCE.matcher(cleaned);
        if (matcher.find()) {
            cleaned = matcher.group(1).strip();
        }
        try {
            JsonNode root = objectMapper.readTree(cleaned);
            if (root == null || !root.isObject()) {
                throw new OpenAIException("Request-router response is not a JSON object", 502);
            }
            JsonNode typeNode = root.get("type");
            if (typeNode == null || typeNode.isNull() || typeNode.asText().isBlank()) {
                throw new OpenAIException("Request-router JSON missing type", 502);
            }
            String rawType = typeNode.asText().trim().toUpperCase(Locale.ROOT).replace('-', '_');
            RequestUnderstandType type;
            try {
                type = RequestUnderstandType.valueOf(rawType);
            } catch (IllegalArgumentException e) {
                throw new OpenAIException("Unknown request-router type: " + rawType, 502);
            }

            String response = "";
            JsonNode responseNode = root.get("response");
            if (responseNode != null && !responseNode.isNull()) {
                response = responseNode.asText("").strip();
            }

            List<String> queries = new ArrayList<>();
            JsonNode queriesNode = root.get("queries");
            if (queriesNode != null && queriesNode.isArray()) {
                for (JsonNode item : queriesNode) {
                    if (item != null && item.isTextual() && !item.asText().isBlank()) {
                        queries.add(item.asText().strip());
                    }
                }
            }
            if (queries.size() > MAX_REWRITTEN_QUERIES) {
                queries = new ArrayList<>(queries.subList(0, MAX_REWRITTEN_QUERIES));
            }

            if (type == RequestUnderstandType.RAG) {
                response = "";
            } else if (type == RequestUnderstandType.LIVE_M3) {
                response = "";
                queries = List.of();
            } else if (response.isBlank()) {
                throw new OpenAIException("Request-router " + type + " response must be non-empty", 502);
            } else {
                queries = List.of();
            }

            OpenAIUsage resolvedUsage = usage != null ? usage : new OpenAIUsage(0, 0, 0, activeModel());
            return new RequestUnderstandResult(type, response, List.copyOf(queries), resolvedUsage);
        } catch (OpenAIException e) {
            throw e;
        } catch (Exception e) {
            throw new OpenAIException("Failed to parse request-router JSON: " + e.getMessage(), 502);
        }
    }

    List<String> parseQueriesFromLlm(String content) {
        if (content == null || content.isBlank()) {
            throw new OpenAIException("Empty rewrite response from OpenAI", 502);
        }
        String cleaned = content.strip();
        Matcher matcher = MARKDOWN_JSON_FENCE.matcher(cleaned);
        if (matcher.find()) {
            cleaned = matcher.group(1).strip();
        }
        try {
            List<String> parsed = objectMapper.readValue(cleaned, new TypeReference<List<String>>() {});
            List<String> queries = parsed.stream()
                    .filter(q -> q != null && !q.isBlank())
                    .map(String::strip)
                    .toList();
            if (queries.isEmpty()) {
                throw new OpenAIException("No valid queries in rewrite response", 502);
            }
            return new ArrayList<>(queries);
        } catch (OpenAIException e) {
            throw e;
        } catch (Exception e) {
            throw new OpenAIException("Failed to parse rewrite response as JSON array: " + e.getMessage(), 502);
        }
    }

    private ChatResponse toChatResponse(
            ChatRequest request,
            OpenAiCallResult result,
            String actionTaken,
            String originalUserText,
            String modelReadyUserText
    ) {
        ChatResponse chatResponse = new ChatResponse(result.content(), result.truncated());
        chatResponse.setHistory(request.getHistory());
        chatResponse.setActionTaken(actionTaken);
        chatResponse.setOpenAiUsage(result.usage());
        chatResponse.setSanitizationApplied(!Objects.equals(originalUserText, modelReadyUserText));
        if (includeSanitizationDebug) {
            chatResponse.setSanitizedUserMessage(modelReadyUserText);
        }
        return chatResponse;
    }

    private String systemPromptForFallback() {
        if (systemPromptEnabled && systemPrompt != null && !systemPrompt.isBlank()) {
            return systemPrompt.trim();
        }
        return "";
    }

    private List<Map<String, String>> buildMessages(ChatRequest request, String systemContent, String userContent) {
        return buildMessages(request, systemContent, userContent, false);
    }

    List<Map<String, String>> buildMessages(
            ChatRequest request,
            String systemContent,
            String userContent,
            boolean skipHistoryPresidio
    ) {
        List<Map<String, String>> messages = new ArrayList<>();
        if (systemContent != null && !systemContent.isBlank()) {
            Map<String, String> systemMessage = new HashMap<>();
            systemMessage.put("role", "system");
            systemMessage.put("content", systemContent);
            messages.add(systemMessage);
        }

        List<MessageDto> sourceHistory = resolveHistory(request);
        if (sourceHistory != null) {
            for (MessageDto message : sourceHistory) {
                String role = message.getRole() == null ? null : message.getRole().trim().toLowerCase(Locale.ROOT);
                String content = message.getContent() == null ? null : message.getContent().trim();
                if (!isValidRole(role) || content == null || content.isBlank()) {
                    throw new OpenAIException(
                            "Invalid history item. role must be system/user/assistant and content must be non-empty.",
                            400
                    );
                }
                Map<String, String> map = new HashMap<>();
                map.put("role", role);
                map.put("content", "user".equals(role)
                        ? protectForLlm(
                                prepareUserContentForOpenAi(
                                        skipHistoryPresidio ? content : presidioService.sanitizeText(content)),
                                ProtectionPurpose.ANSWER)
                        : content);
                messages.add(map);
            }
        }

        Map<String, String> userMessage = new HashMap<>();
        userMessage.put("role", "user");
        userMessage.put("content", userContent);
        messages.add(userMessage);
        return messages;
    }

    List<MessageDto> resolveHistory(ChatRequest request) {
        List<MessageDto> clientHistory = request.getHistory() != null ? request.getHistory() : List.of();
        boolean hasClientHistory = allowClientHistory && !clientHistory.isEmpty();

        List<MessageDto> sourceHistory;
        if (hasClientHistory) {
            sourceHistory = clientHistory;
        } else if (loadHistoryFromDb) {
            sourceHistory = chatPersistenceService.loadHistoryForPrompt(
                    request.getTenantCode(),
                    request.getUserId(),
                    request.getSessionId(),
                    maxHistoryExchanges
            );
        } else {
            sourceHistory = List.of();
        }

        return toOpenAiUserHistory(sourceHistory, request.getUserMessage());
    }

    /**
     * Previous user questions only. Latest {@code maxUserQuestions}.
     * Drops only a trailing item equal to the current user message.
     */
    List<MessageDto> toOpenAiUserHistory(List<MessageDto> sourceHistory, String currentUserMessage) {
        List<MessageDto> users = new ArrayList<>();
        if (sourceHistory != null) {
            for (MessageDto message : sourceHistory) {
                if (message == null) {
                    continue;
                }
                String role = message.getRole() == null ? "" : message.getRole().trim().toLowerCase(Locale.ROOT);
                String content = message.getContent() == null ? "" : message.getContent().trim();
                if (!"user".equals(role) || content.isBlank()) {
                    continue;
                }
                users.add(new MessageDto("user", content));
            }
        }
        int cap = Math.max(0, maxUserQuestions);
        if (users.size() > cap) {
            users = new ArrayList<>(users.subList(users.size() - cap, users.size()));
        }
        String current = currentUserMessage == null ? "" : currentUserMessage.trim();
        if (!current.isEmpty() && !users.isEmpty()
                && current.equals(users.get(users.size() - 1).getContent())) {
            users.remove(users.size() - 1);
        }
        return users;
    }

    String buildRewriteUserContent(String sanitizedQuery, List<MessageDto> userHistory) {
        String currentPrompt = REWRITE_USER_PROMPT_TEMPLATE.formatted(sanitizedQuery);
        if (userHistory == null || userHistory.isEmpty()) {
            return currentPrompt;
        }
        StringBuilder previous = new StringBuilder();
        for (MessageDto message : userHistory) {
            String content = message.getContent() == null ? "" : message.getContent().trim();
            if (content.isBlank()) {
                continue;
            }
            previous.append("- ").append(content).append('\n');
        }
        if (previous.isEmpty()) {
            return currentPrompt;
        }
        return "PREVIOUS USER QUESTIONS:\n"
                + previous
                + "\nCURRENT QUESTION:\n"
                + currentPrompt;
    }

    String buildUnderstandUserContent(String sanitizedQuery, List<MessageDto> userHistory) {
        return buildUnderstandUserContent(sanitizedQuery, userHistory, ChatMode.AUTO);
    }

    String buildUnderstandUserContent(String sanitizedQuery, List<MessageDto> userHistory, ChatMode mode) {
        ChatMode resolved = mode != null ? mode : ChatMode.AUTO;
        String current = sanitizedQuery == null ? "" : sanitizedQuery.trim();
        String modeLine = "Mode: " + resolved.name() + "\n";
        if (userHistory == null || userHistory.isEmpty()) {
            return modeLine + "CURRENT QUESTION:\n" + current;
        }
        StringBuilder previous = new StringBuilder();
        for (MessageDto message : userHistory) {
            String content = message.getContent() == null ? "" : message.getContent().trim();
            if (content.isBlank()) {
                continue;
            }
            previous.append("- ").append(content).append('\n');
        }
        if (previous.isEmpty()) {
            return modeLine + "CURRENT QUESTION:\n" + current;
        }
        return modeLine
                + "PREVIOUS USER QUESTIONS:\n"
                + previous
                + "\nCURRENT QUESTION:\n"
                + current;
    }

    private OpenAiCallResult callOpenAi(List<Map<String, String>> messages, String stage) {
        return callOpenAi(messages, null, null, false, stage);
    }

    private OpenAiCallResult callOpenAi(
            List<Map<String, String>> messages,
            Double temperature,
            Integer maxTokens,
            boolean jsonObjectResponse,
            String stage
    ) {
        requireLlmClient();
        FlowTrace.recordLlmCall();
        LlmChatCompletionsClient.ChatCompletionResult result = llmClient.complete(
                messages,
                temperature,
                maxTokens,
                jsonObjectResponse,
                stage
        );
        return new OpenAiCallResult(result.content(), result.truncated(), result.usage(), result.elapsedMs());
    }

    private void validateApiKey() {
        requireLlmClient();
        llmClient.requireApiKey();
    }

    private void requireLlmClient() {
        if (llmClient == null) {
            throw new OpenAIException("LLM client is not configured.", 500);
        }
    }

    private String activeModel() {
        return llmClient != null ? llmClient.activeModel() : "gpt-5.6-terra";
    }

    private ChatResponse blockedResponse(TenantQuotaExceededException e) {
        ChatResponse blocked = new ChatResponse("Token limit reached for this tenant. Please top up to continue.", false);
        blocked.setLimitExceeded(true);
        blocked.setUsage(e.getUsage());
        blocked.setBlockReason("LIMIT_EXCEEDED");
        blocked.setUpgradeOptions(Arrays.asList("Buy 100 tokens", "Buy 500 tokens", "Buy 5000 tokens"));
        return blocked;
    }

    /** Package-visible for legacy unit tests; prefer {@link LlmChatCompletionsClient#extractUsage}. */
    OpenAIUsage extractUsage(Map<String, Object> response, String modelUsed) {
        LlmChatCompletionsClient parser = llmClient != null ? llmClient : new LlmChatCompletionsClient();
        return parser.extractUsage(response, modelUsed);
    }

    String formatRagContext(List<ChunkItem> chunks) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < chunks.size(); i++) {
            ChunkItem chunk = chunks.get(i);
            float score = chunk.getScore() != null ? chunk.getScore() : 0f;
            String scorePct = String.format(Locale.ROOT, "%.1f%%", score * 100);
            builder.append("### Context");
            if (chunk.getTitle() != null && !chunk.getTitle().isBlank()) {
                builder.append("\nTitle: ").append(chunk.getTitle());
            }
            if (chunk.getSectionPath() != null && !chunk.getSectionPath().isEmpty()) {
                builder.append("\nSection: ").append(String.join(" > ", chunk.getSectionPath()));
            }
            if (chunk.getProgramIds() != null && !chunk.getProgramIds().isEmpty()) {
                builder.append("\nPrograms: ").append(String.join(", ", chunk.getProgramIds()));
            }
            if (chunk.getSource() != null && !chunk.getSource().isBlank()) {
                builder.append("\nSource: ").append(chunk.getSource());
            }
            builder.append("\nRelevance: ").append(scorePct);
            builder.append("\n\n").append(chunk.getChunk() != null ? chunk.getChunk() : "").append("\n\n");
        }
        return builder.toString().trim();
    }

    String buildRagUserPrompt(String context, String question) {
        return buildRagUserPrompt(context, question, null, null);
    }

    String buildRagUserPrompt(
            String context,
            String englishQuestion,
            String originalQuestion,
            String detectedLanguage
    ) {
        if (originalQuestion == null || originalQuestion.isBlank()) {
            return "USER QUESTION:\n" + englishQuestion + "\n\nRETRIEVED DOCUMENTATION:\n" + context;
        }
        return "Original user question:\n" + originalQuestion
                + "\n\nDetected language: " + (detectedLanguage == null ? "" : detectedLanguage)
                + "\n\nEnglish question:\n" + englishQuestion
                + "\n\nRETRIEVED DOCUMENTATION:\n" + context;
    }

    /** Package-visible for unit tests. */
    String ragSystemPrompt() {
        return RAG_SYSTEM_PROMPT;
    }

    /**
     * Null keeps the existing prompt. Any other locale asks for that locale's display language.
     */
    String groundedSystemPrompt(String resolvedLocale) {
        if (resolvedLocale == null || resolvedLocale.isBlank()) {
            return RAG_SYSTEM_PROMPT;
        }
        String language = Locale.forLanguageTag(resolvedLocale.replace('_', '-'))
                .getDisplayLanguage(Locale.ENGLISH);
        if (language == null || language.isBlank()) {
            return RAG_SYSTEM_PROMPT;
        }
        return RAG_SYSTEM_PROMPT
                + "\n\nUse the English question and the retrieved documentation as the grounding source. "
                + "Use the original user question for intent and nuance. "
                + "Do not invent M3 facts from the original question alone. "
                + displayLanguageLine(resolvedLocale, "Write the JSON \"answer\" field in ");
    }

    /** Package-visible for unit tests. */
    String fallbackPrompt(String resolvedLocale) {
        String line = responseLanguageInstruction(resolvedLocale);
        return line.isEmpty() ? systemPromptForFallback() : systemPromptForFallback() + "\n\n" + line;
    }

    /** Package-visible for unit tests. */
    String responseLanguageInstruction(String resolvedLocale) {
        return displayLanguageLine(resolvedLocale, "Write the reply in ");
    }

    /** Package-visible for unit tests. */
    String conversationalLanguageInstruction(String resolvedLocale) {
        return displayLanguageLine(
                resolvedLocale,
                "When type is CONVERSATIONAL or NON_M3, write the JSON \"response\" field in "
        );
    }

    /** Package-visible for unit tests. */
    static String userMessageLanguageInstruction() {
        return "Copy program IDs, record IDs, field names, and MI names exactly. "
                + "Do not replace an ordinary question with a greeting.";
    }

    private static String displayLanguageLine(String resolvedLocale, String prefix) {
        if (resolvedLocale == null || resolvedLocale.isBlank() || prefix == null) {
            return "";
        }
        String language = Locale.forLanguageTag(resolvedLocale.replace('_', '-'))
                .getDisplayLanguage(Locale.ENGLISH);
        if (language == null || language.isBlank()) {
            return "";
        }
        return prefix + language + ". Copy program IDs, record IDs, field names, and MI names exactly.";
    }

    /** Package-visible for unit tests. */
    String rewriteSystemPrompt() {
        return REWRITE_SYSTEM_PROMPT;
    }

    /** Package-visible for unit tests. */
    String rewriteUserPromptTemplate() {
        return REWRITE_USER_PROMPT_TEMPLATE;
    }

    /** Package-visible for unit tests. External/fallback CLEAR prompt from configuration. */
    String assistantSystemPrompt() {
        return systemPromptForFallback();
    }

    /** Package-visible for unit tests. */
    String routerSystemPrompt() {
        return ROUTER_SYSTEM_PROMPT;
    }

    private boolean isValidRole(String role) {
        return "system".equals(role) || "user".equals(role) || "assistant".equals(role);
    }

    private String prepareUserContentForOpenAi(String sanitizedText) {
        if (sanitizedText == null) {
            return null;
        }
        if (!removeAnonymizationPlaceholders) {
            return sanitizedText;
        }
        String withoutTags = sanitizedText
                .replaceAll("<[A-Z_]+>", " ")
                .replaceAll("\\s{2,}", " ")
                .trim();
        return withoutTags.isBlank() ? sanitizedText : withoutTags;
    }

    /**
     * LLM-egress protection. Flag false / null service → return text unchanged (identical path).
     * Live/Lex never calls this helper.
     * Phase 7A: temporary PII→Business order (Decision #20). Uses {@link ProtectionSession}.
     */
    private String protectForLlm(String text, ProtectionPurpose purpose) {
        if (!isBusinessProtectionActive() || text == null) {
            return text;
        }
        ProtectionSession session = ProtectionSession.fromPiiSanitized(text);
        businessInformationProtectionService.protect(
                session,
                ProtectionContext.forPurpose(purpose, true)
        );
        return session.textForLlm();
    }

    private boolean isBusinessProtectionActive() {
        return businessInformationProtectionService != null
                && businessInformationProtectionService.isEnabled();
    }

    private record OpenAiCallResult(String content, boolean truncated, OpenAIUsage usage, long elapsedMs) {
        OpenAiCallResult(String content, boolean truncated, OpenAIUsage usage) {
            this(content, truncated, usage, 0L);
        }
    }
}
