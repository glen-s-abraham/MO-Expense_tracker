package com.mushroom.expense.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.mushroom.expense.entity.*;
import com.mushroom.expense.service.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Transactional
public class McpToolService {

    private static final Logger log = LoggerFactory.getLogger(McpToolService.class);
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    private final CategoryService categoryService;
    private final ExpenseService expenseService;
    private final IncomeService incomeService;
    private final CapitalService capitalService;
    private final LoanService loanService;

    public McpToolService(
            CategoryService categoryService,
            ExpenseService expenseService,
            IncomeService incomeService,
            CapitalService capitalService,
            LoanService loanService) {
        this.categoryService = categoryService;
        this.expenseService = expenseService;
        this.incomeService = incomeService;
        this.capitalService = capitalService;
        this.loanService = loanService;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listPermittedTools(ApiToken token) {
        List<Map<String, Object>> tools = new ArrayList<>();
        if (token.hasScope(ApiTokenScope.READ)) {
            tools.add(toolDef("list_categories",
                    "List Expense and/or Income categories along with their valid subcategories and IDs.",
                    schema(Map.of(
                            "type", propEnum("Optional filter for category type", List.of("EXPENSE", "INCOME"))
                    ), List.of())));
            tools.add(toolDef("list_loans",
                    "List all loan facilities with lender name, status, total borrowed, repaid, and outstanding principal balance.",
                    schema(Map.of(), List.of())));
            tools.add(toolDef("list_payment_modes",
                    "List all accepted payment modes for financial entries.",
                    schema(Map.of(), List.of())));
            tools.add(toolDef("search_recent_transactions",
                    "Search recent Expense, Income, Capital, or Loan transactions created by this token's user only, optionally filtered by status.",
                    schema(Map.of(
                            "type", propEnum("Pillar filter (default ALL)", List.of("ALL", "EXPENSE", "INCOME", "CAPITAL", "LOAN")),
                            "status", propEnum("Optional status filter (default ALL)", List.of("ALL", "DRAFT", "SUBMITTED", "QUERIES_RAISED", "APPROVED", "REJECTED")),
                            "keyword", prop("string", "Optional keyword to match in description"),
                            "startDate", prop("string", "Optional start date (YYYY-MM-DD)"),
                            "endDate", prop("string", "Optional end date (YYYY-MM-DD)"),
                            "limit", prop("integer", "Maximum total results to return (default 10, max 50)")
                    ), List.of())));
        }
        if (token.hasScope(ApiTokenScope.EXPENSE_WRITE)) {
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("description", prop("string", "Clear description of the expense"));
            props.put("amount", prop("number", "Positive expense amount"));
            props.put("paymentMode", propEnum("Payment mode", paymentModeNames()));
            props.put("categoryId", prop("integer", "Valid EXPENSE category ID from list_categories"));
            props.put("subCategoryId", prop("integer", "Valid subcategory ID belonging to categoryId"));
            props.put("date", prop("string", "Optional transaction date YYYY-MM-DD (defaults to today in Asia/Kolkata)"));
            props.put("taxPercentage", prop("number", "Optional tax percentage (default 0)"));
            props.put("batchId", prop("string", "Optional mushroom batch ID"));
            props.put("submit", prop("boolean", "If true (default), immediately submit for approval; if false, save as DRAFT"));
            props.put("attachment", attachmentSchema());
            tools.add(toolDef("create_expense",
                    "Create a new Expense entry and optionally submit it for approval.",
                    schema(props, List.of("description", "amount", "paymentMode", "categoryId", "subCategoryId"))));
        }
        if (token.hasScope(ApiTokenScope.INCOME_WRITE)) {
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("description", prop("string", "Clear description of the sale or income"));
            props.put("amount", prop("number", "Positive income amount"));
            props.put("paymentMode", propEnum("Payment mode", paymentModeNames()));
            props.put("categoryId", prop("integer", "Valid INCOME category ID from list_categories"));
            props.put("subCategoryId", prop("integer", "Optional subcategory ID belonging to categoryId"));
            props.put("date", prop("string", "Optional transaction date YYYY-MM-DD (defaults to today in Asia/Kolkata)"));
            props.put("taxPercentage", prop("number", "Optional tax percentage (default 0)"));
            props.put("batchId", prop("string", "Optional mushroom batch ID"));
            props.put("submit", prop("boolean", "If true (default), immediately submit for approval; if false, save as DRAFT"));
            props.put("attachment", attachmentSchema());
            tools.add(toolDef("create_income",
                    "Create a new Income / Sales order entry and optionally submit it for approval.",
                    schema(props, List.of("description", "amount", "paymentMode", "categoryId"))));
        }
        if (token.hasScope(ApiTokenScope.CAPITAL_WRITE)) {
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("type", propEnum("Capital transaction type", List.of("INTRODUCED", "DRAWINGS")));
            props.put("ownerName", prop("string", "Owner or partner name"));
            props.put("description", prop("string", "Clear description of the capital transaction"));
            props.put("amount", prop("number", "Positive capital amount"));
            props.put("paymentMode", propEnum("Payment mode", paymentModeNames()));
            props.put("date", prop("string", "Optional transaction date YYYY-MM-DD (defaults to today in Asia/Kolkata)"));
            props.put("batchId", prop("string", "Optional batch ID"));
            props.put("submit", prop("boolean", "If true (default), immediately submit for approval; if false, save as DRAFT"));
            props.put("attachment", attachmentSchema());
            tools.add(toolDef("create_capital_transaction",
                    "Create a new Capital Introduced or Drawings transaction and optionally submit it for approval.",
                    schema(props, List.of("type", "ownerName", "description", "amount", "paymentMode"))));
        }
        if (token.hasScope(ApiTokenScope.LOAN_WRITE)) {
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("type", propEnum("Loan transaction type", List.of("BORROWED", "REPAYMENT")));
            props.put("loanId", prop("integer", "Existing loan facility ID from list_loans (optional if newLoanName is given)"));
            props.put("newLoanName", prop("string", "Name of a new loan facility to create/reuse if loanId is omitted"));
            props.put("newLenderName", prop("string", "Lender name when creating a new loan facility"));
            props.put("description", prop("string", "Clear description of the loan borrowing or repayment"));
            props.put("amount", prop("number", "Positive loan amount (repayments cannot exceed outstanding principal)"));
            props.put("paymentMode", propEnum("Payment mode", paymentModeNames()));
            props.put("date", prop("string", "Optional transaction date YYYY-MM-DD (defaults to today in Asia/Kolkata)"));
            props.put("batchId", prop("string", "Optional batch ID"));
            props.put("submit", prop("boolean", "If true (default), immediately submit for approval; if false, save as DRAFT"));
            props.put("attachment", attachmentSchema());
            tools.add(toolDef("create_loan_transaction",
                    "Create a new Loan Borrowed or Repayment transaction and optionally submit it for approval.",
                    schema(props, List.of("type", "description", "amount", "paymentMode"))));
        }
        if (token.hasScope(ApiTokenScope.DELETE_SUBMITTED)) {
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("type", propEnum("Transaction pillar type", List.of("EXPENSE", "INCOME", "CAPITAL", "LOAN")));
            props.put("id", prop("integer", "ID of the SUBMITTED transaction created by this token's user to delete"));
            tools.add(toolDef("delete_submitted_transaction",
                    "Delete a transaction ONLY if it was created by this token's user and is currently in SUBMITTED status (never APPROVED, DRAFT, REJECTED, or QUERIES_RAISED).",
                    schema(props, List.of("type", "id"))));
        }
        return tools;
    }

    public Map<String, Object> callTool(ApiToken token, String toolName, JsonNode args) {
        String prefix = token.getTokenPrefix();
        String username = token.getUser().getUsername();
        try {
            Map<String, Object> result = switch (toolName) {
                case "list_categories" -> handleListCategories(token, args);
                case "list_loans" -> handleListLoans(token);
                case "list_payment_modes" -> handleListPaymentModes(token);
                case "search_recent_transactions" -> handleSearchRecent(token, args);
                case "create_expense" -> handleCreateExpense(token, args);
                case "create_income" -> handleCreateIncome(token, args);
                case "create_capital_transaction" -> handleCreateCapital(token, args);
                case "create_loan_transaction" -> handleCreateLoan(token, args);
                case "delete_submitted_transaction" -> handleDeleteSubmitted(token, args);
                default -> throw new McpToolException("Unknown MCP tool: " + toolName);
            };
            Object recordId = result.get("id");
            log.info("MCP tool success: tokenPrefix={} boundUser={} tool={} recordId={}",
                    prefix, username, toolName, recordId != null ? recordId : "-");
            return result;
        } catch (McpToolException ex) {
            log.warn("MCP tool rejected: tokenPrefix={} boundUser={} tool={} reason={}",
                    prefix, username, toolName, ex.getMessage());
            throw ex;
        } catch (IllegalArgumentException ex) {
            log.warn("MCP tool validation error: tokenPrefix={} boundUser={} tool={} reason={}",
                    prefix, username, toolName, ex.getMessage());
            throw new McpToolException(ex.getMessage(), ex);
        } catch (IOException ex) {
            log.error("MCP tool IO error: tokenPrefix={} boundUser={} tool={} reason={}",
                    prefix, username, toolName, ex.getMessage());
            throw new McpToolException("Failed to store receipt attachment: " + ex.getMessage(), ex);
        }
    }

    private Map<String, Object> handleListCategories(ApiToken token, JsonNode args) {
        requireScope(token, ApiTokenScope.READ);
        String typeStr = optText(args, "type");
        List<Category> categories;
        if (typeStr != null && !typeStr.isBlank()) {
            TransactionType txType = parseEnum(TransactionType.class, typeStr, "type");
            categories = categoryService.findCategoriesByType(txType);
        } else {
            categories = categoryService.findAllCategories();
        }

        List<Map<String, Object>> list = new ArrayList<>();
        for (Category cat : categories) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", cat.getId());
            item.put("name", cat.getName());
            item.put("type", cat.getType().name());
            List<Map<String, Object>> subs = categoryService.findSubCategoriesByCategoryId(cat.getId()).stream()
                    .map(sc -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("id", sc.getId());
                        m.put("name", sc.getName());
                        return m;
                    })
                    .toList();
            item.put("subCategories", subs);
            list.add(item);
        }
        return Map.of("categories", list);
    }

    private Map<String, Object> handleListLoans(ApiToken token) {
        requireScope(token, ApiTokenScope.READ);
        List<Map<String, Object>> loans = loanService.getAllLoanSummaries().stream()
                .map(s -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", s.id());
                    m.put("loanName", s.loanName());
                    m.put("lenderName", s.lenderName());
                    m.put("description", s.description());
                    m.put("startDate", s.startDate() != null ? s.startDate().toString() : null);
                    m.put("status", s.status().name());
                    m.put("totalBorrowed", s.totalBorrowed());
                    m.put("totalRepaid", s.totalRepaid());
                    m.put("outstandingBalance", s.outstandingBalance());
                    m.put("repaymentProgressPercent", s.repaymentProgressPercent());
                    return m;
                })
                .toList();
        return Map.of("loans", loans);
    }

    private Map<String, Object> handleListPaymentModes(ApiToken token) {
        requireScope(token, ApiTokenScope.READ);
        return Map.of("paymentModes", paymentModeNames());
    }

    private Map<String, Object> handleSearchRecent(ApiToken token, JsonNode args) {
        requireScope(token, ApiTokenScope.READ);
        String typeFilter = optText(args, "type");
        String normalizedType = (typeFilter == null || typeFilter.isBlank()) ? "ALL" : typeFilter.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ALL", "EXPENSE", "INCOME", "CAPITAL", "LOAN").contains(normalizedType)) {
            throw new McpToolException("Invalid type filter '" + typeFilter + "'. Allowed: ALL, EXPENSE, INCOME, CAPITAL, LOAN.");
        }

        String statusFilter = optText(args, "status");
        String normalizedStatus = (statusFilter == null || statusFilter.isBlank()) ? "ALL" : statusFilter.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ALL", "DRAFT", "SUBMITTED", "QUERIES_RAISED", "APPROVED", "REJECTED").contains(normalizedStatus)) {
            throw new McpToolException("Invalid status filter '" + statusFilter
                    + "'. Allowed: ALL, DRAFT, SUBMITTED, QUERIES_RAISED, APPROVED, REJECTED.");
        }

        List<ExpenseStatus> expenseStatuses = "ALL".equals(normalizedStatus)
                ? Arrays.asList(ExpenseStatus.values())
                : List.of(ExpenseStatus.valueOf(normalizedStatus));
        List<IncomeStatus> incomeStatuses = "ALL".equals(normalizedStatus)
                ? Arrays.asList(IncomeStatus.values())
                : List.of(IncomeStatus.valueOf(normalizedStatus));

        String keyword = optText(args, "keyword");
        LocalDate startDate = parseOptionalDate(args, "startDate");
        LocalDate endDate = parseOptionalDate(args, "endDate");
        int limit = optInt(args, "limit", 10);
        if (limit < 1) limit = 1;
        if (limit > 50) limit = 50;

        // Always scope results strictly to transactions created by the token's bound user
        User scopeUser = token.getUser();

        PageRequest pageReq = PageRequest.of(0, limit, Sort.by(Sort.Order.desc("date"), Sort.Order.desc("id")));
        List<Map<String, Object>> results = new ArrayList<>();

        if ("ALL".equals(normalizedType) || "EXPENSE".equals(normalizedType)) {
            expenseService.getExpenses(scopeUser, expenseStatuses, keyword, startDate, endDate, null, pageReq)
                    .getContent()
                    .forEach(e -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("type", "EXPENSE");
                        m.put("id", e.getId());
                        m.put("date", e.getDate().toString());
                        m.put("amount", e.getAmount());
                        m.put("status", e.getStatus().name());
                        m.put("paymentMode", e.getPaymentMode().name());
                        m.put("description", e.getDescription());
                        m.put("category", e.getCategory() != null ? e.getCategory().getName() : null);
                        m.put("subCategory", e.getSubCategory() != null ? e.getSubCategory().getName() : null);
                        m.put("createdBy", e.getUser() != null ? e.getUser().getUsername() : null);
                        m.put("viewPath", "/expense/view/" + e.getId());
                        results.add(m);
                    });
        }

        if ("ALL".equals(normalizedType) || "INCOME".equals(normalizedType)) {
            incomeService.getIncomes(scopeUser, incomeStatuses, keyword, startDate, endDate, null, pageReq)
                    .getContent()
                    .forEach(i -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("type", "INCOME");
                        m.put("id", i.getId());
                        m.put("date", i.getDate().toString());
                        m.put("amount", i.getAmount());
                        m.put("status", i.getStatus().name());
                        m.put("paymentMode", i.getPaymentMode().name());
                        m.put("description", i.getDescription());
                        m.put("category", i.getCategory() != null ? i.getCategory().getName() : null);
                        m.put("subCategory", i.getSubCategory() != null ? i.getSubCategory().getName() : null);
                        m.put("createdBy", i.getUser() != null ? i.getUser().getUsername() : null);
                        m.put("viewPath", "/income/view/" + i.getId());
                        results.add(m);
                    });
        }

        if ("ALL".equals(normalizedType) || "CAPITAL".equals(normalizedType)) {
            capitalService.getCapitalTransactions(scopeUser, null, incomeStatuses, keyword, startDate, endDate, pageReq)
                    .getContent()
                    .forEach(c -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("type", "CAPITAL");
                        m.put("capitalType", c.getType().name());
                        m.put("id", c.getId());
                        m.put("date", c.getDate().toString());
                        m.put("amount", c.getAmount());
                        m.put("status", c.getStatus().name());
                        m.put("paymentMode", c.getPaymentMode().name());
                        m.put("ownerName", c.getOwnerName());
                        m.put("description", c.getDescription());
                        m.put("createdBy", c.getUser() != null ? c.getUser().getUsername() : null);
                        m.put("viewPath", "/capital/view/" + c.getId());
                        results.add(m);
                    });
        }

        if ("ALL".equals(normalizedType) || "LOAN".equals(normalizedType)) {
            loanService.getLoanTransactions(scopeUser, null, null, incomeStatuses, keyword, startDate, endDate, pageReq)
                    .getContent()
                    .forEach(l -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("type", "LOAN");
                        m.put("loanTransactionType", l.getType().name());
                        m.put("id", l.getId());
                        m.put("date", l.getDate().toString());
                        m.put("amount", l.getAmount());
                        m.put("status", l.getStatus().name());
                        m.put("paymentMode", l.getPaymentMode().name());
                        m.put("loanName", l.getLoan() != null ? l.getLoan().getLoanName() : null);
                        m.put("description", l.getDescription());
                        m.put("createdBy", l.getUser() != null ? l.getUser().getUsername() : null);
                        m.put("viewPath", "/loans/view/" + l.getId());
                        results.add(m);
                    });
        }

        results.sort(Comparator.comparing((Map<String, Object> m) -> (String) m.get("date")).reversed()
                .thenComparing(Comparator.comparingLong((Map<String, Object> m) -> ((Number) m.get("id")).longValue()).reversed()));
        List<Map<String, Object>> trimmed = results.size() > limit ? results.subList(0, limit) : results;
        return Map.of("transactions", trimmed);
    }

    private Map<String, Object> handleCreateExpense(ApiToken token, JsonNode args) throws IOException {
        requireScope(token, ApiTokenScope.EXPENSE_WRITE);

        String description = requireText(args, "description");
        double amount = requirePositiveAmount(args);
        PaymentMode paymentMode = parseEnum(PaymentMode.class, requireText(args, "paymentMode"), "paymentMode");
        Long categoryId = requireLong(args, "categoryId");
        Long subCategoryId = requireLong(args, "subCategoryId");
        LocalDate date = parseDateOrToday(args, "date");
        double taxPercentage = optNonNegativeDouble(args, "taxPercentage", 0.0);
        String batchId = optText(args, "batchId");
        boolean submit = optBoolean(args, "submit", true);
        List<MultipartFile> attachments = parseOptionalAttachment(args);

        Category category = categoryService.findCategoryById(categoryId)
                .orElseThrow(() -> new McpToolException("Expense category not found: id=" + categoryId));
        if (category.getType() != TransactionType.EXPENSE) {
            throw new McpToolException("Category '" + category.getName() + "' (id=" + categoryId + ") is not an EXPENSE category.");
        }

        SubCategory subCategory = categoryService.findSubCategoryById(subCategoryId)
                .orElseThrow(() -> new McpToolException("Expense subcategory not found: id=" + subCategoryId));
        if (!subCategory.getCategory().getId().equals(category.getId())) {
            String validSubs = categoryService.findSubCategoriesByCategoryId(category.getId()).stream()
                    .map(sc -> sc.getId() + ":" + sc.getName())
                    .collect(Collectors.joining(", "));
            throw new McpToolException("SubCategory id=" + subCategoryId + " does not belong to category '"
                    + category.getName() + "'. Valid subcategories: [" + validSubs + "]");
        }

        Expense expense = new Expense();
        expense.setDescription(description);
        expense.setAmount(amount);
        expense.setDate(date);
        expense.setPaymentMode(paymentMode);
        expense.setCategory(category);
        expense.setSubCategory(subCategory);
        expense.setTaxPercentage(taxPercentage);
        expense.setBatchId(batchId);
        expense.setUser(token.getUser());
        expense.setStatus(ExpenseStatus.DRAFT);

        Expense saved = expenseService.saveExpense(expense, attachments, null, false);
        if (submit) {
            saved = expenseService.updateExpenseStatus(saved.getId(), ExpenseStatus.SUBMITTED);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", saved.getId());
        out.put("type", "EXPENSE");
        out.put("status", saved.getStatus().name());
        out.put("date", saved.getDate().toString());
        out.put("amount", saved.getAmount());
        out.put("paymentMode", saved.getPaymentMode().name());
        out.put("category", category.getName());
        out.put("subCategory", subCategory.getName());
        out.put("description", saved.getDescription());
        out.put("createdBy", token.getUser().getUsername());
        out.put("attachmentCount", saved.getAttachments() != null ? saved.getAttachments().size() : 0);
        out.put("viewPath", "/expense/view/" + saved.getId());
        return out;
    }

    private Map<String, Object> handleCreateIncome(ApiToken token, JsonNode args) throws IOException {
        requireScope(token, ApiTokenScope.INCOME_WRITE);

        String description = requireText(args, "description");
        double amount = requirePositiveAmount(args);
        PaymentMode paymentMode = parseEnum(PaymentMode.class, requireText(args, "paymentMode"), "paymentMode");
        Long categoryId = requireLong(args, "categoryId");
        Long subCategoryId = optLong(args, "subCategoryId");
        LocalDate date = parseDateOrToday(args, "date");
        double taxPercentage = optNonNegativeDouble(args, "taxPercentage", 0.0);
        String batchId = optText(args, "batchId");
        boolean submit = optBoolean(args, "submit", true);
        List<MultipartFile> attachments = parseOptionalAttachment(args);

        Category category = categoryService.findCategoryById(categoryId)
                .orElseThrow(() -> new McpToolException("Income category not found: id=" + categoryId));
        if (category.getType() != TransactionType.INCOME) {
            throw new McpToolException("Category '" + category.getName() + "' (id=" + categoryId + ") is not an INCOME category.");
        }

        SubCategory subCategory = null;
        if (subCategoryId != null) {
            subCategory = categoryService.findSubCategoryById(subCategoryId)
                    .orElseThrow(() -> new McpToolException("Income subcategory not found: id=" + subCategoryId));
            if (!subCategory.getCategory().getId().equals(category.getId())) {
                String validSubs = categoryService.findSubCategoriesByCategoryId(category.getId()).stream()
                        .map(sc -> sc.getId() + ":" + sc.getName())
                        .collect(Collectors.joining(", "));
                throw new McpToolException("SubCategory id=" + subCategoryId + " does not belong to category '"
                        + category.getName() + "'. Valid subcategories: [" + validSubs + "]");
            }
        }

        Income income = new Income();
        income.setDescription(description);
        income.setAmount(amount);
        income.setDate(date);
        income.setPaymentMode(paymentMode);
        income.setCategory(category);
        income.setSubCategory(subCategory);
        income.setTaxPercentage(taxPercentage);
        income.setBatchId(batchId);
        income.setUser(token.getUser());
        income.setStatus(IncomeStatus.DRAFT);

        Income saved = incomeService.saveIncome(income, attachments, null, false);
        if (submit) {
            saved = incomeService.updateIncomeStatus(saved.getId(), IncomeStatus.SUBMITTED);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", saved.getId());
        out.put("type", "INCOME");
        out.put("status", saved.getStatus().name());
        out.put("date", saved.getDate().toString());
        out.put("amount", saved.getAmount());
        out.put("paymentMode", saved.getPaymentMode().name());
        out.put("category", category.getName());
        out.put("subCategory", subCategory != null ? subCategory.getName() : null);
        out.put("description", saved.getDescription());
        out.put("createdBy", token.getUser().getUsername());
        out.put("attachmentCount", saved.getAttachments() != null ? saved.getAttachments().size() : 0);
        out.put("viewPath", "/income/view/" + saved.getId());
        return out;
    }

    private Map<String, Object> handleCreateCapital(ApiToken token, JsonNode args) throws IOException {
        requireScope(token, ApiTokenScope.CAPITAL_WRITE);

        CapitalTransactionType capitalType = parseEnum(CapitalTransactionType.class, requireText(args, "type"), "type");
        String ownerName = requireText(args, "ownerName");
        String description = requireText(args, "description");
        double amount = requirePositiveAmount(args);
        PaymentMode paymentMode = parseEnum(PaymentMode.class, requireText(args, "paymentMode"), "paymentMode");
        LocalDate date = parseDateOrToday(args, "date");
        String batchId = optText(args, "batchId");
        boolean submit = optBoolean(args, "submit", true);
        List<MultipartFile> attachments = parseOptionalAttachment(args);

        CapitalTransaction tx = new CapitalTransaction();
        tx.setType(capitalType);
        tx.setOwnerName(ownerName);
        tx.setDescription(description);
        tx.setAmount(amount);
        tx.setDate(date);
        tx.setPaymentMode(paymentMode);
        tx.setBatchId(batchId);
        tx.setUser(token.getUser());
        tx.setStatus(IncomeStatus.DRAFT);

        CapitalTransaction saved = capitalService.saveCapitalTransaction(tx, attachments, null, false);
        if (submit) {
            saved = capitalService.updateStatus(saved.getId(), IncomeStatus.SUBMITTED);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", saved.getId());
        out.put("type", "CAPITAL");
        out.put("capitalType", saved.getType().name());
        out.put("ownerName", saved.getOwnerName());
        out.put("status", saved.getStatus().name());
        out.put("date", saved.getDate().toString());
        out.put("amount", saved.getAmount());
        out.put("paymentMode", saved.getPaymentMode().name());
        out.put("description", saved.getDescription());
        out.put("createdBy", token.getUser().getUsername());
        out.put("attachmentCount", saved.getAttachments() != null ? saved.getAttachments().size() : 0);
        out.put("viewPath", "/capital/view/" + saved.getId());
        return out;
    }

    private Map<String, Object> handleCreateLoan(ApiToken token, JsonNode args) throws IOException {
        requireScope(token, ApiTokenScope.LOAN_WRITE);

        LoanTransactionType loanType = parseEnum(LoanTransactionType.class, requireText(args, "type"), "type");
        Long loanId = optLong(args, "loanId");
        String newLoanName = optText(args, "newLoanName");
        String newLenderName = optText(args, "newLenderName");
        String description = requireText(args, "description");
        double amount = requirePositiveAmount(args);
        PaymentMode paymentMode = parseEnum(PaymentMode.class, requireText(args, "paymentMode"), "paymentMode");
        LocalDate date = parseDateOrToday(args, "date");
        String batchId = optText(args, "batchId");
        boolean submit = optBoolean(args, "submit", true);
        List<MultipartFile> attachments = parseOptionalAttachment(args);

        Loan loan;
        if (loanId != null) {
            loan = loanService.findLoanById(loanId)
                    .orElseThrow(() -> new McpToolException("Loan facility not found: id=" + loanId));
        } else if (newLoanName != null && !newLoanName.isBlank()) {
            loan = loanService.createOrGetLoanFacility(newLoanName, newLenderName, description, date);
        } else {
            throw new McpToolException("Either loanId or newLoanName is required for loan transactions.");
        }

        LoanTransaction tx = new LoanTransaction();
        tx.setLoan(loan);
        tx.setType(loanType);
        tx.setDescription(description);
        tx.setAmount(amount);
        tx.setDate(date);
        tx.setPaymentMode(paymentMode);
        tx.setBatchId(batchId);
        tx.setUser(token.getUser());
        tx.setStatus(IncomeStatus.DRAFT);

        LoanTransaction saved = loanService.saveLoanTransaction(tx, attachments, null, false);
        if (submit) {
            saved = loanService.updateStatus(saved.getId(), IncomeStatus.SUBMITTED);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", saved.getId());
        out.put("type", "LOAN");
        out.put("loanTransactionType", saved.getType().name());
        out.put("loanId", loan.getId());
        out.put("loanName", loan.getLoanName());
        out.put("outstandingBalance", loanService.getLoanOutstandingBalance(loan.getId()));
        out.put("status", saved.getStatus().name());
        out.put("date", saved.getDate().toString());
        out.put("amount", saved.getAmount());
        out.put("paymentMode", saved.getPaymentMode().name());
        out.put("description", saved.getDescription());
        out.put("createdBy", token.getUser().getUsername());
        out.put("attachmentCount", saved.getAttachments() != null ? saved.getAttachments().size() : 0);
        out.put("viewPath", "/loans/view/" + saved.getId());
        return out;
    }

    private Map<String, Object> handleDeleteSubmitted(ApiToken token, JsonNode args) {
        requireScope(token, ApiTokenScope.DELETE_SUBMITTED);

        String typeRaw = requireText(args, "type");
        String type = typeRaw.trim().toUpperCase(Locale.ROOT);
        Long id = requireLong(args, "id");
        Long boundUserId = token.getUser().getId();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deleted", true);
        out.put("type", type);
        out.put("id", id);

        switch (type) {
            case "EXPENSE" -> {
                Expense exp = expenseService.findById(id)
                        .orElseThrow(() -> new McpToolException("Expense not found: id=" + id));
                ensureOwner(exp.getUser(), boundUserId, "EXPENSE", id);
                if (exp.getStatus() != ExpenseStatus.SUBMITTED) {
                    throw new McpToolException("Cannot delete EXPENSE #" + id
                            + ": only SUBMITTED transactions can be deleted (current status: " + exp.getStatus().name() + ").");
                }
                out.put("previousStatus", exp.getStatus().name());
                out.put("date", exp.getDate().toString());
                out.put("amount", exp.getAmount());
                out.put("description", exp.getDescription());
                expenseService.deleteExpense(id);
            }
            case "INCOME" -> {
                Income inc = incomeService.findById(id)
                        .orElseThrow(() -> new McpToolException("Income not found: id=" + id));
                ensureOwner(inc.getUser(), boundUserId, "INCOME", id);
                if (inc.getStatus() != IncomeStatus.SUBMITTED) {
                    throw new McpToolException("Cannot delete INCOME #" + id
                            + ": only SUBMITTED transactions can be deleted (current status: " + inc.getStatus().name() + ").");
                }
                out.put("previousStatus", inc.getStatus().name());
                out.put("date", inc.getDate().toString());
                out.put("amount", inc.getAmount());
                out.put("description", inc.getDescription());
                incomeService.deleteIncome(id);
            }
            case "CAPITAL" -> {
                CapitalTransaction cap = capitalService.findById(id)
                        .orElseThrow(() -> new McpToolException("Capital transaction not found: id=" + id));
                ensureOwner(cap.getUser(), boundUserId, "CAPITAL", id);
                if (cap.getStatus() != IncomeStatus.SUBMITTED) {
                    throw new McpToolException("Cannot delete CAPITAL #" + id
                            + ": only SUBMITTED transactions can be deleted (current status: " + cap.getStatus().name() + ").");
                }
                out.put("previousStatus", cap.getStatus().name());
                out.put("date", cap.getDate().toString());
                out.put("amount", cap.getAmount());
                out.put("description", cap.getDescription());
                capitalService.deleteCapitalTransaction(id);
            }
            case "LOAN" -> {
                LoanTransaction loanTx = loanService.findById(id)
                        .orElseThrow(() -> new McpToolException("Loan transaction not found: id=" + id));
                ensureOwner(loanTx.getUser(), boundUserId, "LOAN", id);
                if (loanTx.getStatus() != IncomeStatus.SUBMITTED) {
                    throw new McpToolException("Cannot delete LOAN #" + id
                            + ": only SUBMITTED transactions can be deleted (current status: " + loanTx.getStatus().name() + ").");
                }
                out.put("previousStatus", loanTx.getStatus().name());
                out.put("date", loanTx.getDate().toString());
                out.put("amount", loanTx.getAmount());
                out.put("description", loanTx.getDescription());
                loanService.deleteLoanTransaction(id);
            }
            default -> throw new McpToolException("Invalid type '" + typeRaw + "'. Allowed: EXPENSE, INCOME, CAPITAL, LOAN.");
        }
        return out;
    }

    private void ensureOwner(User creator, Long boundUserId, String type, Long id) {
        if (creator == null || !creator.getId().equals(boundUserId)) {
            throw new McpToolException("Permission denied: you can only delete " + type
                    + " #" + id + " if it was created by your own user account.");
        }
    }

    // --- Validation & Parsing Helpers ---

    private void requireScope(ApiToken token, ApiTokenScope required) {
        if (!token.hasScope(required)) {
            throw new McpToolException("Permission denied: token lacks required scope '" + required.name() + "'.");
        }
    }

    private String requireText(JsonNode args, String field) {
        String value = optText(args, field);
        if (value == null || value.isBlank()) {
            throw new McpToolException("Missing required field: '" + field + "'.");
        }
        return value.trim();
    }

    private String optText(JsonNode args, String field) {
        if (args == null || !args.has(field) || args.get(field).isNull()) {
            return null;
        }
        String text = args.get(field).asText();
        return text.isBlank() ? null : text.trim();
    }

    private double requirePositiveAmount(JsonNode args) {
        if (args == null || !args.has("amount") || !args.get("amount").isNumber()) {
            throw new McpToolException("Missing or non-numeric required field: 'amount'.");
        }
        double value = args.get("amount").asDouble();
        if (Double.isNaN(value) || Double.isInfinite(value) || value <= 0.0) {
            throw new McpToolException("Field 'amount' must be greater than zero.");
        }
        return value;
    }

    private double optNonNegativeDouble(JsonNode args, String field, double defaultVal) {
        if (args == null || !args.has(field) || args.get(field).isNull()) {
            return defaultVal;
        }
        if (!args.get(field).isNumber()) {
            throw new McpToolException("Field '" + field + "' must be numeric.");
        }
        double val = args.get(field).asDouble();
        if (val < 0.0) {
            throw new McpToolException("Field '" + field + "' cannot be negative.");
        }
        return val;
    }

    private Long requireLong(JsonNode args, String field) {
        Long val = optLong(args, field);
        if (val == null) {
            throw new McpToolException("Missing or invalid integer field: '" + field + "'.");
        }
        return val;
    }

    private Long optLong(JsonNode args, String field) {
        if (args == null || !args.has(field) || args.get(field).isNull()) {
            return null;
        }
        JsonNode node = args.get(field);
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        if (node.isTextual()) {
            try {
                return Long.parseLong(node.asText().trim());
            } catch (NumberFormatException ignored) {
                throw new McpToolException("Field '" + field + "' must be an integer.");
            }
        }
        throw new McpToolException("Field '" + field + "' must be an integer.");
    }

    private int optInt(JsonNode args, String field, int defaultVal) {
        Long val = optLong(args, field);
        return val != null ? val.intValue() : defaultVal;
    }

    private boolean optBoolean(JsonNode args, String field, boolean defaultVal) {
        if (args == null || !args.has(field) || args.get(field).isNull()) {
            return defaultVal;
        }
        return args.get(field).asBoolean(defaultVal);
    }

    private LocalDate parseDateOrToday(JsonNode args, String field) {
        LocalDate parsed = parseOptionalDate(args, field);
        return parsed != null ? parsed : LocalDate.now(BUSINESS_ZONE);
    }

    private LocalDate parseOptionalDate(JsonNode args, String field) {
        String text = optText(args, field);
        if (text == null) {
            return null;
        }
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException ex) {
            throw new McpToolException("Invalid date format for '" + field + "': expected YYYY-MM-DD.");
        }
    }

    private <E extends Enum<E>> E parseEnum(Class<E> enumClass, String raw, String field) {
        try {
            return Enum.valueOf(enumClass, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            String allowed = Arrays.stream(enumClass.getEnumConstants())
                    .map(Enum::name)
                    .collect(Collectors.joining(", "));
            throw new McpToolException("Invalid value '" + raw + "' for '" + field + "'. Allowed: " + allowed);
        }
    }

    private List<MultipartFile> parseOptionalAttachment(JsonNode args) {
        if (args == null || !args.has("attachment") || args.get("attachment").isNull()) {
            return null;
        }
        JsonNode att = args.get("attachment");
        if (!att.isObject()) {
            throw new McpToolException("Field 'attachment' must be an object with fileName, contentType, and base64Data.");
        }
        String fileName = optText(att, "fileName");
        String contentType = optText(att, "contentType");
        String base64Data = optText(att, "base64Data");
        return List.of(InMemoryMultipartFile.fromBase64(fileName, contentType, base64Data));
    }

    // --- JSON Schema Helpers ---

    private List<String> paymentModeNames() {
        return Arrays.stream(PaymentMode.values()).map(Enum::name).toList();
    }

    private Map<String, Object> toolDef(String name, String description, Map<String, Object> inputSchema) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("name", name);
        def.put("description", description);
        def.put("inputSchema", inputSchema);
        return def;
    }

    private Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", "object");
        s.put("properties", properties);
        if (required != null && !required.isEmpty()) {
            s.put("required", required);
        }
        return s;
    }

    private Map<String, Object> prop(String type, String description) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", type);
        p.put("description", description);
        return p;
    }

    private Map<String, Object> propEnum(String description, List<String> values) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", "string");
        p.put("description", description);
        p.put("enum", values);
        return p;
    }

    private Map<String, Object> attachmentSchema() {
        Map<String, Object> attProps = new LinkedHashMap<>();
        attProps.put("fileName", prop("string", "Original filename with extension (.jpg, .png, .webp, .gif, .pdf)"));
        attProps.put("contentType", prop("string", "MIME type (e.g., image/jpeg, image/png, application/pdf)"));
        attProps.put("base64Data", prop("string", "Base64-encoded file bytes (max 10 MB)"));
        Map<String, Object> att = new LinkedHashMap<>();
        att.put("type", "object");
        att.put("description", "Optional receipt image or PDF attachment");
        att.put("properties", attProps);
        att.put("required", List.of("fileName", "base64Data"));
        return att;
    }
}
