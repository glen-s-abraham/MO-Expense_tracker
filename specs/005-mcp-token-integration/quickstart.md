# Quickstart Validation Guide: Embedded MCP Layer & Revocable Access Tokens

**Feature**: `005-mcp-token-integration`

## Prerequisites

- Java 21 and Maven installed
- Local or test run of `MO-Expense_tracker` (port `8082`)
- Optional for end-to-end agent test: `agy` CLI installed

## 1. Run Automated Verification Suite

```bash
mvn clean verify
```

Expected: All existing and new unit + integration tests pass with zero failures and JaCoCo report generated.

## 2. Generate a Scoped Token in the Web UI

1. Start the app locally (`mvn spring-boot:run`) or deploy to `192.168.1.50:8082`.
2. Log in as `glen-man` (or `manager` / `admin`).
3. Click **API Tokens** in the top navigation bar (`/tokens`).
4. Enter label `Telegram n8n Bot`, keep desired scopes checked (`READ`, `EXPENSE_WRITE`, `INCOME_WRITE`, `CAPITAL_WRITE`, `LOAN_WRITE`), and click **Generate Token**.
5. Copy the one-time token (`mo_...`) displayed in the confirmation banner.
6. Refresh the page and verify the raw token is no longer shown (only its prefix `mo_...` and metadata).

## 3. Configure `agy` to Use the Embedded MCP Server

```bash
agy mcp add --header "Authorization: Bearer mo_YOUR_TOKEN_HERE" mo-expense http://192.168.1.50:8082/mcp
agy mcp list
```

## 4. Validate MCP Calls Directly (Optional Smoke Test)

```bash
# 1. Initialize
curl -s -X POST http://localhost:8082/mcp \
  -H "Authorization: Bearer mo_YOUR_TOKEN_HERE" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"curl","version":"1.0"}}}'

# 2. List permitted tools
curl -s -X POST http://localhost:8082/mcp \
  -H "Authorization: Bearer mo_YOUR_TOKEN_HERE" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}'

# 3. Call list_categories
curl -s -X POST http://localhost:8082/mcp \
  -H "Authorization: Bearer mo_YOUR_TOKEN_HERE" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_categories","arguments":{"type":"EXPENSE"}}}'
```

Expected: `200 OK` JSON-RPC responses listing categories matching the web UI.

## 5. Verify Immediate Revocation

1. Click **Revoke** on the token in `/tokens`.
2. Re-run any `curl` command above.
3. Expected: Immediate `401 Unauthorized` JSON response; zero data returned.
