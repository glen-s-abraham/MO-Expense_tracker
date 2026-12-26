# Feature Specification: Embedded MCP Layer, Revocable Access Tokens & Messaging Workflow

**Feature Branch**: `[005-mcp-token-integration]`

**Created**: 2026-12-26

**Status**: Draft

**Input**: User description: "Integrate an AI assistant (agy) with Telegram and n8n so messages describing sales orders, expenses, capital, or loan entries are processed and submitted for approval on the Expense Tracker server. Use an embedded MCP layer inside the Expense Tracker protected by revocable, scoped access tokens generated from a dedicated section of the app UI, reusing the existing service layer without disrupting existing workflows. Include a workflow-level configurable allowlist of Telegram sender IDs that can be updated to add or remove permitted users."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Generate, Scope, and Revoke Access Tokens in the App UI (Priority: P1)

An authorized operational user (Manager, Accountant, Supervisor, or Administrator) opens a dedicated Access Tokens section in the Expense Tracker web application to create a personal access token for an external assistant integration. The user gives the token a descriptive label, selects the permitted capabilities (for example: read metadata, create/submit expenses, create/submit income/sales, create/submit capital, create/submit loans), and optionally sets an expiration date. For non-administrator users, the token is automatically bound to their own account so every entry created through it is attributed to them and they cannot mint tokens on behalf of other users. Administrators can additionally view and revoke any user's tokens (or generate a token bound to a specific user account). Upon creation, the full token secret is displayed exactly once so the user can copy it into the assistant configuration. Afterward, only a short non-sensitive prefix, label, bound user, granted permissions, last-used timestamp, and active/revoked status are shown. At any time, the token owner (or an administrator) can revoke a token with a single action and immediately block all further access using that token.

**Why this priority**: Security, personal attribution, and revocability are non-negotiable prerequisites before exposing any automated write path to financial records.

**Independent Test**: Log in as a Manager/Accountant user (e.g., `glen-man`), generate a personal token scoped to read + expense entry, verify the secret is displayed once and never shown again on page reload, confirm an external call succeeds and attributes the entry to that user, click Revoke, and verify the next call with the same token is immediately rejected. Confirm the user cannot see or revoke another user's tokens, while an Admin can oversee and revoke any token.

**Acceptance Scenarios**:

1. **Given** an authenticated Manager, Accountant, Supervisor, or Admin on the Access Tokens page, **When** they create a token with a label and selected scopes, **Then** the system generates a unique secret bound to their user account (or a chosen user account if Admin), displays it once with a copy warning, and lists the token with its prefix, scopes, bound user, and active status.
2. **Given** a previously created token, **When** the user refreshes or revisits the Access Tokens page, **Then** the full secret is no longer retrievable and only the safe prefix and metadata are shown.
3. **Given** an active token, **When** its owner or an administrator revokes it, **Then** its status changes to Revoked immediately and any subsequent integration request using that token is denied.
4. **Given** a non-administrator user (Manager, Accountant, or Supervisor), **When** they view the Access Tokens page or attempt to revoke a token ID belonging to another user, **Then** they only see their own tokens and any cross-user creation or revocation attempt is denied.

---

### User Story 2 - Discover Reference Data and Check Duplicates via the Assistant Interface (Priority: P1)

An external AI assistant authenticated with a valid token holding read permission queries the Expense Tracker to retrieve the authoritative list of Expense categories and subcategories, Income (sales) categories and subcategories, active Loan facilities with outstanding balances, accepted payment modes, and recent transactions matching a date range or keyword. This ensures the assistant always maps natural-language messages to valid records and can spot potential duplicate entries before creating new ones.

**Why this priority**: Without live metadata lookup and recent-entry search, natural-language entries would guess invalid categories or create accidental duplicates.

**Independent Test**: Authenticate with a read-scoped token, invoke the metadata and recent-transaction lookup capabilities, and verify the returned categories, subcategories, loan summaries, and recent records match what is visible in the web UI.

**Acceptance Scenarios**:

1. **Given** a valid token with read permission, **When** the assistant requests categories for Expenses or Income, **Then** it receives the exact active categories and their nested subcategories with identifiers.
2. **Given** a valid token with read permission, **When** the assistant requests loan facilities, **Then** it receives all existing facilities along with lender name, status, and current outstanding principal balance.
3. **Given** a valid token with read permission, **When** the assistant searches recent transactions by keyword, date range, or type, **Then** it receives matching entries with ID, date, amount, status, and description.
4. **Given** an invalid, expired, or revoked token, **When** any discovery capability is called, **Then** the request is rejected with an unauthorized error and no business data is returned.

---

### User Story 3 - Create Financial Entries and Submit for Approval via the Assistant Interface (Priority: P1)

An external AI assistant authenticated with a valid token holding the matching write permission creates a new Expense, Income (sales order), Capital transaction, or Loan transaction on behalf of the token's bound user, optionally submitting it immediately for approval in a single step (or saving it as a draft). All existing business rules are enforced automatically—required categories/subcategories for expenses, positive amounts, valid payment modes, and loan repayment principal caps—and the entry enters the exact same approval queue reviewed by Accountants and Supervisors.

**Why this priority**: This delivers the primary business value: turning a quick message into a validated, approval-ready accounting entry without manual data entry.

**Independent Test**: Using a write-scoped token, create and submit an expense and a sales income entry; verify both appear in the web UI under Pending Approvals with the bound user as creator, accurate category/subcategory/payment mode, and status `SUBMITTED`.

**Acceptance Scenarios**:

1. **Given** a valid token with Expense write permission, **When** the assistant creates an expense with valid description, amount, date, payment mode, category, subcategory, and `submit = true`, **Then** the entry is saved, transitioned to `SUBMITTED`, attributed to the token's bound user, and the response returns the created ID, status, and direct view reference.
2. **Given** a valid token with Income write permission, **When** the assistant creates a sales/income entry with valid fields and `submit = true`, **Then** the entry is saved in `SUBMITTED` status and appears in the approvals queue.
3. **Given** a valid token with Capital or Loan write permission, **When** the assistant submits a capital or loan transaction, **Then** all existing validation rules (such as rejecting loan repayments exceeding the outstanding balance) are enforced and clear error messages are returned on failure.
4. **Given** a token that has only Expense write permission, **When** the assistant attempts to create an Income entry (or attempts any unpermitted action such as approving or deleting a record), **Then** the system rejects the request with a permission-denied error and creates no record.

---

### User Story 4 - Attach Receipt Proof from Messaging Photos (Priority: P2)

When a user sends a photo of a bill, invoice, or payment screenshot along with their message, the assistant can extract details from the receipt and attach the image to the newly created Expense, Income, Capital, or Loan entry so that Accountants and Supervisors can view the receipt directly on the existing entry detail page during approval.

**Why this priority**: Receipts are routinely captured on phones; attaching them automatically prevents manual follow-up uploads while keeping v1 core text entry independently shippable.

**Independent Test**: Submit an expense via the assistant interface with an image attachment, open the created entry in the web UI, and verify the receipt image renders and downloads cleanly alongside existing attachments.

**Acceptance Scenarios**:

1. **Given** a valid write-scoped token and a supported image or document attachment within allowed size limits, **When** the assistant creates an entry with the attachment (or attaches it to a newly created draft/submitted entry), **Then** the file is stored using the existing attachment storage mechanism and appears on the entry's view page.
2. **Given** an unsupported file type or oversized attachment, **When** the assistant attempts to attach it, **Then** the system rejects the attachment with a clear validation message without corrupting the entry.

---

### User Story 5 - Telegram-to-Workflow Entry with Configurable Sender Allowlist (Priority: P1)

A permitted team member sends a natural-language message to the dedicated Telegram bot (for example, *"Sold 15kg oyster mushrooms to FreshMart for 3000 via UPI"* or *"Paid 850 cash for substrate bags"*). The automation workflow checks the sender's Telegram ID against an easily editable allowlist configured inside the workflow (supporting adding or removing IDs at any time without modifying application code). Messages from permitted IDs are routed to the AI assistant, which queries the Expense Tracker's assistant interface, asks follow-up questions in the same chat if required details are missing or ambiguous, checks for likely duplicates, creates and submits the entry for approval, and replies on Telegram with a concise confirmation summary (type, amount, category, status, and entry ID/link). Messages from non-permitted Telegram IDs are blocked before reaching the assistant.

**Why this priority**: Enables the end-to-end mobile workflow while ensuring unauthorized Telegram users cannot query or submit financial records.

**Independent Test**: Send a message from an allowlisted Telegram ID and confirm an entry is created in `SUBMITTED` status and confirmed in chat; remove that ID from the workflow allowlist (or test from another Telegram account) and confirm the message is blocked and no entry is created.

**Acceptance Scenarios**:

1. **Given** a Telegram user whose ID is in the workflow's configurable allowlist, **When** they message a complete sale or expense description, **Then** the assistant creates and submits the entry and replies on Telegram with the confirmed details and entry ID.
2. **Given** an allowlisted Telegram user sends an incomplete message (e.g., missing payment mode or ambiguous category), **When** the workflow processes it, **Then** the assistant asks a concise clarifying question without creating a malformed entry, remembers the conversation context on the user's reply, and completes the submission once clarified.
3. **Given** a Telegram user whose ID is NOT in the workflow allowlist, **When** they message the bot, **Then** the workflow blocks the request before invoking the assistant and no Expense Tracker call is made.
4. **Given** the owner adds or removes a Telegram user ID in the workflow configuration, **When** the next message arrives, **Then** the updated allowlist takes effect immediately without restarting or redeploying the Expense Tracker application.

---

### User Story 6 - Zero Disruption to Existing Web Workflows (Priority: P1)

Existing managers, supervisors, accountants, and administrators continue using the Expense Tracker web application (login, dashboard, expenses, incomes, capital, loans, approvals, reports, admin management) with identical behavior, security protections, and data integrity.

**Why this priority**: Protecting production accounting operations is a hard constraint for any additive integration.

**Independent Test**: Run the full existing test suite and exercise browser login, form submission, approval, and report export workflows to confirm zero regressions.

**Acceptance Scenarios**:

1. **Given** the new token and assistant integration layer is enabled, **When** existing users log in and submit or approve entries via the web UI, **Then** all existing flows and cross-site request protections continue working identically.
2. **Given** entries created via the assistant interface are approved by an Accountant or Supervisor, **When** dashboard totals and monthly/yearly accountant reports are generated, **Then** those entries reconcile identically with manually created entries.

---

### Edge Cases

- **Revoked or expired token mid-conversation**: If an administrator revokes a token while a Telegram conversation is in progress, the very next call from the assistant fails immediately with an unauthorized error and does not save data.
- **Bound user deleted or deactivated**: If the user account linked to a token is deleted or loses required permissions, requests using that token are rejected rather than failing silently or attributing entries to an invalid user.
- **Duplicate message / webhook retry**: If Telegram or the workflow retries the same message, or the user accidentally repeats an entry already logged on the same date with the same amount, the assistant detects the potential duplicate via recent-transaction lookup and confirms before creating a second record.
- **Ambiguous category or missing subcategory**: Expenses require both a valid category and a valid subcategory belonging to that category; mismatched category/subcategory pairs are rejected with a clear message telling the assistant the valid subcategories for that category.
- **Loan repayment exceeding outstanding balance**: Attempting to create a loan repayment larger than the facility's current outstanding balance is rejected with the exact remaining balance message from the existing business rule.
- **Future or malformed dates / non-positive amounts**: Zero or negative amounts and invalid dates are rejected cleanly; if a user omits the date, it defaults to today's date (in the business's local timezone) and is echoed back in the Telegram confirmation.
- **Non-text Telegram updates**: Stickers, empty messages, or edited messages from unauthorized groups are safely ignored without crashing the workflow.
- **Concurrent messages**: Two messages arriving close together (or from two different allowlisted users) are processed without mixing up conversation contexts or failing on session locks.
- **Token brute-force / leakage protection**: Raw token values are never logged in application logs, audit logs, or error responses; tokens are stored irreversibly hashed.

## Requirements *(mandatory)*

### Functional Requirements

#### Access Token Management (Expense Tracker App)

- **FR-001**: The application MUST provide a dedicated Access Tokens management section accessible to all operational/managerial roles (`ROLE_MANAGER`, `ROLE_ACCOUNTANT`, `ROLE_SUPERVISOR`, and `ROLE_ADMIN`), allowing non-admin users to create, inspect metadata of, and revoke their own personal tokens, and allowing administrators to additionally view and revoke tokens across all users (and optionally issue a token bound to a chosen user).
- **FR-002**: Each token MUST be associated with a human-readable label, a bound system user account (automatically set to the logged-in user for non-admins; selectable by admins, used as the entry creator), an explicit set of granted permission scopes, creation timestamp, optional expiration timestamp, last-used timestamp, and revocation state.
- **FR-002b**: Non-administrator users MUST NOT be able to view, mint, or revoke tokens belonging to any other user account.
- **FR-003**: Token secrets MUST be cryptographically random, shown to the administrator in plaintext exactly once immediately after creation, and stored exclusively as a one-way cryptographic hash alongside a short non-sensitive display prefix.
- **FR-004**: Supported token scopes MUST include granular least-privilege permissions: `READ`, `EXPENSE_WRITE`, `INCOME_WRITE`, `CAPITAL_WRITE`, and `LOAN_WRITE`. Destructive or final-approval actions (`APPROVE`, `REJECT`, `DELETE`) MUST NOT be granted to integration tokens in v1.
- **FR-005**: Revoking a token MUST take effect immediately so that all subsequent requests presenting that token are rejected.
- **FR-006**: Expired tokens or tokens bound to a non-existent user MUST be rejected automatically.

#### Embedded Assistant Integration Layer (Expense Tracker App)

- **FR-007**: The Expense Tracker MUST expose an embedded, token-protected Model Context Protocol (MCP) integration layer that delegates all domain operations directly to the existing application service layer without duplicating business logic or modifying existing web controllers.
- **FR-008**: Every request to the integration layer MUST authenticate via a valid active token, verify both the token's granted scopes and the bound user's role eligibility for the requested operation, and update the token's last-used timestamp.
- **FR-009**: The integration layer MUST provide read/discovery operations (requiring `READ` scope) to list Expense and Income categories with their subcategories, list Loan facilities with current outstanding balances, list valid payment modes, and search recent transactions across pillars.
- **FR-010**: The integration layer MUST provide write operations (requiring the corresponding pillar write scope) to create Expenses, Incomes, Capital transactions, and Loan transactions attributed to the token's bound user, with an explicit option to save as `DRAFT` or immediately transition to `SUBMITTED` for approval.
- **FR-011**: Expense creation MUST validate that both the selected category and subcategory exist, that the category is of type `EXPENSE`, and that the subcategory belongs to that category. Income creation MUST validate that the selected category exists and is of type `INCOME`, and if a subcategory is provided, that it belongs to that category.
- **FR-012**: Capital and Loan creations MUST enforce all existing service-layer validations (positive amounts, valid loan facility, and repayment cap against outstanding principal).
- **FR-013**: Write operations MUST optionally support attaching receipt files (validated for allowed file types and size limits) using the existing file storage mechanism.
- **FR-014**: Every integration call (success, validation failure, authentication failure, or scope denial) MUST emit a structured audit log entry containing token ID/prefix, bound username, operation name, outcome, and created record ID (when applicable), while never logging the raw token secret.
- **FR-015**: Authentication for the integration layer MUST be completely isolated from the existing browser session authentication and cross-site request protection so existing web users experience zero behavior change.

#### Messaging & Automation Workflow (Telegram + n8n + Assistant)

- **FR-016**: The automation workflow MUST maintain an easily configurable allowlist of permitted Telegram sender IDs (editable in workflow configuration without modifying or redeploying application code) so the owner can add or remove authorized senders at any time.
- **FR-017**: Incoming Telegram messages from senders not on the allowlist MUST be rejected or silently ignored before invoking the AI assistant or contacting the Expense Tracker.
- **FR-018**: For allowlisted senders, the workflow MUST pass the message (and optional photo/caption) to the AI assistant configured with the Expense Tracker's MCP integration, preserving per-chat conversation continuity for multi-turn clarification.
- **FR-019**: Before creating a record when details are missing or ambiguous (e.g., missing amount, unclear payment mode, unclear pillar/category), the assistant MUST ask a short clarifying question via Telegram rather than guessing critical financial figures.
- **FR-020**: After creating and submitting an entry, the workflow MUST reply to the sender on Telegram with a structured confirmation including entry type, ID, date, amount, category/subcategory (or facility/owner), payment mode, status (`SUBMITTED` or `DRAFT`), and direct link to view the record in the Expense Tracker.

### Key Entities *(include if feature involves data)*

- **Access Token (`ApiToken`)**: Represents a revocable credential for external assistant access. Key attributes: unique identifier, label, display prefix, one-way token hash, bound user reference, set of permitted scopes, created-by user, created timestamp, optional expiration timestamp, last-used timestamp, revoked flag and revoked timestamp.
- **Integration Audit Event**: Structured log record capturing every token lifecycle action (created, revoked) and every assistant operation (token prefix, bound user, operation, status, target entity type/ID, error reason if any).
- **Workflow Sender Allowlist**: Configurable list of authorized Telegram numeric user IDs stored in the automation workflow configuration (independent of the Expense Tracker database) governing who may interact with the bot.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: An administrator can generate a scoped token in the UI, configure the assistant, and submit a valid end-to-end test entry from Telegram in under 5 minutes.
- **SC-002**: 100% of unauthorized requests (missing token, wrong token, revoked token, expired token, or insufficient scope) are rejected with zero financial records created or disclosed.
- **SC-003**: Revoking a token in the UI blocks subsequent integration calls immediately (within 1 second, zero restarts required).
- **SC-004**: 100% of entries created via the assistant integration pass the same validation rules, appear in the existing approval queue, and reconcile identically in dashboard totals and accountant reports as manually entered records.
- **SC-005**: A complete Telegram message (e.g., sale or expense with amount, description, and payment mode) results in a submitted entry and Telegram confirmation reply in under 20 seconds under normal operating conditions.
- **SC-006**: Adding or removing a Telegram sender ID in the workflow allowlist takes effect on the very next incoming message without touching Expense Tracker code or restarting the app.
- **SC-007**: 100% of existing automated tests continue to pass with zero regressions in existing web UI functionality or test coverage.

## Assumptions

- **Token Management Access**: All operational/managerial roles (`ROLE_MANAGER`, `ROLE_ACCOUNTANT`, `ROLE_SUPERVISOR`, and `ROLE_ADMIN`) can self-manage their own personal access tokens (for example, accounts such as `glen-man`, which holds `ROLE_ACCOUNTANT` in production seed data, as well as `ROLE_MANAGER` and `ROLE_SUPERVISOR` accounts). Only `ROLE_ADMIN` has cross-user visibility and global revocation control.
- **No Bot Self-Approval in v1**: Integration tokens intentionally cannot approve, reject, or delete entries; every automated submission flows through the existing human Accountant/Supervisor approval workflow as a financial safety guardrail.
- **Network Scope**: The Expense Tracker on server `1.50` and the assistant/n8n host operate on the private LAN/VPN; the token layer still enforces full authentication and least-privilege scopes regardless of network location.
- **Bound User Attribution**: Each token maps to one existing Expense Tracker user (typically a dedicated `ROLE_MANAGER` bot user or the owner's account); if multiple Telegram users need separate attribution later, separate tokens or per-sender mapping can be added in a future iteration.
- **Default Entry Date**: When a Telegram message omits a date (e.g., *"bought spawn for 2000 UPI"*), the entry defaults to today's date in the business timezone (`Asia/Kolkata`) and explicitly states the date used in the confirmation message.
- **Conversation Continuity**: Multi-turn clarifications (e.g., bot asks for payment mode, user replies *"UPI"*) are scoped per Telegram chat ID with an automatic inactivity reset so unrelated messages later in the day start fresh.
- **Allowlist Storage**: The configurable Telegram sender allowlist lives as an editable setting inside the automation workflow configuration (independent of the Expense Tracker database) so IDs can be added or removed without editing code or redeploying the Expense Tracker.
