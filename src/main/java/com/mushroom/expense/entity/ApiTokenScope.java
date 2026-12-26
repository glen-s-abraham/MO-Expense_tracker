package com.mushroom.expense.entity;

public enum ApiTokenScope {
    READ("Read Metadata & Search", "List categories, subcategories, loan facilities, payment modes, and search recent entries"),
    EXPENSE_WRITE("Create & Submit Expenses", "Create expense entries and submit them for approval"),
    INCOME_WRITE("Create & Submit Income / Sales", "Create income/sales entries and submit them for approval"),
    CAPITAL_WRITE("Create & Submit Capital", "Create capital introduced or drawings entries and submit them for approval"),
    LOAN_WRITE("Create & Submit Loans", "Create loan borrowing or repayment entries and submit them for approval"),
    DELETE_SUBMITTED("Delete Own Submitted Entries", "Delete entries created by this token's user while still in SUBMITTED status only");

    private final String displayName;
    private final String description;

    ApiTokenScope(String displayName, String description) {
        this.displayName = displayName;
        this.description = description;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }
}
