package org.beFree.mcp;

import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.beFree.assistant.PlanningTools;
import org.beFree.oauth.McpTokenAuthMechanism;

import java.math.BigDecimal;

/**
 * Budgets, savings goals and the pay cycle for an outside agent. Each tool
 * hands over to the method of the same name in {@link PlanningTools}.
 */
@Singleton
public class PlanningMcpTools {

    @Inject
    PlanningTools planning;

    @Inject
    ToolRunner runner;

    @Tool(description = "How each budget stands in a month: the limit, what was spent and what is left per "
            + "category. A budget is a monthly spending limit for one category, and spending is summed from the "
            + "month's transactions, never entered by hand. Use it to answer whether something is affordable.",
            annotations = @Tool.Annotations(title = "Budget status", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public ToolResponse budgetStatus(
            @ToolArg(description = "Month as yyyy-MM. Leave out for the current month", required = false) String month) {
        return runner.run(() -> planning.budgetStatus(month));
    }

    @Tool(description = "Set or change a category's spending limit for one month.",
            annotations = @Tool.Annotations(title = "Set a budget", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse setBudget(
            @ToolArg(description = "Name of an existing category") String categoryName,
            @ToolArg(description = "Limit in EUR, positive") BigDecimal limitAmount,
            @ToolArg(description = "Month as yyyy-MM. Leave out for the current month", required = false) String month) {
        return runner.run(() -> planning.setBudget(categoryName, limitAmount, month));
    }

    @Tool(description = "Remove a category's budget for one month.",
            annotations = @Tool.Annotations(title = "Remove a budget", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse removeBudget(
            @ToolArg(description = "Name of an existing category") String categoryName,
            @ToolArg(description = "Month as yyyy-MM. Leave out for the current month", required = false) String month) {
        return runner.run(() -> planning.removeBudget(categoryName, month));
    }

    @Tool(description = "Every savings goal still in play: what is saved, the target, and what to put aside each "
            + "month to get there. A goal is money set aside for later. Archived goals are left out unless "
            + "includeArchived is true.",
            annotations = @Tool.Annotations(title = "Goal progress", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public ToolResponse goalProgress(
            @ToolArg(description = "true to also list archived goals", required = false) Boolean includeArchived) {
        return runner.run(() -> planning.goalProgress(includeArchived));
    }

    @Tool(description = "Create a savings goal. Money the owner already had put by goes in alreadySaved, not in "
            + "contributeToGoal: it was not set aside this month and must not be counted as if it were.",
            annotations = @Tool.Annotations(title = "Create a goal", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = false, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse createGoal(
            @ToolArg(description = "Goal name, for example Férias") String name,
            @ToolArg(description = "Target amount in EUR") BigDecimal target,
            @ToolArg(description = "Target day as yyyy-MM-dd", required = false) String targetDate,
            @ToolArg(description = "Short description", required = false) String description,
            @ToolArg(description = "Amount in EUR already saved for this before today", required = false) BigDecimal alreadySaved) {
        return runner.run(() -> planning.createGoal(name, target, targetDate, description, alreadySaved));
    }

    @Tool(description = "Put money into a savings goal, or take it back out with a negative amount. This is "
            + "savings, not spending: never also record it as a transaction.",
            annotations = @Tool.Annotations(title = "Contribute to a goal", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = false, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse contributeToGoal(
            @ToolArg(description = "Name of an existing goal") String goalName,
            @ToolArg(description = "Amount in EUR. Negative takes money back out") BigDecimal amount,
            @ToolArg(description = "Day it happened as yyyy-MM-dd. Leave out for today", required = false) String date,
            @ToolArg(description = "Short note", required = false) String note) {
        return runner.run(() -> planning.contributeToGoal(goalName, amount, date, note));
    }

    @Tool(description = "Mark a savings goal as reached, or put it back to still saving. A reached goal stops "
            + "asking for monthly contributions even while it is being spent.",
            annotations = @Tool.Annotations(title = "Mark a goal reached", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse markGoalAchieved(
            @ToolArg(description = "Name of an existing goal") String goalName,
            @ToolArg(description = "true when it is done, false to start saving for it again. Leave out for true",
                    required = false) Boolean achieved) {
        return runner.run(() -> planning.markGoalAchieved(goalName, achieved));
    }

    @Tool(description = "Archive a savings goal the owner is done with, reached or not. It leaves the active goals "
            + "and takes no more money, and it keeps its history. Use this, not deleteGoal, when the record "
            + "should stay.",
            annotations = @Tool.Annotations(title = "Archive a goal", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse archiveGoal(@ToolArg(description = "Name of an existing goal") String goalName) {
        return runner.run(() -> planning.archiveGoal(goalName));
    }

    @Tool(description = "Bring an archived savings goal back to the active goals.",
            annotations = @Tool.Annotations(title = "Unarchive a goal", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse unarchiveGoal(@ToolArg(description = "Name of an archived goal") String goalName) {
        return runner.run(() -> planning.unarchiveGoal(goalName));
    }

    @Tool(description = "Delete a savings goal and its contributions for good. Expenses it paid for stay in the "
            + "ledger as normal expenses. Confirm with the owner first.",
            annotations = @Tool.Annotations(title = "Delete a goal", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse deleteGoal(@ToolArg(description = "Name of an existing goal") String goalName) {
        return runner.run(() -> planning.deleteGoal(goalName));
    }

    @Tool(description = "Which days a month covers, and whether its start day is the usual one or set for that "
            + "month only.",
            annotations = @Tool.Annotations(title = "Days in a month", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public ToolResponse monthDates(
            @ToolArg(description = "Month as yyyy-MM. Leave out for the current month", required = false) String month) {
        return runner.run(() -> planning.monthDates(month));
    }

    @Tool(description = "Save the day a month starts on, when the owner says pay day moved. It changes that month "
            + "only, unless everyMonth is true, which changes the usual start day.",
            annotations = @Tool.Annotations(title = "Set a month's start day", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse setMonthStart(
            @ToolArg(description = "Month as yyyy-MM. Leave out for the current month", required = false) String month,
            @ToolArg(description = "Day of the calendar month it starts on, 1 to 28") Integer day,
            @ToolArg(description = "true when every month starts on this day", required = false) Boolean everyMonth) {
        return runner.run(() -> planning.setMonthStart(month, day, everyMonth));
    }
}
