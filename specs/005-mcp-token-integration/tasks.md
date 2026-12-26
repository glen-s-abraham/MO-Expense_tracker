# Tasks: Embedded MCP Layer, Revocable Access Tokens & Messaging Workflow

**Input**: Design documents from `/specs/005-mcp-token-integration/`
**Prerequisites**: [plan.md](plan.md), [spec.md](spec.md), [research.md](research.md), [data-model.md](data-model.md), [contracts/mcp-protocol.md](contracts/mcp-protocol.md), [contracts/token-ui-routes.md](contracts/token-ui-routes.md)

**Tests**: Included per project Constitution Principle I (*Test-Driven and Validated*: JUnit + JaCoCo required for all new features).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (`[US1]`–`[US6]`)

---

## Phase 1: Setup & Ignore Hygiene

**Purpose**: Ensure container/git ignore rules protect local secrets and keep build context clean.

- [X] T001 Verify `.gitignore` covers local `.env*` secrets and create/verify `.dockerignore` in repository root so `.env*`, `.git/`, `target/`, and `data/` are excluded from Docker builds

---

## Phase 2: Foundational (Core Token Data Model & Security Plumbing)

**Purpose**: Core `ApiToken` persistence and DataInitializer FK safety that all user stories depend on.

- [X] T002 [P] Create `ApiTokenScope` enum (`READ`, `EXPENSE_WRITE`, `INCOME_WRITE`, `CAPITAL_WRITE`, `LOAN_WRITE`) in `src/main/java/com/mushroom/expense/entity/ApiTokenScope.java`
- [X] T003 Create `ApiToken` JPA entity (`api_tokens` table, SHA-256 hash, prefix, bound `User`, `createdBy`, canonical scopes, timestamps, revocation state) in `src/main/java/com/mushroom/expense/entity/ApiToken.java`
- [X] T004 Create `ApiTokenRepository` with `findByTokenHash`, `findByUserOrderByCreatedAtDesc`, and `findAllByOrderByCreatedAtDesc` in `src/main/java/com/mushroom/expense/repository/ApiTokenRepository.java`
- [X] T005 Update `TRUNCATE_ORDER` to include `"api_tokens"` before `"users"` in `src/main/java/com/mushroom/expense/config/DataInitializer.java`

**Checkpoint**: Database schema compatible with H2 and PostgreSQL; dev reset order safe.

---

## Phase 3: User Story 1 - Generate, Scope, and Revoke Access Tokens in the App UI (Priority: P1) 🎯 MVP

**Goal**: Self-service Access Tokens UI at `/tokens` for `ROLE_MANAGER`, `ROLE_ACCOUNTANT`, `ROLE_SUPERVISOR`, and `ROLE_ADMIN`, with one-time plaintext reveal, strict owner isolation for non-admins, global oversight/revocation for admins, and immediate kill-switch revocation.

**Independent Test**: Log in as `glen-man` (or `manager`), generate a scoped token, verify one-time secret display disappears on reload, confirm non-admin cannot view/revoke another user's token, and confirm Admin can view/revoke any token.

- [X] T006 [US1] Implement `ApiTokenService` (cryptographic token generation `mo_...`, SHA-256 hashing, scope parsing, role/ownership validation, last-used tracking, immediate revocation, SLF4J audit logging) in `src/main/java/com/mushroom/expense/service/ApiTokenService.java`
- [X] T007 [US1] Implement `ApiTokenController` (`GET /tokens`, `POST /tokens`, `POST /tokens/{id}/revoke`) enforcing operational role access and strict owner/admin rules in `src/main/java/com/mushroom/expense/controller/ApiTokenController.java`
- [X] T008 [P] [US1] Create Bootstrap 5 Access Tokens UI template (one-time copy banner + `agy mcp add` snippet, scope checkboxes, expiry picker, admin user selector & oversight table, CSRF-protected revoke buttons) in `src/main/resources/templates/tokens/index.html`
- [X] T009 [US1] Add `API Tokens` navbar link guarded with `sec:authorize="hasAnyRole('MANAGER', 'ACCOUNTANT', 'SUPERVISOR', 'ADMIN')"` in `src/main/resources/templates/layout.html`
- [X] T010 [P] [US1] Write unit tests for `ApiTokenService` (generation uniqueness, hash verification, expiry, revocation, non-admin ownership enforcement, admin cross-user mint/revoke) in `src/test/java/com/mushroom/expense/service/ApiTokenServiceTest.java`

**Checkpoint**: Token UI fully functional and tested independently.

---

## Phase 4: User Story 2 - Discover Reference Data & Check Duplicates via Embedded MCP (Priority: P1)

**Goal**: Isolated Bearer-token security filter chain for `/mcp/**` and Streamable HTTP JSON-RPC 2.0 endpoint supporting `initialize`, `notifications/initialized`, `ping`, `tools/list` (scope-filtered), and read tools (`list_categories`, `list_loans`, `list_payment_modes`, `search_recent_transactions`).

**Independent Test**: Authenticate to `POST /mcp` with a `READ` token; verify `initialize`, `tools/list`, `list_categories`, `list_loans`, `list_payment_modes`, and `search_recent_transactions` return authoritative data and invalid/revoked tokens receive `401 Unauthorized` JSON.

- [X] T011 [P] [US2] Create `ApiTokenAuthentication` principal holding `ApiToken` and bound `User` in `src/main/java/com/mushroom/expense/security/ApiTokenAuthentication.java`
- [X] T012 [P] [US2] Create `ApiTokenAuthenticationFilter` extracting `Authorization: Bearer ...`, authenticating via `ApiTokenService`, updating `lastUsedAt`, and returning JSON `401` on invalid/revoked/expired tokens in `src/main/java/com/mushroom/expense/security/ApiTokenAuthenticationFilter.java`
- [X] T013 [US2] Add `@Order(1)` stateless `mcpSecurityFilterChain` for `/mcp` and `/mcp/**` while keeping existing `@Order(2)` browser `securityFilterChain` untouched in `src/main/java/com/mushroom/expense/config/SecurityConfig.java`
- [X] T014 [P] [US2] Create `McpToolException` for clean MCP `isError=true` domain/validation responses in `src/main/java/com/mushroom/expense/mcp/McpToolException.java`
- [X] T015 [US2] Implement `McpToolService` read/discovery tools (`list_categories`, `list_loans`, `list_payment_modes`, `search_recent_transactions`) with scope-filtered tool schemas and structured SLF4J audit logging in `src/main/java/com/mushroom/expense/mcp/McpToolService.java`
- [X] T016 [US2] Implement `McpController` (`POST /mcp`, `GET /mcp` -> `405`, `DELETE /mcp` -> `204`) handling JSON-RPC 2.0 `initialize`, `notifications/initialized`, `ping`, `tools/list`, and `tools/call` in `src/main/java/com/mushroom/expense/mcp/McpController.java`

**Checkpoint**: Embedded MCP discovery & authentication operational with zero impact on browser auth.

---

## Phase 5: User Story 3 & User Story 4 - Create Entries, Submit for Approval & Attach Receipts via MCP (Priority: P1 / P2)

**Goal**: Implement `create_expense`, `create_income`, `create_capital_transaction`, and `create_loan_transaction` delegating directly to existing domain services, enforcing category/subcategory and loan repayment rules, setting `DRAFT` or `SUBMITTED`, attributing to bound user, and supporting validated Base64 receipt attachments.

**Independent Test**: Call each write tool over `POST /mcp` with `submit=true` (and optional receipt attachment); confirm entries appear in `SUBMITTED` state in the existing approval queue with bound user attribution and stored attachments, and confirm insufficient scopes or invalid fields are rejected cleanly.

- [X] T017 [P] [US4] Implement `InMemoryMultipartFile` with strict MIME/extension allowlist (`jpeg`, `png`, `webp`, `gif`, `pdf`), filename sanitization, and 10 MB size validation in `src/main/java/com/mushroom/expense/mcp/InMemoryMultipartFile.java`
- [X] T018 [US3] Add write tools (`create_expense`, `create_income`, `create_capital_transaction`, `create_loan_transaction`) with scope checks, category/subcategory validation, `Asia/Kolkata` default date, `DRAFT`/`SUBMITTED` transition, optional attachment wiring, and audit logging in `src/main/java/com/mushroom/expense/mcp/McpToolService.java`
- [X] T019 [P] [US3] Write unit tests for `McpToolService` covering tool list filtering, all 4 write tools, scope denials, category/subcategory mismatch errors, loan over-repayment rejection, and receipt attachment validation in `src/test/java/com/mushroom/expense/mcp/McpToolServiceTest.java`

**Checkpoint**: All 8 MCP tools complete and unit-tested.

---

## Phase 6: User Story 5 & User Story 6 - End-to-End Verification, Zero-Regression Check & Workflow Blueprint (Priority: P1)

**Goal**: Prove end-to-end token UI + MCP protocol + existing approval/report parity via Spring Boot MockMvc integration tests, verify zero regressions across the entire suite (`mvn clean verify`), and document the ready-to-import n8n + Telegram + `agy` workflow guide.

- [X] T020 [US6] Write full Spring Boot integration test suite (`McpAndTokenEndToEndIntegrationTest`) verifying `/tokens` UI RBAC (Manager/Accountant/Admin), one-time flash secret, cross-user revocation block, `/mcp` auth/revocation/expiry, all read & write tools (including receipt attachment), entry visibility in existing approvals/services, and existing form-login/CSRF behavior in `src/test/java/com/mushroom/expense/McpAndTokenEndToEndIntegrationTest.java`
- [X] T021 [US5] Document the n8n + Telegram configurable allowlist + `agy` MCP prompt & setup blueprint in `specs/005-mcp-token-integration/n8n-telegram-setup.md` (referencing `.env.telegram.local` without embedding live secrets in tracked files)
- [X] T022 Run `mvn clean verify` to confirm compilation, 100% test pass across existing + new tests, and JaCoCo coverage report
- [X] T023 Verify `git status` confirms `.env.telegram.local` is ignored and all tasks in `specs/005-mcp-token-integration/tasks.md` are marked `[X]`

---

## Dependencies & Execution Order

- **Phase 1** → **Phase 2** (Foundational) → **Phase 3 (US1)** → **Phase 4 (US2)** → **Phase 5 (US3/US4)** → **Phase 6 (US5/US6 + Full Verify)**
- Parallelizable groups:
  - Phase 2: `T002` before `T003`, then `T004` + `T005`
  - Phase 3: `T008` + `T010` parallel with `T007`/`T009`
  - Phase 4: `T011`, `T012`, `T014` in parallel before `T013`, `T015`, `T016`
  - Phase 5: `T017` parallel before `T018`, then `T019`
  - Phase 6: `T020` + `T021` in parallel, then `T022` + `T023`
