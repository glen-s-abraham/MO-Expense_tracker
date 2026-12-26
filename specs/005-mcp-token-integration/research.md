# Research: Embedded MCP Layer & Revocable Access Tokens

**Feature**: `005-mcp-token-integration`
**Date**: 2026-12-26

## 1. MCP Transport & Protocol Integration on Spring Boot 3.2 (Java 21)

- **Decision**: Implement an embedded MCP Streamable HTTP JSON-RPC 2.0 endpoint (`POST /mcp`) directly inside `com.mushroom.expense.mcp` using existing Spring Web + Jackson dependencies, with zero external MCP SDK dependency upgrades.
- **Rationale**:
  - The project runs Spring Boot `3.2.0` on Java `21` (Constitution Constraint #1). Spring AI MCP starters require Spring Boot 3.4+, which would force a risky framework upgrade touching the entire app.
  - `agy mcp add --header "Authorization: Bearer <TOKEN>" <name> http://192.168.1.50:8082/mcp` speaks standard MCP Streamable HTTP (JSON-RPC 2.0 over `POST /mcp` returning `application/json`, `202 Accepted` for notifications, `405` on unsolicited `GET /mcp`).
  - A focused, self-contained `McpController` + `McpToolService` (~400 lines total) gives exact control over per-token scope filtering in both `tools/list` and `tools/call`, structured SLF4J audit logging, and direct in-process invocation of `ExpenseService`, `IncomeService`, `CapitalService`, `LoanService`, and `CategoryService`.
- **Alternatives considered**:
  - *Separate Node/Python MCP container calling new REST endpoints*: Rejected because it adds a second container to deploy/maintain and cannot invoke the Java service layer directly without building a parallel REST API first.
  - *Upgrading to Spring Boot 3.4+ and Spring AI MCP*: Rejected because upgrading the core framework violates the user's "do not touch anything existing" goal and adds unnecessary blast radius.

## 2. Token Generation, Hashing & Storage Strategy

- **Decision**: Generate 32 cryptographically random bytes (`SecureRandom`), format as `mo_<base64url>` (~46 chars), display the plaintext **once** via Spring `RedirectAttributes` flash attribute, store only its hex **SHA-256** hash (`token_hash`, 64 chars, unique index) plus an 11-character display prefix (`mo_xxxxxxxx`), and store scopes as a canonical comma-separated `VARCHAR(255)` column.
- **Rationale**:
  - High-entropy random API tokens (256 bits) do not require slow password hashing like BCrypt; SHA-256 enables indexed O(1) lookup by `token_hash` on every MCP call while remaining irreversible if the database is leaked.
  - Storing scopes in a `VARCHAR(255)` column avoids extra join tables and guarantees 100% identical schema behavior across H2 (dev/test) and PostgreSQL (prod) under `ddl-auto=update` (Constitution Principle V).
  - Never logging raw tokens and displaying plaintext only once prevents accidental leakage in logs, browser history, or database dumps.
- **Alternatives considered**:
  - *BCrypt hashing*: Rejected because BCrypt requires prefix lookup + slow hash comparison on every API call without security benefit for 256-bit random tokens.
  - *JWT stateless tokens*: Rejected because the user explicitly requires **immediate one-click revocation** in the UI; DB-backed revocable opaque tokens revoke instantly with zero blocklist complexity.

## 3. Spring Security Dual FilterChain Isolation

- **Decision**: Define two ordered `SecurityFilterChain` beans in `SecurityConfig`:
  - `@Order(1)` `mcpSecurityFilterChain` matching `/mcp` and `/mcp/**`: stateless sessions, CSRF disabled, custom `ApiTokenAuthenticationFilter` (instantiated inside the `@Bean` method so Spring Boot does not auto-register it on the global servlet filter chain), and JSON `401 Unauthorized` `AuthenticationEntryPoint`.
  - `@Order(2)` `securityFilterChain`: the existing form-login + CSRF chain, completely untouched.
- **Rationale**:
  - Guarantees 100% isolation: existing browser routes retain CSRF protection and session login unchanged; `/mcp` never redirects to `/login` and never creates HTTP sessions.
  - Instantiating `ApiTokenAuthenticationFilter` directly inside `mcpSecurityFilterChain` (rather than annotating it `@Component`) prevents the classic Spring Boot trap where a `OncePerRequestFilter` bean runs twice or runs on non-MCP web routes.
- **Alternatives considered**:
  - *Adding Bearer filter to the existing single filter chain*: Rejected because it risks interfering with CSRF, session handling, or login redirects on existing routes.

## 4. Role-Based Self-Service Token Ownership

- **Decision**: Expose `/tokens` to `ROLE_MANAGER`, `ROLE_ACCOUNTANT`, `ROLE_SUPERVISOR`, and `ROLE_ADMIN`.
  - Non-admin roles (`MANAGER`, `ACCOUNTANT`, `SUPERVISOR`) manage **only their own** personal tokens (`boundUser == loggedInUser`); cross-user listing, minting, or revoking is strictly forbidden.
  - `ROLE_ADMIN` sees their own tokens plus an "All Users' Tokens" oversight table and can revoke any token or mint a token bound to any active user.
- **Rationale**:
  - Matches the production user setup (`glen-man` has `ROLE_ACCOUNTANT`, `liya` has `ROLE_MANAGER`, `glen-sup` has `ROLE_SUPERVISOR`, `admin` has `ROLE_ADMIN`).
  - Eliminates privilege escalation while giving operational/managerial users full self-service and giving Admin an emergency kill switch.

## 5. Receipt Attachments Over MCP

- **Decision**: Support an optional `attachment: { fileName, contentType, base64Data }` argument on write tools (`create_expense`, `create_income`, `create_capital_transaction`, `create_loan_transaction`). Validate allowed MIME types/extensions (`image/jpeg`, `image/png`, `image/webp`, `image/gif`, `application/pdf`), reject path traversal sequences, enforce a 10 MB decoded size cap, wrap in a small `InMemoryMultipartFile` implementing Spring's `MultipartFile`, and pass directly to existing `ExpenseService`/`IncomeService`/`CapitalService`/`LoanService` methods so `FileStorageService` stores them identically to web uploads.
- **Rationale**:
  - Zero modifications to `FileStorageService` or any existing domain service.
  - Telegram photos are typically 50–300 KB, well within JSON payload limits.

## 6. Service-Layer & DataInitializer Compatibility

- **Decision**: Inject existing `CategoryService`, `ExpenseService`, `IncomeService`, `CapitalService`, `LoanService`, and `UserService` directly into `McpToolService`. Add `"api_tokens"` before `"users"` in `DataInitializer.TRUNCATE_ORDER` so `app.seed.force-reset=true` resets cleanly without FK violations.
- **Rationale**:
  - All existing services are pure `@Service @Transactional` beans taking explicit domain objects and `User` instances — zero web coupling.
