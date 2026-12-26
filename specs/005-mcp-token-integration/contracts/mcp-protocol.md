# Contract: Embedded MCP Streamable HTTP Endpoint (`/mcp`)

**Feature**: `005-mcp-token-integration`
**Transport**: MCP Streamable HTTP (JSON-RPC 2.0 over HTTP `POST /mcp`)
**Authentication**: `Authorization: Bearer mo_<secret>` (required on all `/mcp` requests)

## HTTP Behavior

- `POST /mcp` (`Content-Type: application/json`): Processes JSON-RPC 2.0 request/notification.
  - Missing/invalid/expired/revoked token → `401 Unauthorized` with JSON body `{"error":"unauthorized","message":"..."}` (never redirects to `/login`).
  - JSON-RPC request (has `id`) → `200 OK`, `Content-Type: application/json`.
  - JSON-RPC notification (no `id`, e.g. `notifications/initialized`) → `202 Accepted`, empty body.
  - Malformed JSON → `200 OK` with JSON-RPC error `-32700` (Parse error).
- `GET /mcp` → `405 Method Not Allowed` (no unsolicited server SSE stream).
- `DELETE /mcp` → `204 No Content` (stateless cleanup).

## JSON-RPC Methods

| Method | Required Scope | Behavior |
|---|---|---|
| `initialize` | Any valid token | Returns `protocolVersion` (echoes client version if in `2024-11-05`, `2025-03-26`, `2025-06-18`, else `2025-03-26`), `capabilities: { tools: { listChanged: false } }`, `serverInfo: { name: "mo-expense-tracker", version: "1.0.0" }`. |
| `notifications/initialized` | Any valid token | Acknowledged with HTTP `202 Accepted`. |
| `ping` | Any valid token | Returns `{}`. |
| `tools/list` | Any valid token | Returns `{ tools: [...] }` containing **only** the tools allowed by the authenticated token's granted scopes. |
| `tools/call` | Tool-specific scope | Executes named tool via existing domain services; returns `{ content: [{ type: "text", text: "<json>" }], isError: false }` on success, or `{ content: [{ type: "text", text: "<error>" }], isError: true }` on business validation / permission error. |

## Tool Contracts

### 1. `list_categories` (Scope: `READ`)
- **Input**: `{ "type": "EXPENSE" | "INCOME" (optional; omits to return both) }`
- **Output**: `{ "categories": [{ "id": 1, "name": "Raw Materials", "type": "EXPENSE", "subCategories": [{ "id": 10, "name": "Seeds / Spores" }] }] }`

### 2. `list_loans` (Scope: `READ`)
- **Input**: `{}`
- **Output**: `{ "loans": [{ "id": 1, "loanName": "...", "lenderName": "...", "status": "ACTIVE", "totalBorrowed": 50000, "totalRepaid": 10000, "outstandingBalance": 40000, "repaymentProgressPercent": 20 }] }`

### 3. `list_payment_modes` (Scope: `READ`)
- **Input**: `{}`
- **Output**: `{ "paymentModes": ["CASH", "UPI", "BANK_TRANSFER", "CARD", "OTHERS"] }`

### 4. `search_recent_transactions` (Scope: `READ`)
- **Input**: `{ "type": "ALL" | "EXPENSE" | "INCOME" | "CAPITAL" | "LOAN" (default "ALL"), "status": "ALL" | "DRAFT" | "SUBMITTED" | "QUERIES_RAISED" | "APPROVED" | "REJECTED" (default "ALL"), "keyword": string (optional), "startDate": "YYYY-MM-DD" (optional), "endDate": "YYYY-MM-DD" (optional), "limit": integer (default 10, max 50) }`
- **Output**: `{ "transactions": [{ "type": "EXPENSE", "id": 42, "date": "2026-12-26", "amount": 850.0, "status": "SUBMITTED", "paymentMode": "CASH", "description": "...", "category": "...", "subCategory": "...", "createdBy": "glen-man" }] }`
- **Visibility**: Strictly scoped to transactions created by the token's bound user only, capped at `limit` total entries sorted by date desc, id desc.

### 5. `create_expense` (Scope: `EXPENSE_WRITE`)
- **Input**:
  - `description` (string, required)
  - `amount` (number > 0, required)
  - `paymentMode` (`CASH|UPI|BANK_TRANSFER|CARD|OTHERS`, required)
  - `categoryId` (integer, required — must exist and have type `EXPENSE`)
  - `subCategoryId` (integer, required — must exist and belong to `categoryId`)
  - `date` (`YYYY-MM-DD`, optional — defaults to today in `Asia/Kolkata`)
  - `taxPercentage` (number >= 0, optional — default `0.0`)
  - `batchId` (string, optional)
  - `submit` (boolean, optional — default `true`; when `true` sets `SUBMITTED`, when `false` leaves `DRAFT`)
  - `attachment` (object, optional): `{ "fileName": string, "contentType": string, "base64Data": string }`
- **Output**: `{ "id": 101, "type": "EXPENSE", "status": "SUBMITTED", "date": "2026-12-26", "amount": 850.0, "paymentMode": "CASH", "category": "...", "subCategory": "...", "description": "...", "createdBy": "glen-man", "attachmentCount": 0, "viewPath": "/expense/view/101" }`

### 6. `create_income` (Scope: `INCOME_WRITE`)
- **Input**: Same as `create_expense`, except `categoryId` must have type `INCOME`, and `subCategoryId` is optional (if provided, must belong to `categoryId`).
- **Output**: Same shape with `"type": "INCOME"` and `"viewPath": "/income/view/{id}"`.

### 7. `create_capital_transaction` (Scope: `CAPITAL_WRITE`)
- **Input**:
  - `type` (`INTRODUCED|DRAWINGS`, required)
  - `ownerName` (string, required)
  - `description` (string, required)
  - `amount` (number > 0, required)
  - `paymentMode` (`CASH|UPI|BANK_TRANSFER|CARD|OTHERS`, required)
  - `date` (`YYYY-MM-DD`, optional — defaults to today in `Asia/Kolkata`)
  - `batchId` (string, optional)
  - `submit` (boolean, optional — default `true`)
  - `attachment` (object, optional)
- **Output**: `{ "id": 15, "type": "CAPITAL", "capitalType": "INTRODUCED", "ownerName": "...", "status": "SUBMITTED", ..., "viewPath": "/capital/view/15" }`

### 8. `create_loan_transaction` (Scope: `LOAN_WRITE`)
- **Input**:
  - `type` (`BORROWED|REPAYMENT`, required)
  - `loanId` (integer, optional if `newLoanName` provided)
  - `newLoanName` (string, optional — creates/gets loan facility if `loanId` omitted)
  - `newLenderName` (string, optional — used with `newLoanName`)
  - `description` (string, required)
  - `amount` (number > 0, required — repayments validated against outstanding principal)
  - `paymentMode` (`CASH|UPI|BANK_TRANSFER|CARD|OTHERS`, required)
  - `date` (`YYYY-MM-DD`, optional — defaults to today in `Asia/Kolkata`)
  - `batchId` (string, optional)
  - `submit` (boolean, optional — default `true`)
  - `attachment` (object, optional)
- **Output**: `{ "id": 22, "type": "LOAN", "loanTransactionType": "BORROWED", "loanId": 3, "loanName": "...", "outstandingBalance": 50000.0, "status": "SUBMITTED", ..., "viewPath": "/loans/view/22" }`

### 9. `delete_submitted_transaction` (Scope: `DELETE_SUBMITTED` — Opt-in)
- **Input**: `{ "type": "EXPENSE" | "INCOME" | "CAPITAL" | "LOAN", "id": integer }`
- **Guardrails**:
  - Deletes ONLY if the transaction was created by the token's bound user AND its current status is strictly `SUBMITTED`.
  - Rejects `APPROVED`, `DRAFT`, `REJECTED`, `QUERIES_RAISED`, and any transaction created by another user.
- **Output**: `{ "deleted": true, "type": "EXPENSE", "id": 101, "previousStatus": "SUBMITTED", "date": "2026-12-26", "amount": 850.0, "description": "..." }`
