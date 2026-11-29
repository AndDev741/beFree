package org.beFree.assistant;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.beFree.auth.CurrentUser;
import jakarta.transaction.Transactional;
import org.beFree.budget.BudgetService;
import org.beFree.category.Category;
import org.beFree.calendar.MonthCycle;
import org.beFree.goal.Goal;
import org.beFree.goal.GoalService;
import org.jboss.logging.Logger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * Planning half of the assistant: monthly budgets per category and savings
 * goals. Same contract as {@link FinanceTools}: plain text back, errors as
 * text the model can act on, every tool transactional.
 */
@ApplicationScoped
public class PlanningTools {

    @Inject
    MonthCycle cycle;

    private static final Logger LOG = Logger.getLogger(PlanningTools.class);
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000");

    @Inject
    BudgetService budgets;

    @Inject
    GoalService goals;

    @Inject
    CurrentUser currentUser;

    @Inject
    ConversationContext context;

    @Tool("Set or change the monthly spending limit for a category")
    @Transactional
    public String setBudget(@P("Existing category name") String categoryName,
                            @P("Limit in EUR, positive") BigDecimal limitAmount,
                            @P("Month as yyyy-MM, or null for the current month") String month) {
        LOG.infof("tool setBudget(%s, %s, %s)", categoryName, limitAmount, month);
        var category = Category.findByName(categoryName == null ? "" : categoryName.trim());
        if (category.isEmpty()) {
            return "ERROR: category '" + categoryName + "' does not exist. Call listCategories, or createCategory first.";
        }
        if (limitAmount == null || limitAmount.signum() <= 0 || limitAmount.compareTo(MAX_AMOUNT) > 0) {
            return "ERROR: limit must be a positive, plausible amount";
        }
        YearMonth ym;
        try {
            ym = parseMonth(month);
        } catch (DateTimeParseException e) {
            return "ERROR: month must be yyyy-MM";
        }
        var budget = budgets.set(category.get(), ym, limitAmount.setScale(2, java.math.RoundingMode.HALF_UP));
        return "Budget for %s in %s set to %s %s.".formatted(
                category.get().name, ym, budget.limitAmount, budget.currency);
    }

    @Tool("Remove a category's budget for a month")
    @Transactional
    public String removeBudget(@P("Existing category name") String categoryName,
                               @P("Month as yyyy-MM, or null for the current month") String month) {
        LOG.infof("tool removeBudget(%s, %s)", categoryName, month);
        var category = Category.findByName(categoryName == null ? "" : categoryName.trim());
        if (category.isEmpty()) {
            return "ERROR: category '" + categoryName + "' does not exist";
        }
        YearMonth ym;
        try {
            ym = parseMonth(month);
        } catch (DateTimeParseException e) {
            return "ERROR: month must be yyyy-MM";
        }
        return budgets.remove(category.get(), ym)
                ? "Removed the %s budget for %s.".formatted(category.get().name, ym)
                : "There was no budget for %s in %s.".formatted(category.get().name, ym);
    }

    @Tool("Budget status for a month: limit, spent and remaining per category")
    @Transactional
    public String budgetStatus(@P("Month as yyyy-MM, or null for the current month") String month) {
        LOG.infof("tool budgetStatus(%s)", month);
        YearMonth ym;
        try {
            ym = parseMonth(month);
        } catch (DateTimeParseException e) {
            return "ERROR: month must be yyyy-MM";
        }
        List<BudgetService.Status> statuses = budgets.status(ym);
        if (statuses.isEmpty()) {
            return "No budgets set for " + ym + ". Use setBudget to create one.";
        }
        StringBuilder out = new StringBuilder("Budgets for ").append(ym).append(" (EUR):\n");
        BigDecimal totalLimit = BigDecimal.ZERO;
        BigDecimal totalSpent = BigDecimal.ZERO;
        for (BudgetService.Status s : statuses) {
            totalLimit = totalLimit.add(s.limitAmount());
            totalSpent = totalSpent.add(s.spent());
            out.append("- %s: spent %s of %s, %s %s".formatted(
                    s.category(), s.spent(), s.limitAmount(),
                    s.overspent() ? "over by" : "left",
                    s.remaining().abs()));
            Integer percent = s.percentUsed();
            if (percent != null) {
                out.append(" (").append(percent).append("%)");
            }
            out.append('\n');
        }
        out.append("Total: spent %s of %s, %s %s".formatted(
                totalSpent, totalLimit,
                totalSpent.compareTo(totalLimit) > 0 ? "over by" : "left",
                totalLimit.subtract(totalSpent).abs()));
        return out.toString();
    }

    @Tool("Create a savings goal (money set aside for the future, not spending)")
    @Transactional
    public String createGoal(@P("Goal name, e.g. 'Férias'") String name,
                             @P("Target amount in EUR") BigDecimal target,
                             @P("Target date as yyyy-MM-dd, or null") String targetDate,
                             @P("Short description, or null") String description,
                             @P("Amount already saved for this before today, or null. Does not count as money set aside this month") BigDecimal alreadySaved) {
        LOG.infof("tool createGoal(%s, %s, %s, already=%s)", name, target, targetDate, alreadySaved);
        if (name == null || name.isBlank()) {
            return "ERROR: name is required";
        }
        if (target == null || target.signum() <= 0 || target.compareTo(MAX_AMOUNT) > 0) {
            return "ERROR: target must be a positive, plausible amount";
        }
        String clean = name.trim();
        var taken = Goal.findByName(clean);
        if (taken.isPresent()) {
            return taken.get().archivedOn != null
                    ? "A goal named '" + clean + "' already exists in the archive. Unarchive it with unarchiveGoal, or pick another name."
                    : "A goal named '" + clean + "' already exists.";
        }
        Goal goal = new Goal();
        goal.name = clean;
        goal.target = target.setScale(2, java.math.RoundingMode.HALF_UP);
        goal.description = description == null || description.isBlank() ? null : description.trim();
        if (alreadySaved != null) {
            if (alreadySaved.signum() < 0 || alreadySaved.compareTo(MAX_AMOUNT) > 0) {
                return "ERROR: the amount already saved must be zero or a plausible positive value";
            }
            if (alreadySaved.compareTo(goal.target) > 0) {
                return "ERROR: already saved is more than the target; raise the target instead";
            }
            goal.initialAmount = alreadySaved.setScale(2, java.math.RoundingMode.HALF_UP);
        }
        if (targetDate != null && !targetDate.isBlank()) {
            try {
                goal.targetDate = LocalDate.parse(targetDate.trim());
            } catch (DateTimeParseException e) {
                return "ERROR: target date must be yyyy-MM-dd";
            }
        }
        goal.owner = currentUser.name();
        goal.persist();
        goals.stampIfReached(goal);
        return "Created goal '%s': target %s EUR%s%s.".formatted(
                goal.name, goal.target,
                goal.targetDate == null ? "" : " by " + goal.targetDate,
                goal.initialAmount.signum() > 0 ? ", starting with " + goal.initialAmount + " EUR already saved" : "");
    }

    @Tool("Put money into a savings goal, or take it back out with a negative amount")
    @Transactional
    public String contributeToGoal(@P("Existing goal name") String goalName,
                                   @P("Amount in EUR; negative withdraws") BigDecimal amount,
                                   @P("Leave null when it happened today; yyyy-MM-dd only for another day the user named") String date,
                                   @P("Short note, or null") String note) {
        LOG.infof("tool contributeToGoal(%s, %s, %s)", goalName, amount, date);
        var goal = Goal.findByName(goalName == null ? "" : goalName.trim());
        if (goal.isEmpty()) {
            return "ERROR: goal '" + goalName + "' does not exist. Call goalProgress to see the goals, or createGoal.";
        }
        if (amount == null || amount.signum() == 0 || amount.abs().compareTo(MAX_AMOUNT) > 0) {
            return "ERROR: amount must be a non-zero, plausible value";
        }
        LocalDate when;
        try {
            when = (date == null || date.isBlank()) ? context.today() : LocalDate.parse(date.trim());
        } catch (DateTimeParseException e) {
            return "ERROR: date must be yyyy-MM-dd";
        }
        try {
            goals.contribute(goal.get(), amount.setScale(2, java.math.RoundingMode.HALF_UP), when,
                    note == null || note.isBlank() ? null : note.trim());
        } catch (IllegalArgumentException e) {
            return "ERROR: " + e.getMessage();
        }
        BigDecimal saved = goals.saved(goal.get());
        var progress = new GoalService.Progress(goal.get(), saved);
        return "%s %s EUR %s '%s' on %s. Saved %s of %s%s.".formatted(
                amount.signum() > 0 ? "Added" : "Took", amount.abs(),
                amount.signum() > 0 ? "to" : "from", goal.get().name, context.label(when),
                saved, goal.get().target,
                progress.percent() == null ? "" : " (" + progress.percent() + "%)");
    }

    @Tool("Progress of every savings goal still in play: saved, target, and what to put aside per month. Archived goals are left out unless includeArchived is true")
    @Transactional
    public String goalProgress(@P("true to also list archived goals, when the user asks about finished or archived ones; otherwise null") Boolean includeArchived) {
        LOG.infof("tool goalProgress(includeArchived=%s)", includeArchived);
        List<GoalService.Progress> all = goals.progress();
        List<GoalService.Progress> archived = Boolean.TRUE.equals(includeArchived) ? goals.archive() : List.of();
        if (all.isEmpty() && archived.isEmpty()) {
            long hidden = Goal.count("archivedOn is not null");
            return hidden == 0
                    ? "No goals yet. Use createGoal to start one."
                    : "No active goals. %d archived; call goalProgress with includeArchived to see them.".formatted(hidden);
        }
        LocalDate today = context.today();
        StringBuilder out = new StringBuilder(all.isEmpty() ? "No active goals.\n" : "Goals (EUR):\n");
        for (GoalService.Progress p : all) {
            out.append("- %s: %s of %s".formatted(p.goal().name, p.saved(), p.goal().target));
            if (p.percent() != null) {
                out.append(" (").append(p.percent()).append("%)");
            }
            if (p.reached()) {
                out.append(p.goal().achievedOn != null ? ", reached on " + p.goal().achievedOn : ", reached");
                if (p.spent().signum() > 0) {
                    out.append(", %s already spent from it".formatted(p.spent()));
                }
            } else if (p.goal().targetDate != null) {
                out.append(", %s left, %s months to go, put aside %s per month".formatted(
                        p.remaining(), p.monthsLeft(today), p.perMonth(today)));
            } else {
                out.append(", ").append(p.remaining()).append(" left");
            }
            out.append('\n');
        }
        if (!archived.isEmpty()) {
            out.append("Archived goals (EUR):\n");
            for (GoalService.Progress p : archived) {
                // Report what went in. Once a goal has been spent, its balance
                // says little about what was saved
                out.append("- %s: target %s, %s put in".formatted(
                        p.goal().name, p.goal().target, p.saved().add(p.spent())));
                if (p.spent().signum() > 0) {
                    out.append(", %s spent from it".formatted(p.spent()));
                }
                if (p.saved().signum() != 0) {
                    out.append(", %s still in it".formatted(p.saved()));
                }
                out.append(p.goal().achievedOn != null ? ", reached on " + p.goal().achievedOn
                        : p.reached() ? ", reached" : ", not reached");
                out.append(", archived on ").append(p.goal().archivedOn).append('\n');
            }
        }
        return out.toString().trim();
    }

    @Tool("Mark a savings goal as reached, or put it back to still saving. A reached goal stops asking for monthly contributions even while it is being spent")
    @Transactional
    public String markGoalAchieved(@P("Existing goal name") String goalName,
                                   @P("true when it is done, false to start saving for it again") Boolean achieved) {
        LOG.infof("tool markGoalAchieved(%s, %s)", goalName, achieved);
        var found = Goal.findByName(goalName == null ? "" : goalName.trim());
        if (found.isEmpty()) {
            return "ERROR: goal '" + goalName + "' does not exist. Call goalProgress to see the goals.";
        }
        Goal goal = found.get();
        goals.achieved(goal, !Boolean.FALSE.equals(achieved));
        return goal.achievedOn != null
                ? "'%s' is marked as reached on %s. It will not ask for monthly contributions any more.".formatted(goal.name, goal.achievedOn)
                : "'%s' is back to saving.".formatted(goal.name);
    }

    @Tool("Archive a savings goal the user is done with, reached or not. It leaves the active goals and stops asking for money, but keeps its contributions and what it paid for. Use this, not deleteGoal, when the user wants to keep a record")
    @Transactional
    public String archiveGoal(@P("Existing goal name") String goalName) {
        LOG.infof("tool archiveGoal(%s)", goalName);
        var found = Goal.findByName(goalName == null ? "" : goalName.trim());
        if (found.isEmpty()) {
            return "ERROR: goal '" + goalName + "' does not exist. Call goalProgress to see the goals.";
        }
        Goal goal = found.get();
        if (goal.archivedOn != null) {
            return "'%s' was already archived on %s.".formatted(goal.name, goal.archivedOn);
        }
        goals.archived(goal, true);
        BigDecimal left = goals.saved(goal);
        return "Archived '%s' on %s, %s.%s".formatted(
                goal.name, goal.archivedOn,
                goal.achievedOn != null ? "reached on " + goal.achievedOn : "not reached",
                left.signum() != 0
                        ? " It still holds %s EUR; to spend it or take it out, unarchive it first.".formatted(left)
                        : "");
    }

    @Tool("Bring an archived savings goal back to the active goals, when it was archived by mistake or the user wants to save for it again")
    @Transactional
    public String unarchiveGoal(@P("Archived goal name") String goalName) {
        LOG.infof("tool unarchiveGoal(%s)", goalName);
        var found = Goal.findByName(goalName == null ? "" : goalName.trim());
        if (found.isEmpty()) {
            return "ERROR: goal '" + goalName + "' does not exist. Call goalProgress with includeArchived to see the archived goals.";
        }
        Goal goal = found.get();
        if (goal.archivedOn == null) {
            return "'%s' is not archived.".formatted(goal.name);
        }
        goals.archived(goal, false);
        return "'%s' is back among the active goals.".formatted(goal.name);
    }

    @Tool("Delete a savings goal and its contributions")
    @Transactional
    public String deleteGoal(@P("Existing goal name") String goalName) {
        LOG.infof("tool deleteGoal(%s)", goalName);
        var goal = Goal.findByName(goalName == null ? "" : goalName.trim());
        if (goal.isEmpty()) {
            return "ERROR: goal '" + goalName + "' does not exist";
        }
        BigDecimal saved = goals.saved(goal.get());
        // Expenses paid out of it stay, as ordinary expenses of their months
        long released = org.beFree.transaction.Transaction.update("goal = null where goal = ?1", goal.get());
        long removed = org.beFree.goal.GoalContribution.delete("goal", goal.get());
        String name = goal.get().name;
        goal.get().delete();
        return "Deleted goal '%s' and %d contributions (%s EUR were set aside)%s.".formatted(
                name, removed, saved,
                released > 0 ? ", and %d expense(s) paid from it went back to their months".formatted(released) : "");
    }

    @Tool("Which days a month covers. The user's months follow their pay cycle, so a month labelled 2026-12 may start in late November")
    @Transactional
    public String monthDates(@P("Month as yyyy-MM, or null for the current month") String month) {
        LOG.infof("tool monthDates(%s)", month);
        YearMonth ym;
        try {
            ym = parseMonth(month);
        } catch (DateTimeParseException e) {
            return "ERROR: month must be yyyy-MM";
        }
        MonthCycle.Start start = cycle.startOf(ym);
        return "%s. %s. %s".formatted(span(ym),
                start.custom() ? "Its start day is set for this month only" : "It starts on the usual day",
                "Months start on day " + cycle.defaultStartDay() + " unless one is set for a single month.");
    }

    @Tool("Save the day a month starts on, when the user says so ('este mês começou dia 27'). "
            + "By default it changes only that month; everyMonth true changes the usual start day instead")
    @Transactional
    public String setMonthStart(@P("Month as yyyy-MM, or null for the current month") String month,
                                @P("Day of the calendar month it starts on, 1 to 28. For a month starting on 27 Nov, pass 27") Integer day,
                                @P("true when the user says every month starts on this day; otherwise null") Boolean everyMonth) {
        LOG.infof("tool setMonthStart(%s, %s, everyMonth=%s)", month, day, everyMonth);
        if (day == null) {
            return "ERROR: day is required";
        }
        YearMonth ym;
        try {
            ym = parseMonth(month);
        } catch (DateTimeParseException e) {
            return "ERROR: month must be yyyy-MM";
        }
        try {
            if (Boolean.TRUE.equals(everyMonth)) {
                cycle.defaultStartDay(day);
                String current = span(context.currentMonth());
                return "Months now start on day %d. %s%s".formatted(day, current,
                        cycle.startOf(context.currentMonth()).custom() ? " (this month keeps its own start day)." : ".");
            }
            cycle.startOf(ym, day);
        } catch (IllegalArgumentException e) {
            return "ERROR: " + e.getMessage();
        }
        return "Saved. %s. The month before, %s, now ends on %s.".formatted(
                span(ym), ym.minusMonths(1), cycle.range(ym.minusMonths(1)).to().minusDays(1));
    }

    /** "2026-12 runs from 2026-11-26 to 2026-12-24". */
    private String span(YearMonth month) {
        var range = cycle.range(month);
        return "%s runs from %s to %s".formatted(month, range.from(), range.to().minusDays(1));
    }

    private YearMonth parseMonth(String month) {
        return (month == null || month.isBlank())
                ? context.currentMonth()
                : YearMonth.parse(month.trim());
    }
}
