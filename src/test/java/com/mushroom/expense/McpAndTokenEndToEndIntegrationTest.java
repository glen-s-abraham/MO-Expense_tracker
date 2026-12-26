package com.mushroom.expense;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mushroom.expense.entity.*;
import com.mushroom.expense.repository.ApiTokenRepository;
import com.mushroom.expense.repository.CategoryRepository;
import com.mushroom.expense.repository.SubCategoryRepository;
import com.mushroom.expense.repository.UserRepository;
import com.mushroom.expense.service.ApiTokenService;
import com.mushroom.expense.service.ExpenseService;
import com.mushroom.expense.service.IncomeService;
import com.mushroom.expense.service.LoanService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class McpAndTokenEndToEndIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApiTokenService apiTokenService;

    @Autowired
    private ApiTokenRepository apiTokenRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private SubCategoryRepository subCategoryRepository;

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private IncomeService incomeService;

    @Autowired
    private LoanService loanService;

    @Test
    @DisplayName("UI: Operational/managerial user (glen-man) generates a token with one-time reveal and cannot touch others' tokens")
    @WithMockUser(username = "glen-man", roles = {"ACCOUNTANT"})
    void testSelfServiceTokenUiAndOwnershipIsolation() throws Exception {
        User manager = userRepository.findByUsername("manager").orElseThrow();
        ApiTokenService.CreatedToken otherUsersToken = apiTokenService.createToken(
                manager, null, "Manager Private Bot", Set.of(ApiTokenScope.READ), null);

        // 1. Load /tokens page as glen-man
        mockMvc.perform(get("/tokens"))
                .andExpect(status().isOk())
                .andExpect(view().name("tokens/index"))
                .andExpect(model().attribute("isAdmin", false));

        // 2. Create own token via form POST -> one-time secret in flash attribute
        MvcResult createResult = mockMvc.perform(post("/tokens")
                        .with(csrf())
                        .param("name", "Glen Telegram Bot")
                        .param("scopes", "READ", "EXPENSE_WRITE", "INCOME_WRITE"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tokens"))
                .andExpect(flash().attributeExists("createdTokenSecret"))
                .andReturn();

        String rawSecret = (String) createResult.getFlashMap().get("createdTokenSecret");
        assertNotNull(rawSecret);
        assertTrue(rawSecret.startsWith("mo_"));

        // 3. Subsequent GET /tokens does NOT expose raw secret
        String pageHtml = mockMvc.perform(get("/tokens"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(pageHtml.contains(rawSecret));
        assertTrue(pageHtml.contains("Glen Telegram Bot"));

        // 4. Non-admin cannot create token for another user -> 403
        mockMvc.perform(post("/tokens")
                        .with(csrf())
                        .param("name", "Cross User Attempt")
                        .param("targetUserId", manager.getId().toString())
                        .param("scopes", "READ"))
                .andExpect(status().isForbidden());

        // 5. Non-admin cannot revoke another user's token -> 403
        mockMvc.perform(post("/tokens/" + otherUsersToken.token().getId() + "/revoke")
                        .with(csrf()))
                .andExpect(status().isForbidden());

        assertFalse(apiTokenRepository.findById(otherUsersToken.token().getId()).orElseThrow().isRevoked());
    }

    @Test
    @DisplayName("UI: Admin can view and revoke any user's token")
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void testAdminGlobalTokenOversightAndRevocation() throws Exception {
        User glenMan = userRepository.findByUsername("glen-man").orElseThrow();
        ApiTokenService.CreatedToken glenToken = apiTokenService.createToken(
                glenMan, null, "Glen Oversight Test", Set.of(ApiTokenScope.READ), null);

        mockMvc.perform(get("/tokens"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("isAdmin", true))
                .andExpect(content().string(containsString("Glen Oversight Test")));

        mockMvc.perform(post("/tokens/" + glenToken.token().getId() + "/revoke")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tokens"));

        assertTrue(apiTokenRepository.findById(glenToken.token().getId()).orElseThrow().isRevoked());
    }

    @Test
    @DisplayName("MCP: Full protocol lifecycle, 4 pillars, receipt attachment, scope denial, and instant revocation")
    void testMcpEndToEndAndInstantRevocation() throws Exception {
        User glenMan = userRepository.findByUsername("glen-man").orElseThrow();
        ApiTokenService.CreatedToken fullToken = apiTokenService.createToken(
                glenMan,
                null,
                "Full Integration Bot",
                Set.of(ApiTokenScope.READ, ApiTokenScope.EXPENSE_WRITE, ApiTokenScope.INCOME_WRITE,
                        ApiTokenScope.CAPITAL_WRITE, ApiTokenScope.LOAN_WRITE, ApiTokenScope.DELETE_SUBMITTED),
                null);
        String bearer = "Bearer " + fullToken.rawSecret();

        // 1. Unauthenticated / invalid token returns JSON 401 (never 302 login redirect)
        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));

        mockMvc.perform(post("/mcp")
                        .header("Authorization", "Bearer mo_completely_fake_token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
                .andExpect(status().isUnauthorized());

        // 2. GET /mcp -> 405, DELETE /mcp -> 204
        mockMvc.perform(get("/mcp").header("Authorization", bearer))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(delete("/mcp").header("Authorization", bearer))
                .andExpect(status().isNoContent());

        // 3. initialize + notifications/initialized + tools/list
        mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-03-26\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-03-26"))
                .andExpect(jsonPath("$.result.serverInfo.name").value("mo-expense-tracker"));

        mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"))
                .andExpect(status().isAccepted());

        mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools.length()").value(9));

        // 4. Lookup valid Expense and Income category IDs via DB / MCP
        Category expCat = categoryRepository.findByType(TransactionType.EXPENSE).get(0);
        SubCategory expSub = subCategoryRepository.findByCategoryId(expCat.getId()).get(0);
        Category incCat = categoryRepository.findByType(TransactionType.INCOME).get(0);

        // 5. Create Expense with receipt attachment and submit=true
        String tinyPngBase64 = Base64.getEncoder().encodeToString("PNGDATA".getBytes(StandardCharsets.UTF_8));
        String createExpenseRpc = """
                {
                  "jsonrpc": "2.0",
                  "id": 3,
                  "method": "tools/call",
                  "params": {
                    "name": "create_expense",
                    "arguments": {
                      "description": "MCP Substrate Bags Test",
                      "amount": 1450.50,
                      "date": "2026-12-26",
                      "paymentMode": "UPI",
                      "categoryId": %d,
                      "subCategoryId": %d,
                      "submit": true,
                      "attachment": {
                        "fileName": "telegram_bill.png",
                        "contentType": "image/png",
                        "base64Data": "%s"
                      }
                    }
                  }
                }
                """.formatted(expCat.getId(), expSub.getId(), tinyPngBase64);

        MvcResult expRpcRes = mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createExpenseRpc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andReturn();

        JsonNode expPayload = extractToolPayload(expRpcRes);
        Long createdExpenseId = expPayload.get("id").asLong();
        assertEquals("SUBMITTED", expPayload.get("status").asText());
        assertEquals(1, expPayload.get("attachmentCount").asInt());

        Expense persistedExpense = expenseService.findById(createdExpenseId).orElseThrow();
        assertEquals(ExpenseStatus.SUBMITTED, persistedExpense.getStatus());
        assertEquals("glen-man", persistedExpense.getUser().getUsername());
        assertEquals(1, persistedExpense.getAttachments().size());

        // 6. Create Income (sale) with submit=true
        String createIncomeRpc = """
                {
                  "jsonrpc": "2.0",
                  "id": 4,
                  "method": "tools/call",
                  "params": {
                    "name": "create_income",
                    "arguments": {
                      "description": "MCP Oyster Mushroom Sale FreshMart",
                      "amount": 3200.00,
                      "date": "2026-12-26",
                      "paymentMode": "UPI",
                      "categoryId": %d,
                      "submit": true
                    }
                  }
                }
                """.formatted(incCat.getId());

        MvcResult incRpcRes = mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createIncomeRpc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andReturn();

        Long createdIncomeId = extractToolPayload(incRpcRes).get("id").asLong();
        Income persistedIncome = incomeService.findById(createdIncomeId).orElseThrow();
        assertEquals(IncomeStatus.SUBMITTED, persistedIncome.getStatus());
        assertEquals("glen-man", persistedIncome.getUser().getUsername());

        // 7. Create Capital & Loan transactions via MCP
        String createCapitalRpc = """
                {
                  "jsonrpc": "2.0",
                  "id": 5,
                  "method": "tools/call",
                  "params": {
                    "name": "create_capital_transaction",
                    "arguments": {
                      "type": "INTRODUCED",
                      "ownerName": "Glen",
                      "description": "MCP Working Capital Top-up",
                      "amount": 10000,
                      "paymentMode": "BANK_TRANSFER",
                      "submit": true
                    }
                  }
                }
                """;
        mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createCapitalRpc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false));

        String createLoanRpc = """
                {
                  "jsonrpc": "2.0",
                  "id": 6,
                  "method": "tools/call",
                  "params": {
                    "name": "create_loan_transaction",
                    "arguments": {
                      "type": "BORROWED",
                      "newLoanName": "MCP Equipment Loan",
                      "newLenderName": "Agri Bank",
                      "description": "MCP Autoclave Loan Drawdown",
                      "amount": 25000,
                      "paymentMode": "BANK_TRANSFER",
                      "submit": true
                    }
                  }
                }
                """;
        MvcResult loanRpcRes = mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createLoanRpc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andReturn();
        Long loanId = extractToolPayload(loanRpcRes).get("loanId").asLong();

        // Over-repayment (loan is still SUBMITTED, approved balance is 0) -> cleanly rejected as isError=true
        String overRepayRpc = """
                {
                  "jsonrpc": "2.0",
                  "id": 7,
                  "method": "tools/call",
                  "params": {
                    "name": "create_loan_transaction",
                    "arguments": {
                      "type": "REPAYMENT",
                      "loanId": %d,
                      "description": "Too large repayment",
                      "amount": 5000,
                      "paymentMode": "BANK_TRANSFER"
                    }
                  }
                }
                """.formatted(loanId);
        mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(overRepayRpc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true));

        // 8. Search recent transactions returns ONLY glen-man's entries and filters by status
        User manager = userRepository.findByUsername("manager").orElseThrow();
        Expense managerExpense = new Expense();
        managerExpense.setDescription("Manager Secret Expense");
        managerExpense.setAmount(777.0);
        managerExpense.setDate(java.time.LocalDate.of(2026, 12, 26));
        managerExpense.setPaymentMode(PaymentMode.CASH);
        managerExpense.setCategory(expCat);
        managerExpense.setSubCategory(expSub);
        managerExpense.setUser(manager);
        managerExpense.setStatus(ExpenseStatus.SUBMITTED);
        Expense savedManagerExpense = expenseService.saveExpense(managerExpense, null, null, false);

        MvcResult searchRes = mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"search_recent_transactions","arguments":{"type":"EXPENSE","status":"SUBMITTED","limit":10}}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andReturn();
        JsonNode searchPayload = extractToolPayload(searchRes);
        assertTrue(searchPayload.get("transactions").size() >= 1);
        for (JsonNode txNode : searchPayload.get("transactions")) {
            assertEquals("glen-man", txNode.get("createdBy").asText());
            assertEquals("SUBMITTED", txNode.get("status").asText());
            assertNotEquals("Manager Secret Expense", txNode.get("description").asText());
        }

        // 8b. Delete SUBMITTED: cannot delete manager's entry, cannot delete APPROVED entry, CAN delete own SUBMITTED entry
        mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":81,"method":"tools/call","params":{"name":"delete_submitted_transaction","arguments":{"type":"EXPENSE","id":%d}}}
                                """.formatted(savedManagerExpense.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true));
        assertTrue(expenseService.findById(savedManagerExpense.getId()).isPresent());

        // Approve the income entry, then verify MCP cannot delete APPROVED
        incomeService.updateIncomeStatus(createdIncomeId, IncomeStatus.APPROVED);
        mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":82,"method":"tools/call","params":{"name":"delete_submitted_transaction","arguments":{"type":"INCOME","id":%d}}}
                                """.formatted(createdIncomeId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true));
        assertTrue(incomeService.findById(createdIncomeId).isPresent());

        // Delete own SUBMITTED expense -> succeeds and removes from DB
        mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":83,"method":"tools/call","params":{"name":"delete_submitted_transaction","arguments":{"type":"EXPENSE","id":%d}}}
                                """.formatted(createdExpenseId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false));
        assertTrue(expenseService.findById(createdExpenseId).isEmpty());

        // 9. Scope enforcement on a READ-only token
        ApiTokenService.CreatedToken readOnlyToken = apiTokenService.createToken(
                glenMan, null, "Read Only Bot", List.of(ApiTokenScope.READ), null);
        mockMvc.perform(post("/mcp")
                        .header("Authorization", "Bearer " + readOnlyToken.rawSecret())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createExpenseRpc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true));

        // 10. Instant revocation blocks subsequent calls immediately
        apiTokenService.revokeToken(fullToken.token().getId(), glenMan);
        mockMvc.perform(post("/mcp")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"ping\"}"))
                .andExpect(status().isUnauthorized());

        // 11. Existing web security remains completely intact (unauthenticated web route redirects to /login)
        mockMvc.perform(get("/my-expenses"))
                .andExpect(status().is3xxRedirection());
    }

    private JsonNode extractToolPayload(MvcResult result) throws Exception {
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        String text = root.get("result").get("content").get(0).get("text").asText();
        return objectMapper.readTree(text);
    }
}
