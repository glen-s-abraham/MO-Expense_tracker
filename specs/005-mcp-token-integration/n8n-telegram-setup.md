# n8n + Telegram + `agy` MCP Workflow Blueprint

**Feature**: `005-mcp-token-integration`
**Secrets location (local, gitignored)**: `.env.telegram.local` (contains `TELEGRAM_BOT_TOKEN` and `TELEGRAM_ALLOWED_USER_IDS`)

---

## 1. Configure `agy` on the n8n / Compute Host (`192.168.1.200`)

1. Log in to the Expense Tracker (`http://192.168.1.50:8082`) as your operational account (e.g., `glen-man`).
2. Open **API Tokens** (`/tokens`), create a token labeled `Telegram n8n Bot` with desired scopes (`READ`, `EXPENSE_WRITE`, `INCOME_WRITE`, `CAPITAL_WRITE`, `LOAN_WRITE`), and copy the one-time token (`mo_...`).
3. Register the embedded MCP server in `agy` on `192.168.1.200`:

```bash
agy mcp add --header "Authorization: Bearer mo_YOUR_TOKEN_HERE" mo-expense http://192.168.1.50:8082/mcp
agy mcp list
```

---

## 2. n8n Workflow Node Structure

```text
[Telegram Trigger (message)]
        │
        ▼
[Config (Set / Edit Fields)]  <-- allowed_user_ids = "6842170200" (edit anytime to add/remove IDs)
        │
        ▼
[IF: Sender Allowed?]
   ├── false ──► (Stop / Silent ignore)
   └── true  ──► [Optional: Download Telegram Photo if message.photo exists]
                        │
                        ▼
                 [agy Node (MCP enabled: mo-expense)]
                        │
                        ▼
                 [Telegram: Send Message Reply]
```

### Gatekeeper `IF` Expression

```js
{{ $json.allowed_user_ids.split(',').map(s => s.trim()).filter(Boolean).includes(String($('Telegram Trigger').item.json.message?.from?.id)) }}
```

- To add a team member later: append their numeric Telegram `from.id` in the `Config` node (e.g. `6842170200,123456789`) and save — takes effect on the very next message with zero app restarts.
- To remove someone: delete their ID from `allowed_user_ids` and save.

---

## 3. Recommended System Prompt for the `agy` n8n Node

```text
You are the accounting intake assistant for Marias Organics (MO-Expense_tracker).
You have access to the `mo-expense` MCP tools.

Rules:
1. Always call `list_categories` (and `list_loans` when loan-related) to obtain exact valid IDs. Never invent categoryId, subCategoryId, or loanId.
2. Before creating a new entry, call `search_recent_transactions` to check whether a very similar entry (same date and amount) already exists. If a likely duplicate is found, ask the user to confirm before creating a second record.
3. Never guess missing critical fields (amount, paymentMode, or unclear pillar/category). Ask one concise clarifying question on Telegram instead.
4. Default `submit` to `true` so valid entries enter the human approval queue (`SUBMITTED`). Never claim an entry is approved—state clearly that it is submitted for approval.
5. After creating an entry, reply with a concise Telegram summary:
   - Entry Type & ID
   - Date & Amount (₹)
   - Category / Subcategory (or Loan / Owner)
   - Payment Mode & Status (`SUBMITTED`)
   - Link: http://192.168.1.50:8082<viewPath>
```
