package com.ai.openai_api_service.mcp.client;

import com.ai.openai_api_service.mcp.config.McpClientProperties;
import com.ai.openai_api_service.mcp.exception.McpException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Singleton STDIO MCP client wrapping exactly one Node.js child process for the application instance.
 * Created only when {@code mcp.client.enabled=true}.
 */
public class ThreeFlowMcpClient {

    private static final Logger log = LoggerFactory.getLogger(ThreeFlowMcpClient.class);

    private final McpClientProperties properties;
    private final ObjectMapper objectMapper;

    private final Object lock = new Object();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean processDead = new AtomicBoolean(false);
    private final AtomicInteger generation = new AtomicInteger(0);
    private final AtomicInteger reconnectAttempts = new AtomicInteger(0);

    private static final int MAX_RECONNECT_ATTEMPTS = 2;

    private McpSyncClient syncClient;
    private StdioClientTransport transport;

    public ThreeFlowMcpClient(McpClientProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        connect();
    }

    private void connect() {
        validateConfig();

        String command = properties.getCommand().trim();
        List<String> args = properties.getArgs();

        Path workingDir = resolveWorkingDirectory();

        log.info(
                "Starting MCP STDIO client: command={}, argCount={}, workingDirectory={}, timeout={}",
                command,
                args.size(),
                workingDir,
                properties.getRequestTimeout()
        );

        ServerParameters.Builder paramsBuilder = ServerParameters.builder(command).args(args);
        if (properties.getEnvironment() != null && !properties.getEnvironment().isEmpty()) {
            paramsBuilder.env(properties.getEnvironment());
        }
        ServerParameters serverParameters = paramsBuilder.build();

        JacksonMcpJsonMapper jsonMapper = new JacksonMcpJsonMapper(objectMapper);
        this.transport = workingDir != null
                ? new WorkingDirStdioClientTransport(serverParameters, jsonMapper, workingDir)
                : new StdioClientTransport(serverParameters, jsonMapper);
        this.transport.setStdErrorHandler(line -> {
            if (line != null && !line.isBlank()) {
                log.warn("MCP server stderr: {}", sanitizeLogLine(line));
            }
        });

        this.syncClient = McpClient.sync(transport)
                .requestTimeout(properties.getRequestTimeout())
                .build();

        try {
            syncClient.initialize();
            processDead.set(false);
            log.info("MCP STDIO client initialized successfully (single child process)");
        } catch (Exception e) {
            processDead.set(true);
            safeClose();
            throw new McpException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Failed to initialize MCP client connection",
                    e
            );
        }

        int watcherGeneration = generation.incrementAndGet();
        Thread watcher = new Thread(() -> watchProcessExit(watcherGeneration), "mcp-stdio-exit-watcher");
        watcher.setDaemon(true);
        watcher.start();
    }

    private void watchProcessExit(int watcherGeneration) {
        try {
            StdioClientTransport current = this.transport;
            if (current != null) {
                current.awaitForExit();
            }
            if (!closed.get() && watcherGeneration == generation.get()) {
                processDead.set(true);
                log.warn("MCP STDIO child process exited unexpectedly; next call will attempt a bounded reconnect");
            }
        } catch (Exception e) {
            if (!closed.get() && watcherGeneration == generation.get()) {
                processDead.set(true);
                log.warn("MCP STDIO exit watcher ended: {}", e.toString());
            }
        }
    }

    private void reconnectIfNeeded() {
        if (closed.get()) {
            throw new McpException(HttpStatus.SERVICE_UNAVAILABLE, "MCP client has been shut down");
        }
        if (!processDead.get() && syncClient != null && syncClient.isInitialized()) {
            return;
        }
        int attempt = reconnectAttempts.incrementAndGet();
        if (attempt > MAX_RECONNECT_ATTEMPTS) {
            throw new McpException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MCP child process is no longer running and reconnect attempts are exhausted"
            );
        }
        log.warn("Reconnecting MCP STDIO client attempt={}/{}", attempt, MAX_RECONNECT_ATTEMPTS);
        safeClose();
        processDead.set(false);
        connect();
        reconnectAttempts.set(0);
    }

    private void validateConfig() {
        String transport = properties.getTransport() == null
                ? ""
                : properties.getTransport().trim().toLowerCase(Locale.ROOT);
        if (!"stdio".equals(transport)) {
            throw new McpException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Unsupported MCP transport '" + properties.getTransport() + "'; Phase 1 supports stdio only"
            );
        }
        if (properties.getCommand() == null || properties.getCommand().isBlank()) {
            throw new McpException(HttpStatus.SERVICE_UNAVAILABLE, "mcp.client.command must be set when MCP is enabled");
        }
        if (properties.getArgs() == null || properties.getArgs().isEmpty()) {
            throw new McpException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "mcp.client.args must include the Node.js MCP server entrypoint when MCP is enabled"
            );
        }
        if (properties.getRequestTimeout() == null || properties.getRequestTimeout().isNegative()
                || properties.getRequestTimeout().isZero()) {
            throw new McpException(HttpStatus.SERVICE_UNAVAILABLE, "mcp.client.request-timeout must be a positive duration");
        }
        if (properties.getWorkingDirectory() != null && !properties.getWorkingDirectory().isBlank()) {
            Path dir = Path.of(properties.getWorkingDirectory().trim());
            if (!Files.isDirectory(dir)) {
                throw new McpException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "mcp.client.working-directory does not exist or is not a directory: " + dir
                );
            }
        }
    }

    private Path resolveWorkingDirectory() {
        if (properties.getWorkingDirectory() == null || properties.getWorkingDirectory().isBlank()) {
            return null;
        }
        return Path.of(properties.getWorkingDirectory().trim()).toAbsolutePath().normalize();
    }

    public boolean isReady() {
        synchronized (lock) {
            try {
                reconnectIfNeeded();
            } catch (McpException e) {
                return false;
            }
            return !closed.get() && !processDead.get() && syncClient != null && syncClient.isInitialized();
        }
    }

    /**
     * Lists tools from the connected MCP server. Synchronized — does not spawn additional processes.
     */
    public McpSchema.ListToolsResult listTools() {
        synchronized (lock) {
            ensureAlive();
            try {
                return syncClient.listTools();
            } catch (Exception e) {
                markDeadIfNeeded(e);
                throw new McpException(HttpStatus.BAD_GATEWAY, "MCP tool discovery failed", e);
            }
        }
    }

    /**
     * Invokes a tool on the connected MCP server. Synchronized — does not spawn additional processes.
     */
    public McpSchema.CallToolResult callTool(String toolName, Map<String, Object> arguments) {
        return callTool(toolName, arguments, null);
    }

    /**
     * Invokes a tool with optional MCP {@code _meta} (e.g. per-call Cognito ID token).
     * Meta is not LLM-visible tool arguments.
     */
    public McpSchema.CallToolResult callTool(
            String toolName,
            Map<String, Object> arguments,
            Map<String, Object> meta
    ) {
        synchronized (lock) {
            ensureAlive();
            try {
                McpSchema.CallToolRequest request = McpSchema.CallToolRequest.builder(toolName)
                        .arguments(arguments != null ? arguments : Map.of())
                        .meta(meta)
                        .build();
                return syncClient.callTool(request);
            } catch (Exception e) {
                markDeadIfNeeded(e);
                throw new McpException(HttpStatus.BAD_GATEWAY, "MCP tool execution failed for '" + toolName + "'", e);
            }
        }
    }

    private void ensureAlive() {
        reconnectIfNeeded();
        if (syncClient == null || !syncClient.isInitialized()) {
            throw new McpException(HttpStatus.SERVICE_UNAVAILABLE, "MCP client is not initialized");
        }
    }

    private void markDeadIfNeeded(Exception e) {
        String msg = e.getMessage() != null ? e.getMessage().toLowerCase(Locale.ROOT) : "";
        if (msg.contains("closed") || msg.contains("terminated") || msg.contains("broken pipe")
                || msg.contains("process") || msg.contains("connection")) {
            processDead.set(true);
        }
    }

    @PreDestroy
    public void shutdown() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        log.info("Shutting down MCP STDIO client");
        safeClose();
        log.info("MCP STDIO client disconnected");
    }

    private void safeClose() {
        synchronized (lock) {
            if (syncClient != null) {
                try {
                    syncClient.closeGracefully();
                } catch (Exception e) {
                    log.warn("Error during MCP client closeGracefully: {}", e.toString());
                    try {
                        syncClient.close();
                    } catch (Exception ignored) {
                        // best-effort
                    }
                }
                syncClient = null;
            }
            transport = null;
        }
    }

    private static String sanitizeLogLine(String line) {
        // Avoid echoing potential secrets from server stderr (tokens, passwords).
        String lower = line.toLowerCase(Locale.ROOT);
        if (lower.contains("token") || lower.contains("authorization") || lower.contains("password")
                || lower.contains("secret") || lower.contains("bearer")) {
            return "[redacted stderr line]";
        }
        if (line.length() > 500) {
            return line.substring(0, 500) + "...";
        }
        return line;
    }
}
