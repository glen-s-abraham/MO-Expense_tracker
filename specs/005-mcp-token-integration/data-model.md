# Data Model: Embedded MCP Layer & Revocable Access Tokens

**Feature**: `005-mcp-token-integration`
**Date**: 2026-12-26

## Entities

### 1. `ApiTokenScope` (Enum)

Granular least-privilege permissions assignable to an `ApiToken`. Destructive and approval actions (`APPROVE`, `REJECT`, `DELETE`) are intentionally absent in v1.

| Constant | Display Label | Permits |
|---|---|---|
| `READ` | Read Metadata & Search | `list_categories`, `list_loans`, `list_payment_modes`, `search_recent_transactions` |
| `EXPENSE_WRITE` | Create & Submit Expenses | `create_expense` (draft or submit for approval) |
| `INCOME_WRITE` | Create & Submit Income / Sales | `create_income` (draft or submit for approval) |
| `CAPITAL_WRITE` | Create & Submit Capital | `create_capital_transaction` (draft or submit for approval) |
| `LOAN_WRITE` | Create & Submit Loans | `create_loan_transaction` (draft or submit for approval) |

### 2. `ApiToken` (`@Entity`, table `api_tokens`)

Represents a revocable, scoped access token for external assistant integration.

| Field | Column | Type | Constraints | Notes |
|---|---|---|---|---|
| `id` | `id` | `Long` | PK, `IDENTITY` | Surrogate key |
| `name` | `name` | `String` | `NOT NULL`, length 100 | User-provided descriptive label (e.g., `"Telegram n8n Bot"`) |
| `tokenPrefix` | `token_prefix` | `String` | `NOT NULL`, length 20 | Safe non-sensitive prefix (first 11 chars, e.g., `mo_a1b2c3d4`) |
| `tokenHash` | `token_hash` | `String` | `NOT NULL`, `UNIQUE`, length 64 | Lowercase hex SHA-256 of the raw secret; plaintext is never persisted |
| `user` | `user_id` | `User` (`@ManyToOne`, `EAGER`) | `NOT NULL`, FK → `users(id)` | Bound user account (creator attribution for entries created via this token) |
| `createdBy` | `created_by_user_id` | `User` (`@ManyToOne`, `EAGER`) | `NOT NULL`, FK → `users(id)` | Authenticated user who minted the token |
| `scopesRaw` | `scopes` | `String` | `NOT NULL`, length 255 | Canonical sorted comma-separated `ApiTokenScope` names |
| `createdAt` | `created_at` | `LocalDateTime` | `NOT NULL` | UTC/server timestamp at creation |
| `expiresAt` | `expires_at` | `LocalDateTime` | nullable | Optional expiration timestamp; `null` means no expiry until revoked |
| `lastUsedAt` | `last_used_at` | `LocalDateTime` | nullable | Updated upon successful MCP authentication |
| `revoked` | `revoked` | `boolean` | `NOT NULL`, default `false` | Immediate revocation flag |
| `revokedAt` | `revoked_at` | `LocalDateTime` | nullable | Timestamp when revoked |

## Relationships

- `ApiToken.user` → `User` (Many-to-One): Every entry created through the MCP layer sets `entry.setUser(apiToken.getUser())`.
- `ApiToken.createdBy` → `User` (Many-to-One): Tracks whether the user minted the token themselves or an Admin issued it for them.
- `DataInitializer.TRUNCATE_ORDER`: `"api_tokens"` placed before `"users"` to maintain FK integrity during dev resets.

## Validation & State Rules

1. **Creation**:
   - `name` must be non-blank, trimmed, max 100 characters.
   - At least one valid `ApiTokenScope` must be selected.
   - If `expiresAt` is provided, it must be in the future.
   - Non-admin creators (`ROLE_MANAGER`, `ROLE_ACCOUNTANT`, `ROLE_SUPERVISOR`) are strictly bound to themselves (`user = loggedInUser`); any attempt to specify another `userId` is rejected.
   - Only `ROLE_ADMIN` may select a different active `userId`.
2. **Lifecycle States**:
   - **Active**: `!revoked && (expiresAt == null || expiresAt.isAfter(now)) && user.isEnabled()`
   - **Expired**: `!revoked && expiresAt != null && !expiresAt.isAfter(now)` (rejected with `401`)
   - **Revoked**: `revoked == true` (terminal state; cannot be un-revoked; rejected immediately with `401`)
3. **Authentication Eligibility**:
   - Bound user must exist, have `enabled == true`, and hold one of `ROLE_MANAGER`, `ROLE_ACCOUNTANT`, `ROLE_SUPERVISOR`, `ROLE_ADMIN`.
