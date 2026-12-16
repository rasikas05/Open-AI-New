package com.ai.openai_api_service.mcp.client;

import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonMapper;

import java.io.File;
import java.nio.file.Path;

/**
 * STDIO transport that sets the Node MCP server working directory so {@code dotenv} can load {@code .env}.
 * Official {@link ServerParameters} has no cwd field; {@link StdioClientTransport#getProcessBuilder()} is protected.
 */
final class WorkingDirStdioClientTransport extends StdioClientTransport {

    private final File workingDirectory;

    WorkingDirStdioClientTransport(ServerParameters params, McpJsonMapper jsonMapper, Path workingDirectory) {
        super(params, jsonMapper);
        this.workingDirectory = workingDirectory != null ? workingDirectory.toFile() : null;
    }

    @Override
    protected ProcessBuilder getProcessBuilder() {
        ProcessBuilder processBuilder = super.getProcessBuilder();
        if (workingDirectory != null) {
            processBuilder.directory(workingDirectory);
        }
        return processBuilder;
    }
}
