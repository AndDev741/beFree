package org.beFree.mcp;

import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.beFree.assistant.AssistantService;
import org.beFree.assistant.ConversationContext;
import org.beFree.assistant.FinanceTools;
import org.beFree.oauth.McpTokenAuthMechanism;
import org.beFree.transaction.TransactionType;

import java.math.BigDecimal;

/**
 * The ledger as an outside agent sees it: movements, categories and the
 * month's totals. Each tool hands over to the method of the same name in
 * {@link FinanceTools}, so there is one set of rules whoever is asking.
 *
 * A tool that only reads says so in its hints. Every other one needs the
 * write role, which a connection has only when the owner allowed changes.
 */
@Singleton
public class LedgerMcpTools {

    @Inject
    FinanceTools finance;

    @Inject
    AssistantService assistant;

    @Inject
    ConversationContext context;

    @Inject
    ToolRunner runner;

    @Tool(description = "What day it is for the owner and which month is running. Their months follow their pay "
            + "cycle and are labelled by the month they pay for, so 2026-12 may start in late November. "
            + "Call this before anything that depends on today or on a month.",
            annotations = @Tool.Annotations(title = "Today and the current month", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public ToolResponse today() {
        return runner.run(() -> assistant.calendar(context.today()));
    }

    @Tool(description = "Record one expense or income. Call it once per item. A refund is recorded as INCOME, "
            + "because amounts are never negative. The result gives the id, the day saved and, for an expense, "
            + "how its category's budget stands that month.",
            annotations = @Tool.Annotations(title = "Record a transaction", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = false, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse recordTransaction(
            @ToolArg(description = "Positive amount in EUR, for example 12.50") BigDecimal amount,
            @ToolArg(description = "EXPENSE or INCOME") TransactionType type,
            @ToolArg(description = "Short description", required = false) String description,
            @ToolArg(description = "Name of an existing category from listCategories. Leave out to record it uncategorised",
                    required = false) String categoryName,
            @ToolArg(description = "Day it happened as yyyy-MM-dd. Leave out for today", required = false) String date,
            @ToolArg(description = "Name of a savings goal this expense was paid out of. Leave out when it came out of "
                    + "this month's money", required = false) String fromGoal) {
        return runner.run(() -> finance.recordTransaction(amount, type, description, categoryName, date, fromGoal));
    }

    @Tool(description = "List a month's transactions, newest first, each with its id, day, type, amount, "
            + "description and category.",
            annotations = @Tool.Annotations(title = "List transactions", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public ToolResponse listTransactions(
            @ToolArg(description = "Month as yyyy-MM. Leave out for the current month", required = false) String month,
            @ToolArg(description = "Maximum number of rows, up to 200. Leave out for 10", required = false) Integer limit) {
        return runner.run(() -> finance.listTransactions(month, limit));
    }

    @Tool(description = "A month in numbers: expenses by category, total expenses, total income and the balance. "
            + "Use it for any question about spending, and quote its totals instead of adding amounts up yourself.",
            annotations = @Tool.Annotations(title = "Monthly summary", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public ToolResponse monthlySummary(
            @ToolArg(description = "Month as yyyy-MM. Leave out for the current month", required = false) String month) {
        return runner.run(() -> finance.monthlySummary(month));
    }

    @Tool(description = "Change an existing transaction's amount, description or day. An argument left out keeps "
            + "its value.",
            annotations = @Tool.Annotations(title = "Edit a transaction", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse updateTransaction(
            @ToolArg(description = "Transaction id, as listTransactions shows it") long transactionId,
            @ToolArg(description = "New positive amount in EUR", required = false) BigDecimal amount,
            @ToolArg(description = "New description", required = false) String description,
            @ToolArg(description = "New day as yyyy-MM-dd", required = false) String date) {
        return runner.run(() -> finance.updateTransaction(transactionId, amount, description, date));
    }

    @Tool(description = "Move an existing transaction to another category.",
            annotations = @Tool.Annotations(title = "Recategorise a transaction", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse setCategory(
            @ToolArg(description = "Transaction id, as listTransactions shows it") long transactionId,
            @ToolArg(description = "Name of an existing category") String categoryName) {
        return runner.run(() -> finance.setCategory(transactionId, categoryName));
    }

    @Tool(description = "Delete one transaction for good. Confirm with the owner first, and before deleting "
            + "several show them exactly which ones.",
            annotations = @Tool.Annotations(title = "Delete a transaction", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse deleteTransaction(
            @ToolArg(description = "Transaction id, as listTransactions shows it") long transactionId) {
        return runner.run(() -> finance.deleteTransaction(transactionId));
    }

    @Tool(description = "Every category name that exists. Call it before assigning a category.",
            annotations = @Tool.Annotations(title = "List categories", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public ToolResponse listCategories() {
        return runner.run(finance::listCategories);
    }

    @Tool(description = "Create a category. Only when the owner asks for a new one; otherwise use the closest "
            + "existing category.",
            annotations = @Tool.Annotations(title = "Create a category", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse createCategory(@ToolArg(description = "Category name") String name) {
        return runner.run(() -> finance.createCategory(name));
    }

    @Tool(description = "Rename a category. Its transactions and budgets keep pointing at it.",
            annotations = @Tool.Annotations(title = "Rename a category", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse renameCategory(
            @ToolArg(description = "Current name") String currentName,
            @ToolArg(description = "New name") String newName) {
        return runner.run(() -> finance.renameCategory(currentName, newName));
    }

    @Tool(description = "Delete a category. Its transactions move to moveToCategory, which merges the two, or "
            + "become uncategorised when that is left out.",
            annotations = @Tool.Annotations(title = "Delete a category", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse deleteCategory(
            @ToolArg(description = "Category to delete") String name,
            @ToolArg(description = "Existing category that takes over its transactions", required = false) String moveToCategory) {
        return runner.run(() -> finance.deleteCategory(name, moveToCategory));
    }
}
