# Contract: Access Token Management UI Routes (`/tokens`)

**Feature**: `005-mcp-token-integration`
**Authentication**: Standard Spring Security session login + CSRF protection
**Authorized Roles**: `ROLE_MANAGER`, `ROLE_ACCOUNTANT`, `ROLE_SUPERVISOR`, `ROLE_ADMIN`

## Routes

| Method | Path | Authorization | Behavior |
|---|---|---|---|
| `GET` | `/tokens` | `MANAGER`, `ACCOUNTANT`, `SUPERVISOR`, `ADMIN` | Renders `tokens/index.html`. Shows create form, optional one-time newly created token banner (from flash attributes), and the logged-in user's tokens. If `ROLE_ADMIN`, also supplies `allTokens` and `users` list for cross-user oversight. |
| `POST` | `/tokens` | `MANAGER`, `ACCOUNTANT`, `SUPERVISOR`, `ADMIN` | Validates label, scopes, optional `expiresOn` date (`YYYY-MM-DD`), and optional `targetUserId` (honored ONLY for `ROLE_ADMIN`; non-admin attempts to pass another `userId` are rejected with `403` or validation error). Generates token, stores SHA-256 hash, puts plaintext secret + ready-to-copy `agy mcp add` snippet in flash attributes, redirects to `redirect:/tokens`. |
| `POST` | `/tokens/{id}/revoke` | Owner or `ADMIN` | Immediately marks token `revoked = true`, `revokedAt = now`. If a non-admin attempts to revoke another user's token ID, rejects with `403 Forbidden` (no state change). Redirects to `redirect:/tokens` with success flash message. |

## UI Guarantees

- Plaintext secret is passed ONLY via `RedirectAttributes.addFlashAttribute("createdTokenSecret", ...)` so refreshing `/tokens` never displays it again.
- Navigation link in `layout.html` uses `sec:authorize="hasAnyRole('MANAGER', 'ACCOUNTANT', 'SUPERVISOR', 'ADMIN')"` (Constitution Architecture Constraint #3).
- All state-changing forms include Thymeleaf CSRF tokens (`th:action`).
