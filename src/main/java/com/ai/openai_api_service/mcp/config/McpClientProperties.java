package com.ai.openai_api_service.mcp.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Configuration for the standalone MCP client (Phase 1 STDIO).
 * Disabled by default — no Node.js process is started when {@code enabled=false}.
 */
@ConfigurationProperties(prefix = "mcp.client")
public class McpClientProperties {

    private boolean enabled = false;

    /** Transport type. Phase 1 supports {@code stdio} only. */
    private String transport = "stdio";

    private String command = "node";

    private List<String> args = new ArrayList<>();

    private Duration requestTimeout = Duration.ofSeconds(30);

    /**
     * Working directory for the STDIO child process (Node MCP project root).
     * Required so the Node server can load its local {@code .env} (API hosts and 3TFlow M2M).
     */
    private String workingDirectory;

    /** Optional environment variables passed to the Node child process. */
    private Map<String, String> environment = new HashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getTransport() {
        return transport;
    }

    public void setTransport(String transport) {
        this.transport = transport;
    }

    public String getCommand() {
        return command;
    }

    public void setCommand(String command) {
        this.command = command;
    }

    public List<String> getArgs() {
        return args;
    }

    public void setArgs(List<String> args) {
        this.args = args != null ? args : new ArrayList<>();
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public String getWorkingDirectory() {
        return workingDirectory;
    }

    public void setWorkingDirectory(String workingDirectory) {
        this.workingDirectory = workingDirectory;
    }

    public Map<String, String> getEnvironment() {
        return environment;
    }

    public void setEnvironment(Map<String, String> environment) {
        this.environment = environment != null ? environment : new HashMap<>();
    }
}
