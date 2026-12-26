package com.mushroom.expense.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mushroom.expense.entity.*;
import com.mushroom.expense.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class McpToolServiceTest {

    @Mock
    private CategoryService categoryService;
    @Mock
    private ExpenseService expenseService;
    @Mock
    private IncomeService incomeService;
    @Mock
    private CapitalService capitalService;
    @Mock
    private LoanService loanService;

    @InjectMocks
    private McpToolService mcpToolService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private User glenUser;

    @BeforeEach
    void setUp() {
        glenUser = new User("glen-man", "pw", "ROLE_ACCOUNTANT");
        glenUser.setId(5L);
        glenUser.setEnabled(true);
    }

    private ApiToken tokenWith(ApiTokenScope... scopes) {
        ApiToken token = new ApiToken();
        token.setId(1L);
        token.setName("Test");
        token.setTokenPrefix("mo_test1234");
        token.setUser(glenUser);
        token.setScopes(Arrays.asList(scopes));
        return token;
    }

    @Test
    void listPermittedTools_filtersStrictlyByTokenScopes() {
        ApiToken readOnly = tokenWith(ApiTokenScope.READ);
        List<String> readNames = mcpToolService.listPermittedTools(readOnly).stream()
                .map(m -> (String) m.get("name"))
                .toList();
        assertEquals(List.of("list_categories", "list_loans", "list_payment_modes", "search_recent_transactions"), readNames);

        ApiToken expenseOnly = tokenWith(ApiTokenScope.EXPENSE_WRITE);
        List<String> expNames = mcpToolService.listPermittedTools(expenseOnly).stream()
                .map(m -> (String) m.get("name"))
                .toList();
        assertEquals(List.of("create_expense"), expNames);
    }

    @Test
    void callTool_enforcesScopePermissions() throws Exception {
        ApiToken token = tokenWith(ApiTokenScope.EXPENSE_WRITE);
        var args = objectMapper.readTree("{\"description\":\"Sale\",\"amount\":1000,\"paymentMode\":\"UPI\",\"categoryId\":1}");

        McpToolException ex = assertThrows(McpToolException.class,
                () -> mcpToolService.callTool(token, "create_income", args));
        assertTrue(ex.getMessage().contains("INCOME_WRITE"));
        verifyNoInteractions(incomeService);
    }

    @Test
    void createExpense_validatesCategorySubCategoryAndSubmits() throws Exception {
        Category cat = new Category();
        cat.setId(10L);
        cat.setName("Raw Materials");
        cat.setType(TransactionType.EXPENSE);

        SubCategory sub = new SubCategory();
        sub.setId(20L);
        sub.setName("Spawn");
        sub.setCategory(cat);

        when(categoryService.findCategoryById(10L)).thenReturn(Optional.of(cat));
        when(categoryService.findSubCategoryById(20L)).thenReturn(Optional.of(sub));
        when(expenseService.saveExpense(any(Expense.class), any(), isNull(), eq(false))).thenAnswer(inv -> {
            Expense e = inv.getArgument(0);
            e.setId(99L);
            return e;
        });
        when(expenseService.updateExpenseStatus(99L, ExpenseStatus.SUBMITTED)).thenAnswer(inv -> {
            Expense e = new Expense();
            e.setId(99L);
            e.setDescription("Spawn bags");
            e.setAmount(1200.0);
            e.setDate(LocalDate.of(2026, 12, 26));
            e.setPaymentMode(PaymentMode.UPI);
            e.setCategory(cat);
            e.setSubCategory(sub);
            e.setUser(glenUser);
            e.setStatus(ExpenseStatus.SUBMITTED);
            return e;
        });

        String b64 = Base64.getEncoder().encodeToString("fake-png-bytes".getBytes(StandardCharsets.UTF_8));
        var args = objectMapper.readTree("""
                {
                  "description": "Spawn bags",
                  "amount": 1200,
                  "date": "2026-12-26",
                  "paymentMode": "UPI",
                  "categoryId": 10,
                  "subCategoryId": 20,
                  "submit": true,
                  "attachment": {
                    "fileName": "bill.png",
                    "contentType": "image/png",
                    "base64Data": "%s"
                  }
                }
                """.formatted(b64));

        Map<String, Object> result = mcpToolService.callTool(tokenWith(ApiTokenScope.EXPENSE_WRITE), "create_expense", args);
        assertEquals(99L, result.get("id"));
        assertEquals("SUBMITTED", result.get("status"));
        assertEquals("/expense/view/99", result.get("viewPath"));
        assertEquals("glen-man", result.get("createdBy"));
        verify(expenseService).updateExpenseStatus(99L, ExpenseStatus.SUBMITTED);
    }

    @Test
    void createExpense_rejectsSubCategoryFromWrongCategory() throws Exception {
        Category cat1 = new Category();
        cat1.setId(10L);
        cat1.setName("Raw Materials");
        cat1.setType(TransactionType.EXPENSE);

        Category cat2 = new Category();
        cat2.setId(11L);
        cat2.setName("Utilities");
        cat2.setType(TransactionType.EXPENSE);

        SubCategory wrongSub = new SubCategory();
        wrongSub.setId(21L);
        wrongSub.setName("Electricity");
        wrongSub.setCategory(cat2);

        when(categoryService.findCategoryById(10L)).thenReturn(Optional.of(cat1));
        when(categoryService.findSubCategoryById(21L)).thenReturn(Optional.of(wrongSub));
        when(categoryService.findSubCategoriesByCategoryId(10L)).thenReturn(List.of());

        var args = objectMapper.readTree("""
                {"description":"Test","amount":500,"paymentMode":"CASH","categoryId":10,"subCategoryId":21}
                """);

        McpToolException ex = assertThrows(McpToolException.class,
                () -> mcpToolService.callTool(tokenWith(ApiTokenScope.EXPENSE_WRITE), "create_expense", args));
        assertTrue(ex.getMessage().contains("does not belong to category"));
        verifyNoInteractions(expenseService);
    }

    @Test
    void inMemoryMultipartFile_validatesExtensionsPathTraversalAndDataUri() {
        String encoded = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString("hello".getBytes(StandardCharsets.UTF_8));
        InMemoryMultipartFile valid = InMemoryMultipartFile.fromBase64("receipt.jpg", "image/jpeg", encoded);
        assertEquals("receipt.jpg", valid.getOriginalFilename());
        assertEquals(5, valid.getSize());
        assertFalse(valid.isEmpty());

        assertThrows(McpToolException.class, () ->
                InMemoryMultipartFile.fromBase64("../evil.jpg", "image/jpeg", encoded));
        assertThrows(McpToolException.class, () ->
                InMemoryMultipartFile.fromBase64("script.sh", "text/plain", encoded));
        assertThrows(McpToolException.class, () ->
                InMemoryMultipartFile.fromBase64("bad.png", "image/png", "%%%not-base64%%%"));
    }

    @Test
    void deleteSubmittedTransaction_allowsOwnSubmittedAndBlocksNonSubmittedOrOtherUsers() throws Exception {
        Expense ownSubmitted = new Expense();
        ownSubmitted.setId(501L);
        ownSubmitted.setUser(glenUser);
        ownSubmitted.setStatus(ExpenseStatus.SUBMITTED);
        ownSubmitted.setDate(LocalDate.of(2026, 12, 26));
        ownSubmitted.setAmount(500.0);
        ownSubmitted.setDescription("Mistaken entry");

        Expense ownApproved = new Expense();
        ownApproved.setId(502L);
        ownApproved.setUser(glenUser);
        ownApproved.setStatus(ExpenseStatus.APPROVED);

        Expense ownDraft = new Expense();
        ownDraft.setId(503L);
        ownDraft.setUser(glenUser);
        ownDraft.setStatus(ExpenseStatus.DRAFT);

        User otherUser = new User("liya", "pw", "ROLE_MANAGER");
        otherUser.setId(6L);
        Expense otherSubmitted = new Expense();
        otherSubmitted.setId(504L);
        otherSubmitted.setUser(otherUser);
        otherSubmitted.setStatus(ExpenseStatus.SUBMITTED);

        when(expenseService.findById(501L)).thenReturn(Optional.of(ownSubmitted));
        when(expenseService.findById(502L)).thenReturn(Optional.of(ownApproved));
        when(expenseService.findById(503L)).thenReturn(Optional.of(ownDraft));
        when(expenseService.findById(504L)).thenReturn(Optional.of(otherSubmitted));

        ApiToken deleteToken = tokenWith(ApiTokenScope.DELETE_SUBMITTED);

        // Own SUBMITTED -> deleted
        Map<String, Object> res = mcpToolService.callTool(
                deleteToken, "delete_submitted_transaction",
                objectMapper.readTree("{\"type\":\"EXPENSE\",\"id\":501}"));
        assertEquals(true, res.get("deleted"));
        verify(expenseService).deleteExpense(501L);

        // Own APPROVED -> rejected
        McpToolException approvedEx = assertThrows(McpToolException.class, () ->
                mcpToolService.callTool(deleteToken, "delete_submitted_transaction",
                        objectMapper.readTree("{\"type\":\"EXPENSE\",\"id\":502}")));
        assertTrue(approvedEx.getMessage().contains("only SUBMITTED"));
        verify(expenseService, never()).deleteExpense(502L);

        // Own DRAFT -> rejected
        assertThrows(McpToolException.class, () ->
                mcpToolService.callTool(deleteToken, "delete_submitted_transaction",
                        objectMapper.readTree("{\"type\":\"EXPENSE\",\"id\":503}")));
        verify(expenseService, never()).deleteExpense(503L);

        // Other user's SUBMITTED -> rejected
        McpToolException ownerEx = assertThrows(McpToolException.class, () ->
                mcpToolService.callTool(deleteToken, "delete_submitted_transaction",
                        objectMapper.readTree("{\"type\":\"EXPENSE\",\"id\":504}")));
        assertTrue(ownerEx.getMessage().contains("own user account"));
        verify(expenseService, never()).deleteExpense(504L);

        // Token without DELETE_SUBMITTED scope -> rejected
        assertThrows(McpToolException.class, () ->
                mcpToolService.callTool(tokenWith(ApiTokenScope.EXPENSE_WRITE), "delete_submitted_transaction",
                        objectMapper.readTree("{\"type\":\"EXPENSE\",\"id\":501}")));
    }
}
