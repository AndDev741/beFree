package org.beFree.assistant;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.beFree.auth.CurrentUser;
import jakarta.transaction.Transactional;
import org.beFree.budget.BudgetService;
import org.beFree.category.Category;
import org.beFree.transaction.NewTransaction;
import org.beFree.transaction.Source;
import org.beFree.calendar.MonthCycle;
import org.beFree.transaction.Transaction;
import org.beFree.transaction.TransactionService;
import org.beFree.transaction.TransactionType;
import org.jboss.logging.Logger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What the assistant can do. Every method returns plain text the model reads
 * back; errors are returned as text too so the model can recover or ask.
 *
 * Every tool, reads included, is @Transactional: a transactional call gets its
 * own Hibernate session, so a read right after a write in the same turn sees
 * the committed row instead of a stale instance cached in the request session.
 */
@ApplicationScoped
public class FinanceTools {

    @Inject
    MonthCycle cycle;

    private static final Logger LOG = Logger.getLogger(FinanceTools.class);
    /** Sanity ceiling: a personal ledger has no single 1,000,000 EUR line; anything above is a mis-parse. */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000");

    @Inject
    TransactionService transactions;

    @Inject
    ConversationContext context;

    @Inject
    CurrentUser currentUser;

    @Inject
    BudgetService budgets;

    /** At this share of a budget the user wants to hear what is left after each expense. */
    private static final int BUDGET_WARNING_PERCENT = 80;

    @Tool("Record one expense or income. Call it once per item: '50 lidl e 12 gasolina' means two calls. "
            + "The result spells out the day saved and, for an expense, how its category's budget stands this month.")
    @Transactional
    public String recordTransaction(
            @P("Positive amount in EUR, e.g. 12.50") BigDecimal amount,
            @P("EXPENSE or INCOME") TransactionType type,
            @P("Short description; null if the user gave none") String description,
            @P("Name of an existing category, or null to leave uncategorised") String categoryName,
            @P("Leave null when it happened today. Only for another day the user named (ontem, dia 20) or a document row's own date: yyyy-MM-dd. Never copy a date from earlier messages") String date,
            @P("Name of a savings goal this expense was paid out of, or null when it came out of this month's money") String fromGoal) {

        LOG.infof("tool recordTransaction(amount=%s, type=%s, description=%s, category=%s, date=%s, fromGoal=%s)",
                amount, type, description, categoryName, date, fromGoal);
        if (amount == null || amount.signum() <= 0) {
            return "ERROR: amount must be a positive number";
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            return "ERROR: amount " + amount + " is implausibly large for one transaction; re-read the message and ask the user if unsure";
        }
        if (amount.scale() > 2) {
            amount = amount.setScale(2, java.math.RoundingMode.HALF_UP);
        }

        Long categoryId = null;
        if (categoryName != null && !categoryName.isBlank()) {
            var category = Category.findByName(categoryName.trim());
            if (category.isEmpty()) {
                return "ERROR: category '" + categoryName + "' does not exist. Call listCategories, or createCategory if the user wants a new one.";
            }
            categoryId = category.get().id;
        }

        LocalDate occurredOn;
        try {
            occurredOn = (date == null || date.isBlank()) ? context.today() : LocalDate.parse(date.trim());
        } catch (DateTimeParseException e) {
            return "ERROR: date must be yyyy-MM-dd";
        }

        Long goalId = null;
        if (fromGoal != null && !fromGoal.isBlank()) {
            var goal = org.beFree.goal.Goal.findByName(fromGoal.trim());
            if (goal.isEmpty()) {
                return "ERROR: goal '" + fromGoal + "' does not exist. Call goalProgress to see the goals.";
            }
            goalId = goal.get().id;
        }

        var scope = context.current();
        Transaction t;
        try {
            t = transactions.record(new NewTransaction(
                    amount, type, null, occurredOn, description, categoryId, goalId,
                    scope.map(ConversationContext.Scope::source).orElse(Source.MANUAL),
                    context.nextExternalId(),
                    scope.map(ConversationContext.Scope::rawInput).orElse(null)));
        } catch (IllegalArgumentException e) {
            return "ERROR: " + e.getMessage();
        } catch (Exception e) {
            // Never let a raw persistence error reach the model; it can only act on text
            LOG.warnf(e, "recordTransaction failed");
            return "ERROR: could not save the transaction (" + e.getClass().getSimpleName() + ")";
        }
        LOG.infof("Recorded transaction #%d via assistant (%s %s %s)", t.id, t.type, t.amount, t.currency);
        StringBuilder out = new StringBuilder("Recorded #%d: %s %s %s on %s%s%s".formatted(
                t.id, t.type, t.amount, t.currency, context.label(t.occurredOn),
                t.category != null ? " in category " + t.category.name : ", uncategorised",
                t.goal != null ? ", paid out of '" + t.goal.name + "'" : ""));
        if (date != null && !date.isBlank() && !t.occurredOn.equals(context.today())
                && !Days.namesADay(scope.map(ConversationContext.Scope::rawInput).orElse(null))
                && context.firstDateNote()) {
            out.append("\nCheck: that is not today, and the user's message names no day. Keep it only if the user "
                    + "or a document they sent gave this date; otherwise fix it now with updateTransaction.");
        }
        budgetLine(t).ifPresent(line -> out.append('\n').append(line));
        return out.toString();
    }

    /**
     * How the expense's category stands against its budget in the month the
     * expense falls in. The model used to work this out from old numbers in its
     * memory and got it wrong; handing it the figure, and whether it is worth
     * saying, leaves it nothing to compute.
     */
    private Optional<String> budgetLine(Transaction t) {
        if (t.type != TransactionType.EXPENSE || t.category == null) {
            return Optional.empty();
        }
        if (t.goal != null) {
            return Optional.of("Paid out of a goal, so it does not count against any budget. Say nothing about budgets.");
        }
        YearMonth month = cycle.monthOf(t.occurredOn);
        String category = t.category.name;
        return Optional.of(budgets.status(month).stream()
                .filter(s -> s.category().equals(category))
                .findFirst()
                .map(s -> {
                    Integer percent = s.percentUsed();
                    boolean high = s.overspent() || (percent != null && percent >= BUDGET_WARNING_PERCENT);
                    // An old month's budget is history: rows of an imported statement should not each raise it
                    boolean thisMonth = month.equals(context.currentMonth());
                    return "Budget %s for %s: spent %s of %s, %s %s%s. %s".formatted(
                            category, month, s.spent(), s.limitAmount(),
                            s.overspent() ? "over by" : "left", s.remaining().abs(),
                            percent != null ? " (" + percent + "%)" : "",
                            !thisMonth ? "Not the current month: do not mention the budget."
                                    : high ? "Tell the user what is left (or how far over), with these numbers."
                                    : "Below " + BUDGET_WARNING_PERCENT + "%: do not mention the budget.");
                })
                .orElse("No budget for %s in %s. Say nothing about budgets.".formatted(category, month)));
    }

    @Tool("List every existing category name")
    @Transactional
    public String listCategories() {
        LOG.info("tool listCategories()");
        List<Category> all = Category.listAll(Sort.by("name"));
        if (all.isEmpty()) {
            return "No categories exist yet.";
        }
        return String.join(", ", all.stream().map(c -> c.name).toList());
    }

    @Tool("Create a new category")
    @Transactional
    public String createCategory(@P("Category name") String name) {
        LOG.infof("tool createCategory(%s)", name);
        if (name == null || name.isBlank()) {
            return "ERROR: name is required";
        }
        String clean = name.trim();
        if (Category.findByName(clean).isPresent()) {
            return "Category '" + clean + "' already exists.";
        }
        Category c = new Category();
        c.name = clean;
        c.owner = currentUser.name();
        c.persist();
        return "Created category '" + clean + "'.";
    }

    @Tool("Monthly summary: expenses by category, total income, total expenses and balance")
    @Transactional
    public String monthlySummary(@P("Month as yyyy-MM, or null for the current month") String month) {
        LOG.infof("tool monthlySummary(%s)", month);
        YearMonth ym;
        try {
            ym = (month == null || month.isBlank()) ? context.currentMonth() : YearMonth.parse(month.trim());
        } catch (DateTimeParseException e) {
            return "ERROR: month must be yyyy-MM";
        }
        List<Object[]> rows = Transaction.getEntityManager().createQuery(
                        "select c.name, t.type, sum(t.amount) from Transaction t left join t.category c "
                                + "where t.occurredOn >= :from and t.occurredOn < :to group by c.name, t.type",
                        Object[].class)
                .setParameter("from", cycle.range(ym).from())
                .setParameter("to", cycle.range(ym).to())
                .getResultList();
        if (rows.isEmpty()) {
            return "No transactions in " + ym + ".";
        }

        Map<String, BigDecimal> expenses = new LinkedHashMap<>();
        BigDecimal income = BigDecimal.ZERO;
        BigDecimal spent = BigDecimal.ZERO;
        for (Object[] r : rows) {
            String category = r[0] == null ? "(uncategorised)" : (String) r[0];
            BigDecimal sum = (BigDecimal) r[2];
            if (r[1] == TransactionType.INCOME) {
                income = income.add(sum);
            } else {
                spent = spent.add(sum);
                expenses.merge(category, sum, BigDecimal::add);
            }
        }
        StringBuilder out = new StringBuilder("Summary for ").append(ym).append(" (EUR):\n");
        expenses.entrySet().stream()
                .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                .forEach(e -> out.append("- ").append(e.getKey()).append(": ").append(e.getValue()).append('\n'));
        out.append("Total expenses: ").append(spent).append('\n');
        out.append("Total income: ").append(income).append('\n');
        out.append("Balance: ").append(income.subtract(spent));
        return out.toString();
    }

    @Tool("List a month's transactions, newest first")
    @Transactional
    public String listTransactions(
            @P("Month as yyyy-MM, or null for the current month") String month,
            @P("Maximum number of rows, or null for 10") Integer limit) {
        LOG.infof("tool listTransactions(%s, %s)", month, limit);
        YearMonth ym;
        try {
            ym = (month == null || month.isBlank()) ? context.currentMonth() : YearMonth.parse(month.trim());
        } catch (DateTimeParseException e) {
            return "ERROR: month must be yyyy-MM";
        }
        int max = (limit == null || limit <= 0) ? 10 : Math.min(limit, 200);
        var range = cycle.range(ym);
        List<Transaction> list = Transaction.between(range.from(), range.to());
        if (list.isEmpty()) {
            return "No transactions in " + ym + ".";
        }
        StringBuilder out = new StringBuilder();
        list.stream().limit(max).forEach(t -> out.append("#%d %s %s %s %s%s%n".formatted(
                t.id, t.occurredOn, t.type, t.amount,
                t.description != null ? t.description : "(no description)",
                t.category != null ? " [" + t.category.name + "]" : "")));
        return out.toString().trim();
    }

    @Tool("Change the category of an existing transaction")
    @Transactional
    public String setCategory(@P("Transaction id") long transactionId, @P("Existing category name") String categoryName) {
        LOG.infof("tool setCategory(#%d, %s)", transactionId, categoryName);
        Transaction t = Transaction.findById(transactionId);
        if (t == null) {
            return "ERROR: transaction #" + transactionId + " not found";
        }
        var category = Category.findByName(categoryName == null ? "" : categoryName.trim());
        if (category.isEmpty()) {
            return "ERROR: category '" + categoryName + "' does not exist";
        }
        t.category = category.get();
        return "Transaction #%d is now in category %s.".formatted(t.id, t.category.name);
    }

    @Tool("Rename an existing category; transactions keep pointing at it")
    @Transactional
    public String renameCategory(@P("Current name") String currentName, @P("New name") String newName) {
        LOG.infof("tool renameCategory(%s -> %s)", currentName, newName);
        if (newName == null || newName.isBlank()) {
            return "ERROR: new name is required";
        }
        var category = Category.findByName(currentName == null ? "" : currentName.trim());
        if (category.isEmpty()) {
            return "ERROR: category '" + currentName + "' does not exist";
        }
        String clean = newName.trim();
        var clash = Category.findByName(clean);
        if (clash.isPresent() && !clash.get().id.equals(category.get().id)) {
            return "ERROR: a category named '" + clean + "' already exists; use deleteCategory with moveToCategory to merge them";
        }
        String old = category.get().name;
        category.get().name = clean;
        return "Renamed category '" + old + "' to '" + clean + "'.";
    }

    @Tool("Delete a category. Its transactions move to moveToCategory, or become uncategorised when that is null")
    @Transactional
    public String deleteCategory(@P("Category to delete") String name,
                                 @P("Existing category to move its transactions to, or null") String moveToCategory) {
        LOG.infof("tool deleteCategory(%s, moveTo=%s)", name, moveToCategory);
        var category = Category.findByName(name == null ? "" : name.trim());
        if (category.isEmpty()) {
            return "ERROR: category '" + name + "' does not exist";
        }
        Category target = null;
        if (moveToCategory != null && !moveToCategory.isBlank()) {
            var found = Category.findByName(moveToCategory.trim());
            if (found.isEmpty()) {
                return "ERROR: target category '" + moveToCategory + "' does not exist";
            }
            target = found.get();
            if (target.id.equals(category.get().id)) {
                return "ERROR: cannot move a category's transactions into itself";
            }
        }
        List<Transaction> affected = Transaction.list("category", category.get());
        for (Transaction t : affected) {
            t.category = target;
        }
        long moved = affected.size();
        String deletedName = category.get().name;
        category.get().delete();
        return "Deleted category '%s'; %d transactions %s.".formatted(deletedName, moved,
                target == null ? "are now uncategorised" : "moved to '" + target.name + "'");
    }

    @Tool("Edit an existing transaction's amount, description or date; null leaves a field unchanged")
    @Transactional
    public String updateTransaction(@P("Transaction id") long transactionId,
                                    @P("New positive amount, or null") BigDecimal amount,
                                    @P("New description, or null") String description,
                                    @P("New date yyyy-MM-dd, or null to keep it") String date) {
        LOG.infof("tool updateTransaction(#%d, amount=%s, description=%s, date=%s)", transactionId, amount, description, date);
        Transaction t = Transaction.findById(transactionId);
        if (t == null) {
            return "ERROR: transaction #" + transactionId + " not found";
        }
        if (amount != null) {
            if (amount.signum() <= 0 || amount.compareTo(MAX_AMOUNT) > 0) {
                return "ERROR: amount must be positive and plausible";
            }
            t.amount = amount.setScale(2, java.math.RoundingMode.HALF_UP);
        }
        if (description != null && !description.isBlank()) {
            t.description = description.trim();
        }
        if (date != null && !date.isBlank()) {
            try {
                t.occurredOn = LocalDate.parse(date.trim());
            } catch (DateTimeParseException e) {
                return "ERROR: date must be yyyy-MM-dd";
            }
        }
        return "Updated #%d: %s %s %s on %s%s".formatted(t.id, t.type, t.amount, t.currency, context.label(t.occurredOn),
                t.category != null ? " in category " + t.category.name : "");
    }

    @Tool("Delete a transaction, for example to undo a mistake")
    @Transactional
    public String deleteTransaction(@P("Transaction id") long transactionId) {
        LOG.infof("tool deleteTransaction(#%d)", transactionId);
        Transaction t = Transaction.findById(transactionId);
        if (t == null) {
            return "ERROR: transaction #" + transactionId + " not found";
        }
        String summary = "#%d %s %s %s".formatted(t.id, t.type, t.amount, t.description != null ? t.description : "");
        t.delete();
        return "Deleted " + summary;
    }
}
