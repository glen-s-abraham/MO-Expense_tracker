package com.mushroom.expense.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mushroom.expense.entity.ApiToken;
import com.mushroom.expense.security.ApiTokenAuthentication;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Embedded MCP Streamable HTTP (JSON-RPC 2.0) endpoint at /mcp.
 * Authenticated exclusively via ApiTokenAuthenticationFilter (Bearer API token).
 */
@RestController
@RequestMapping("/mcp")
public class McpController {

    private static final String DEFAULT_PROTOCOL_VERSION = "2025-03-26";
    private static final Set<String> SUPPORTED_PROTOCOL_VERSIONS = Set.of(
            "2024-11-05",
            "2025-03-26",
            "2025-06-18"
    );

    private final McpToolService mcpToolService;
    private final ObjectMapper objectMapper;

    public McpController(McpToolService mcpToolService, ObjectMapper objectMapper) {
        this.mcpToolService = mcpToolService;
        this.objectMapper = objectMapper;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> handleRpc(
            @RequestBody(required = false) String rawBody,
            Authentication authentication) {

        if (!(authentication instanceof ApiTokenAuthentication tokenAuth)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "unauthorized", "message", "API token authentication required."));
        }

        if (rawBody == null || rawBody.isBlank()) {
            return ResponseEntity.ok(jsonRpcError(null, -32700, "Parse error: empty request body."));
        }

        JsonNode request;
        try {
            request = objectMapper.readTree(rawBody);
        } catch (JsonProcessingException ex) {
            return ResponseEntity.ok(jsonRpcError(null, -32700, "Parse error: invalid JSON."));
        }

        if (!request.isObject()) {
            return ResponseEntity.ok(jsonRpcError(null, -32600, "Invalid Request: expected JSON object."));
        }

        JsonNode idNode = request.get("id");
        boolean isNotification = idNode == null || idNode.isNull();
        Object rpcId = extractId(idNode);

        JsonNode methodNode = request.get("method");
        if (methodNode == null || !methodNode.isTextual()) {
            return ResponseEntity.ok(jsonRpcError(rpcId, -32600, "Invalid Request: missing 'method'."));
        }

        String method = methodNode.asText();
        JsonNode params = request.get("params");
        ApiToken token = tokenAuth.getApiToken();

        if (isNotification && method.startsWith("notifications/")) {
            return ResponseEntity.accepted().build();
        }

        return switch (method) {
            case "initialize" -> ResponseEntity.ok(jsonRpcResult(rpcId, buildInitializeResult(params)));
            case "notifications/initialized" -> ResponseEntity.accepted().build();
            case "ping" -> ResponseEntity.ok(jsonRpcResult(rpcId, Map.of()));
            case "tools/list" -> ResponseEntity.ok(jsonRpcResult(rpcId,
                    Map.of("tools", mcpToolService.listPermittedTools(token))));
            case "tools/call" -> ResponseEntity.ok(handleToolCall(rpcId, token, params));
            default -> ResponseEntity.ok(jsonRpcError(rpcId, -32601, "Method not found: " + method));
        };
    }

    @GetMapping
    public ResponseEntity<Void> handleGet() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).build();
    }

    @DeleteMapping
    public ResponseEntity<Void> handleDelete() {
        return ResponseEntity.noContent().build();
    }

    private Map<String, Object> buildInitializeResult(JsonNode params) {
        String requested = (params != null && params.has("protocolVersion") && params.get("protocolVersion").isTextual())
                ? params.get("protocolVersion").asText()
                : DEFAULT_PROTOCOL_VERSION;
        String negotiated = SUPPORTED_PROTOCOL_VERSIONS.contains(requested) ? requested : DEFAULT_PROTOCOL_VERSION;

        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("tools", Map.of("listChanged", false));

        Map<String, Object> serverInfo = new LinkedHashMap<>();
        serverInfo.put("name", "mo-expense-tracker");
        serverInfo.put("version", "1.0.0");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", negotiated);
        result.put("capabilities", capabilities);
        result.put("serverInfo", serverInfo);
        result.put("instructions",
                "Use list_categories, list_loans, and list_payment_modes first to obtain exact valid IDs. "
                        + "Check search_recent_transactions before creating entries to avoid duplicates. "
                        + "Always confirm or ask the user when amount, payment mode, or category is missing.");
        return result;
    }

    private Map<String, Object> handleToolCall(Object rpcId, ApiToken token, JsonNode params) {
        if (params == null || !params.has("name") || !params.get("name").isTextual()) {
            return jsonRpcError(rpcId, -32602, "Invalid params: 'name' is required.");
        }
        String toolName = params.get("name").asText();
        JsonNode arguments = params.get("arguments");

        try {
            Map<String, Object> payload = mcpToolService.callTool(token, toolName, arguments);
            String jsonText = objectMapper.writeValueAsString(payload);
            Map<String, Object> toolResult = new LinkedHashMap<>();
            toolResult.put("content", List.of(Map.of("type", "text", "text", jsonText)));
            toolResult.put("isError", false);
            return jsonRpcResult(rpcId, toolResult);
        } catch (McpToolException ex) {
            Map<String, Object> toolResult = new LinkedHashMap<>();
            toolResult.put("content", List.of(Map.of("type", "text", "text", ex.getMessage())));
            toolResult.put("isError", true);
            return jsonRpcResult(rpcId, toolResult);
        } catch (JsonProcessingException ex) {
            return jsonRpcError(rpcId, -32603, "Internal error serializing tool output.");
        }
    }

    private Object extractId(JsonNode idNode) {
        if (idNode == null || idNode.isNull()) {
            return null;
        }
        if (idNode.isIntegralNumber()) {
            return idNode.asLong();
        }
        if (idNode.isTextual()) {
            return idNode.asText();
        }
        return idNode.toString();
    }

    private Map<String, Object> jsonRpcResult(Object id, Object result) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("result", result);
        return resp;
    }

    private Map<String, Object> jsonRpcError(Object id, int code, String message) {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("code", code);
        err.put("message", message);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("error", err);
        return resp;
    }
}
