# Implementation Plan: Embedded MCP Layer, Revocable Access Tokens & Messaging Workflow

**Branch**: `005-mcp-token-integration` | **Date**: 2026-12-26 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/005-mcp-token-integration/spec.md`

## Summary

Add an isolated, token-protected Model Context Protocol (MCP) Streamable HTTP layer (`POST /mcp`) and a self-service revocable Access Tokens UI (`/tokens`) directly inside the Spring Boot Expense Tracker application. The MCP layer delegates all read and write operations directly to existing domain services (`CategoryService`, `ExpenseService`, `IncomeService`, `CapitalService`, `LoanService`) with strict least-privilege scope enforcement, user attribution, optional receipt attachments, and structured SLF4J audit logging, while leaving all existing browser workflows and security protections untouched.

## Technical Context

**Language/Version**: Java 21 (Spring Boot 3.2.0)
**Primary Dependencies**: Spring Web, Spring Security, Spring Data JPA, Thymeleaf + `thymeleaf-extras-springsecurity6`, Jackson (all already in `pom.xml` — zero new dependencies)
**Storage**: PostgreSQL 16 (production, `ddl-auto=update`) and H2 (dev/test, `ddl-auto=create-drop`), new `api_tokens` table
**Testing**: JUnit 5, Spring Boot Test + MockMvc + Spring Security Test, JaCoCo coverage (`mvn clean verify`)
**Target Platform**: Linux server (`192.168.1.50:8082`, Docker / Spring Boot jar) consumed by `agy` CLI + n8n Telegram workflow
**Project Type**: Server-rendered Spring Boot web application with embedded JSON-RPC 2.0 MCP HTTP endpoint
**Performance Goals**: Sub-second token authentication and MCP tool execution; end-to-end Telegram-to-submission under 20s
**Constraints**: Zero regressions on existing controllers/templates/tests; H2 + PostgreSQL schema parity; no raw token logging; no bot self-approval/deletion in v1
**Scale/Scope**: Small farm accounting team (5–20 users, tens of tokens, hundreds of monthly entries)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **I. Test-Driven and Validated**: PASS — Unit tests for `ApiTokenService`, `McpToolService`, `Base64AttachmentValidator`, plus full Spring MockMvc integration tests for `/tokens` RBAC/ownership and `/mcp` JSON-RPC auth, scope enforcement, revocation, validation, and all 4 pillars. Verified with `mvn clean verify`.
- **II. Secure by Default**: PASS — Separate `@Order(1)` `SecurityFilterChain` for `/mcp/**` requiring valid active Bearer token; `/tokens/**` requires authenticated operational/managerial role (`MANAGER`, `ACCOUNTANT`, `SUPERVISOR`, `ADMIN`) with strict owner checks for non-admins; scopes default to least privilege and exclude approve/reject/delete.
- **III. Separation of Concerns**: PASS — Classic layered architecture preserved: `ApiTokenController` / `McpController` (controllers) → `ApiTokenService` / `McpToolService` (services, delegating to existing domain services) → `ApiTokenRepository` (repository) → `ApiToken` (pure JPA entity).
- **IV. Observability and Debuggability**: PASS — Structured SLF4J audit logging on token creation, token revocation, MCP authentication failures, scope denials, validation errors, and successful tool calls (with token prefix, bound username, tool name, outcome, record ID; never raw token secret).
- **V. Relational Data Integrity**: PASS — Standard JPA annotations on `ApiToken` (`api_tokens` table) compatible with both H2 and PostgreSQL; `"api_tokens"` added before `"users"` in `DataInitializer.TRUNCATE_ORDER` for clean dev resets.
- **Architecture Constraints**: PASS — Java 21, Spring Boot 3.2.0, Thymeleaf with `thymeleaf-extras-springsecurity6` (`sec:authorize`), no SPA frameworks.

## Project Structure

### Documentation (this feature)

```text
specs/005-mcp-token-integration/
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/
│   ├── mcp-protocol.md
│   └── token-ui-routes.md
├── checklists/
│   └── requirements.md
└── tasks.md
```

### Source Code (repository root)

```text
src/main/java/com/mushroom/expense/
├── config/
│   ├── DataInitializer.java                  # Minimal update: add "api_tokens" before "users" in TRUNCATE_ORDER
│   └── SecurityConfig.java                   # Minimal update: add @Order(1) SecurityFilterChain for /mcp/**
├── entity/
│   ├── ApiToken.java                         # NEW: revocable hashed token entity
│   └── ApiTokenScope.java                    # NEW: enum of granular least-privilege scopes
├── repository/
│   └── ApiTokenRepository.java               # NEW: JPA repository for ApiToken
├── service/
│   └── ApiTokenService.java                  # NEW: token generation, hashing, validation, scoping, revocation
├── security/
│   ├── ApiTokenAuthentication.java           # NEW: Security Authentication principal wrapping ApiToken + User
│   └── ApiTokenAuthenticationFilter.java     # NEW: Bearer token filter for /mcp/** only
├── controller/
│   └── ApiTokenController.java               # NEW: self-service & admin UI controller at /tokens
└── mcp/
    ├── McpController.java                    # NEW: Streamable HTTP JSON-RPC 2.0 endpoint at /mcp
    ├── McpToolService.java                   # NEW: MCP tool schemas, scope checks, service-layer delegation
    ├── McpToolException.java                 # NEW: domain/validation error surfaced cleanly as MCP isError=true
    └── InMemoryMultipartFile.java            # NEW: validated Base64-to-MultipartFile bridge for receipt uploads

src/main/resources/templates/
├── layout.html                               # Minimal update: add "API Tokens" nav link for operational roles
└── tokens/
    └── index.html                            # NEW: Bootstrap 5 Access Tokens UI (one-time copy + agy snippet + revoke)

src/test/java/com/mushroom/expense/
├── service/
│   └── ApiTokenServiceTest.java              # NEW: unit tests for generation, hashing, expiry, revocation, RBAC
├── mcp/
│   └── McpToolServiceTest.java               # NEW: unit tests for scopes, validations, attachments, all 4 pillars
└── McpAndTokenEndToEndIntegrationTest.java   # NEW: full MockMvc integration tests for /tokens and /mcp + existing UI parity
```

**Structure Decision**: Purely additive packages/classes aligned with the existing `com.mushroom.expense` Spring Boot layout. Only 3 existing files receive minimal, surgical edits (`SecurityConfig.java`, `DataInitializer.java`, `layout.html`).

## Complexity Tracking

No constitution violations or architectural exceptions. Zero new Maven dependencies introduced.
