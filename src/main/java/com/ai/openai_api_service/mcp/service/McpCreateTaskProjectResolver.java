package com.ai.openai_api_service.mcp.service;

import com.ai.openai_api_service.mcp.exception.McpException;
import com.ai.openai_api_service.mcp.security.McpCallerIdentity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Resolves createTask projectName → projectId using listTenantProjects for the
 * authenticated caller. Confirmation UI shows the name; pending args store the ID.
 */
@Service
public class McpCreateTaskProjectResolver {

    public static final String LIST_TOOL = "listTenantProjects";

    private final McpToolExecutionService toolExecutionService;
    private final ObjectMapper objectMapper;

    public McpCreateTaskProjectResolver(
            McpToolExecutionService toolExecutionService,
            ObjectMapper objectMapper
    ) {
        this.toolExecutionService = toolExecutionService;
        this.objectMapper = objectMapper;
    }

    /**
     * Enrich createTask args: keep projectName for display, set projectId from tenant list.
     * Does not invent projects — only matches against listTenantProjects.
     */
    public Map<String, Object> resolveForPending(Map<String, Object> args, McpCallerIdentity identity) {
        Map<String, Object> enriched = new LinkedHashMap<>(args != null ? args : Map.of());
        String ref = firstNonBlank(
                stringVal(enriched.get("projectName")),
                stringVal(enriched.get("projectId"))
        );
        if (ref == null) {
            throw new McpException(
                    HttpStatus.BAD_REQUEST,
                    "createTask requires projectName from listTenantProjects. Ask the user to select a project by name."
            );
        }

        List<ProjectRow> projects = loadTenantProjects(identity);
        ProjectRow matched = matchProject(ref, projects);

        enriched.put("projectName", matched.projectName());
        enriched.put("projectId", matched.projectId());
        return enriched;
    }

    public String displayProjectName(Map<String, Object> args) {
        if (args == null) {
            return null;
        }
        String name = stringVal(args.get("projectName"));
        return name != null ? name : stringVal(args.get("projectId"));
    }

    private List<ProjectRow> loadTenantProjects(McpCallerIdentity identity) {
        McpSchema.CallToolResult result = toolExecutionService.execute(LIST_TOOL, Map.of(), identity);
        if (Boolean.TRUE.equals(result.isError())) {
            throw new McpException(
                    HttpStatus.BAD_GATEWAY,
                    "listTenantProjects failed; cannot resolve project for confirmation"
            );
        }
        String text = toolExecutionService.resultToText(result);
        try {
            JsonNode root = objectMapper.readTree(text);
            // Tool may wrap JSON in markdown or return raw JSON; try parse as object first.
            if (!root.isObject() || !root.has("projects")) {
                // resultToText might include non-JSON prefix — extract first JSON object
                int start = text.indexOf('{');
                int end = text.lastIndexOf('}');
                if (start >= 0 && end > start) {
                    root = objectMapper.readTree(text.substring(start, end + 1));
                }
            }
            JsonNode projectsNode = root.get("projects");
            if (projectsNode == null || !projectsNode.isArray()) {
                throw new McpException(HttpStatus.BAD_GATEWAY, "listTenantProjects returned no projects array");
            }
            List<ProjectRow> rows = new ArrayList<>();
            for (JsonNode p : projectsNode) {
                String id = textOrNull(p.get("projectId"));
                String name = textOrNull(p.get("projectName"));
                if (id != null && name != null) {
                    rows.add(new ProjectRow(id, name));
                }
            }
            if (rows.isEmpty()) {
                throw new McpException(HttpStatus.BAD_GATEWAY, "listTenantProjects returned an empty project list");
            }
            return rows;
        } catch (McpException e) {
            throw e;
        } catch (Exception e) {
            throw new McpException(HttpStatus.BAD_GATEWAY, "Failed to parse listTenantProjects response", e);
        }
    }

    private ProjectRow matchProject(String ref, List<ProjectRow> projects) {
        String normalized = ref.trim().toLowerCase(Locale.ROOT);
        List<ProjectRow> byName = projects.stream()
                .filter(p -> p.projectName().trim().toLowerCase(Locale.ROOT).equals(normalized))
                .toList();
        if (byName.size() == 1) {
            return byName.get(0);
        }
        if (byName.size() > 1) {
            throw new McpException(
                    HttpStatus.BAD_REQUEST,
                    "Project name \"" + ref + "\" is ambiguous. Ask the user to select one of: "
                            + String.join(", ", byName.stream().map(ProjectRow::projectName).toList())
            );
        }
        List<ProjectRow> byId = projects.stream()
                .filter(p -> p.projectId().equals(ref.trim()))
                .toList();
        if (byId.size() == 1) {
            return byId.get(0);
        }
        if (ref.trim().matches("(?i)^[a-f0-9]{24}$")) {
            throw new McpException(
                    HttpStatus.BAD_REQUEST,
                    "Project ID does not belong to the authenticated tenant. Ask the user to select a project name from listTenantProjects."
            );
        }
        throw new McpException(
                HttpStatus.BAD_REQUEST,
                "Unknown project \"" + ref + "\". Ask the user to select one of: "
                        + String.join(", ", projects.stream().map(ProjectRow::projectName).toList())
        );
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        if (b != null && !b.isBlank()) {
            return b;
        }
        return null;
    }

    private static String stringVal(Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        String s = node.asText();
        return s != null && !s.isBlank() ? s.trim() : null;
    }

    record ProjectRow(String projectId, String projectName) {
    }
}
