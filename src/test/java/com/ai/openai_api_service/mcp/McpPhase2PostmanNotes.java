package com.ai.openai_api_service.mcp;

/**
 * Manual Postman checks for MCP Phase 2 (not an automated test).
 *
 * <h2>Endpoint</h2>
 * <pre>
 * POST http://localhost:8081/mcp/chat
 * Content-Type: application/json
 * Authorization: Bearer &lt;Cognito ID token&gt;
 * </pre>
 *
 * <p>Requires {@code mcp.client.enabled=true}, valid Cognito JWT (same resource-server issuer as other APIs),
 * and a reachable Node STDIO MCP process. Spring propagates the Bearer token as
 * {@code CallToolRequest._meta.cognito_id_token} (and {@code authorization}).
 *
 * <h2>1. Read tool</h2>
 * <pre>
 * {
 *   "message": "List my projects",
 *   "conversationId": null,
 *   "history": [],
 *   "confirmationToken": null
 * }
 * </pre>
 * Expect {@code success=true}, natural-language {@code message}, {@code toolsUsed} may include
 * {@code listTenantProjects} / {@code whoAmI}, {@code confirmationToken=null}, {@code tools=[]}.
 *
 * <h2>2. Write proposal (no execution yet)</h2>
 * <pre>
 * {
 *   "message": "Create a task titled Demo MCP task in project Alpha",
 *   "conversationId": "&lt;from previous response if continuing&gt;",
 *   "history": [
 *     { "role": "user", "content": "List my projects" },
 *     { "role": "assistant", "content": "&lt;prior assistant reply&gt;" }
 *   ],
 *   "confirmationToken": null
 * }
 * </pre>
 * Expect {@code pendingTool} = {@code createTask} or {@code createIncidentTicket},
 * non-null {@code confirmationToken}, and the write tool NOT executed yet.
 *
 * <h2>3. Confirmation (executes once)</h2>
 * <pre>
 * {
 *   "message": "Yes, confirm",
 *   "conversationId": "&lt;same&gt;",
 *   "history": [],
 *   "confirmationToken": "&lt;token from step 2&gt;"
 * }
 * </pre>
 * Expect success summary, {@code toolsUsed} includes the write tool, {@code confirmationToken=null}.
 *
 * <h2>4. Confirmation-token reuse rejection</h2>
 * Repeat step 3 with the same {@code confirmationToken}.
 * Expect HTTP {@code 409} with body like:
 * <pre>
 * { "error": "Invalid, expired, or already-used confirmation token", "status": 409 }
 * </pre>
 *
 * <h2>Disabled gate</h2>
 * With {@code mcp.client.enabled=false}, same POST expects HTTP {@code 503}
 * {@code {"error":"MCP client is disabled","status":503}}.
 *
 * <h2>Live Bedrock tools smoke (no /mcp/chat)</h2>
 * <pre>
 * $env:BEDROCK_API_KEY="..."
 * .\mvnw.cmd -Dtest=BedrockToolsSmokeIT test
 * </pre>
 * Hits {@code bedrock.runtime.url} /
 * {@code global.openai.gpt-5.6-terra} and asserts tools, tool_calls, args, finish_reason, usage.
 */
final class McpPhase2PostmanNotes {
    private McpPhase2PostmanNotes() {
    }
}
