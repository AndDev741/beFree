package org.beFree.budget;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.beFree.assistant.ConversationContext;
import org.beFree.goal.GoalContribution;
import org.beFree.assistant.FinanceTools;
import org.beFree.assistant.PlanningTools;
import org.beFree.calendar.MonthCycle;
import org.beFree.transaction.Source;
import org.beFree.transaction.Transaction;
import org.beFree.transaction.TransactionType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
class BudgetAndGoalToolsTest {

    @Inject
    PlanningTools planning;

    @Inject
    FinanceTools finance;

    @Inject
    ConversationContext context;

    @Inject
    MonthCycle cycle;

    @AfterEach
    void closeContext() {
        context.close();
    }

    @Test
    void budgetTracksSpendingRecordedAfterwards() {
        finance.createCategory("Mercado");
        assertTrue(planning.setBudget("Mercado", new BigDecimal("300"), "2026-10").contains("300.00"));

        String empty = planning.budgetStatus("2026-10");
        assertTrue(empty.contains("spent 0 of 300.00"), empty);

        context.open(Source.WHATSAPP, "wamid.BUD1", "compras");
        finance.recordTransaction(new BigDecimal("120.50"), TransactionType.EXPENSE, "Lidl", "Mercado", "2026-10-03", null);
        finance.recordTransaction(new BigDecimal("60"), TransactionType.EXPENSE, "Pingo Doce", "Mercado", "2026-10-09", null);

        String status = planning.budgetStatus("2026-10");
        assertTrue(status.contains("spent 180.50 of 300.00"), status);
        assertTrue(status.contains("left 119.50"), status);
        assertTrue(status.contains("(60%)"), status);
    }

    @Test
    void overspendingIsReportedAsOver() {
        finance.createCategory("Restaurantes");
        planning.setBudget("Restaurantes", new BigDecimal("50"), "2026-11");

        context.open(Source.WHATSAPP, "wamid.BUD2", "jantar");
        finance.recordTransaction(new BigDecimal("80"), TransactionType.EXPENSE, "sushi", "Restaurantes", "2026-11-04", null);

        String status = planning.budgetStatus("2026-11");
        assertTrue(status.contains("over by 30.00"), status);
    }

    @Test
    void budgetsAreOnePerCategoryAndMonth() {
        finance.createCategory("Transporte");
        planning.setBudget("Transporte", new BigDecimal("40"), "2026-12");
        planning.setBudget("Transporte", new BigDecimal("55"), "2026-12");

        // Scoped to its own category: a global count is at the mercy of every other test
        assertEquals(1, Budget.count("period = ?1 and category.name = ?2",
                java.time.YearMonth.of(2026, 12).atDay(1), "Transporte"));
        assertTrue(planning.budgetStatus("2026-12").contains("of 55.00"));

        assertTrue(planning.removeBudget("Transporte", "2026-12").startsWith("Removed"));
        assertTrue(planning.removeBudget("Transporte", "2026-12").startsWith("There was no budget"));
        assertTrue(planning.setBudget("Inexistente", new BigDecimal("10"), null).startsWith("ERROR"));
        assertTrue(planning.setBudget("Transporte", new BigDecimal("-5"), null).startsWith("ERROR"));
        assertTrue(planning.setBudget("Transporte", new BigDecimal("10"), "dezembro").startsWith("ERROR"));
    }

    @Test
    void goalAccumulatesContributionsAndPacesByDate() {
        assertTrue(planning.createGoal("Férias", new BigDecimal("1200"), "2027-03-01", "Viagem", null).startsWith("Created goal"));
        assertTrue(planning.createGoal("Férias", new BigDecimal("500"), null, null, null).contains("already exists"));

        assertTrue(planning.contributeToGoal("Férias", new BigDecimal("200"), "2026-09-15", "setembro").contains("Saved 200.00 of 1200.00"));
        assertTrue(planning.contributeToGoal("Férias", new BigDecimal("100"), "2026-10-15", null).contains("Saved 300.00"));
        assertTrue(planning.contributeToGoal("Férias", new BigDecimal("-50"), "2026-10-20", "imprevisto").contains("Saved 250.00"));

        String progress = planning.goalProgress(null);
        assertTrue(progress.contains("Férias: 250.00 of 1200.00"), progress);
        assertTrue(progress.contains("(21%)"), progress);
        assertTrue(progress.contains("950.00 left"), progress);
        assertTrue(progress.contains("per month"), progress);

        assertTrue(planning.contributeToGoal("Inexistente", BigDecimal.TEN, null, null).startsWith("ERROR"));
        assertTrue(planning.contributeToGoal("Férias", BigDecimal.ZERO, null, null).startsWith("ERROR"));
    }

    @Test
    void aGoalCanStartWithMoneyThatIsAlreadyPutBy() {
        assertTrue(planning.createGoal("Cofrinho", new BigDecimal("800"), null, null, new BigDecimal("300"))
                .contains("300"));
        assertTrue(planning.goalProgress(null).contains("- Cofrinho: 300.00 of 800.00"));

        // Nothing was set aside, so nothing may show up as a contribution
        assertEquals(0, GoalContribution.count("goal.name", "Cofrinho"));

        assertTrue(planning.createGoal("Impossível", new BigDecimal("100"), null, null, new BigDecimal("500"))
                .startsWith("ERROR"));
    }

    @Test
    void reachedGoalStopsAskingForMonthlyContributions() {
        planning.createGoal("Fundo", new BigDecimal("100"), "2026-12-01", null, null);
        planning.contributeToGoal("Fundo", new BigDecimal("100"), "2026-09-01", null);

        // Scoped to this goal's own line: the listing is global and other tests add goals.
        String fundoLine = planning.goalProgress(null).lines()
                .filter(l -> l.startsWith("- Fundo:"))
                .findFirst().orElseThrow();
        assertTrue(fundoLine.contains("100.00 of 100.00"), fundoLine);
        assertTrue(fundoLine.contains("reached"), fundoLine);
        assertFalse(fundoLine.contains("per month"), fundoLine);

        String deleted = planning.deleteGoal("Fundo");
        assertTrue(deleted.contains("1 contributions"), deleted);
        assertTrue(planning.deleteGoal("Fundo").startsWith("ERROR"));
    }

    /**
     * Done with a goal from the chat: it leaves the progress listing, keeps
     * its numbers for when they are asked for, and can be brought back.
     */
    @Test
    void aFinishedGoalIsArchivedFromTheChat() {
        planning.createGoal("Anos da Sofia", new BigDecimal("250"), null, null, null);
        planning.contributeToGoal("Anos da Sofia", new BigDecimal("250"), "2027-11-02", null);
        context.open(Source.WHATSAPP, "wamid.ARCH1", "festa");
        assertTrue(finance.recordTransaction(new BigDecimal("200"), TransactionType.EXPENSE, "festa", null,
                "2027-11-20", "Anos da Sofia").contains("paid out of 'Anos da Sofia'"));

        String archived = planning.archiveGoal("Anos da Sofia");
        assertTrue(archived.startsWith("Archived 'Anos da Sofia'"), archived);
        assertTrue(archived.contains("reached on"), archived);
        assertTrue(archived.contains("still holds 50.00"), archived);
        assertTrue(planning.archiveGoal("Anos da Sofia").contains("already archived"));

        assertFalse(planning.goalProgress(null).contains("Anos da Sofia"));
        String sofiaLine = planning.goalProgress(true).lines()
                .filter(l -> l.startsWith("- Anos da Sofia:"))
                .findFirst().orElseThrow();
        assertTrue(sofiaLine.contains("target 250.00, 250.00 put in, 200.00 spent from it, 50.00 still in it"), sofiaLine);
        assertTrue(sofiaLine.contains("reached on"), sofiaLine);
        assertTrue(sofiaLine.contains("archived on"), sofiaLine);

        // No more money in, and nothing new paid out of it, by name
        String contribution = planning.contributeToGoal("Anos da Sofia", BigDecimal.TEN, "2027-11-25", null);
        assertTrue(contribution.startsWith("ERROR") && contribution.contains("archived"), contribution);
        assertEquals(1, GoalContribution.count("goal.name", "Anos da Sofia"));
        String spend = finance.recordTransaction(new BigDecimal("20"), TransactionType.EXPENSE, "prenda", null,
                "2027-11-21", "Anos da Sofia");
        assertTrue(spend.startsWith("ERROR") && spend.contains("archived"), spend);
        assertEquals(0, Transaction.count("description", "prenda"));

        assertTrue(planning.createGoal("Anos da Sofia", new BigDecimal("300"), null, null, null).contains("in the archive"));

        assertTrue(planning.unarchiveGoal("Anos da Sofia").contains("back among the active goals"));
        assertTrue(planning.unarchiveGoal("Anos da Sofia").contains("is not archived"));
        assertTrue(planning.goalProgress(null).contains("- Anos da Sofia: 50.00 of 250.00"));
        assertTrue(planning.contributeToGoal("Anos da Sofia", BigDecimal.TEN, "2027-11-25", null).contains("Saved 60.00"));

        assertTrue(planning.archiveGoal("Inexistente").startsWith("ERROR"));
        assertTrue(planning.unarchiveGoal("Inexistente").startsWith("ERROR"));
        planning.deleteGoal("Anos da Sofia");
    }

    @Test
    void goalContributionsAreNotExpenses() {
        planning.createGoal("Reserva", new BigDecimal("500"), null, null, null);
        planning.contributeToGoal("Reserva", new BigDecimal("150"), "2026-08-05", null);

        String summary = finance.monthlySummary("2026-08");
        assertFalse(summary.contains("150"), summary);
    }

    @Test
    void anExpenseReportsItsBudgetAndWhetherToMentionIt() {
        finance.createCategory("Cafes");
        planning.setBudget("Cafes", new BigDecimal("100"), "2026-04");
        context.open(Source.WHATSAPP, "wamid.BUD4", "café", LocalDate.of(2026, 4, 10));

        String low = finance.recordTransaction(new BigDecimal("30"), TransactionType.EXPENSE, "café", "Cafes", null, null);
        assertTrue(low.contains("Budget Cafes for 2026-04: spent 30.00 of 100.00, left 70.00 (30%)."), low);
        assertTrue(low.contains("do not mention the budget"), low);

        String high = finance.recordTransaction(new BigDecimal("55"), TransactionType.EXPENSE, "café", "Cafes", null, null);
        assertTrue(high.contains("spent 85.00 of 100.00, left 15.00 (85%)."), high);
        assertTrue(high.contains("Tell the user what is left"), high);

        // A row from an older month, as in a statement import, stays quiet
        planning.setBudget("Cafes", new BigDecimal("50"), "2026-03");
        String old = finance.recordTransaction(new BigDecimal("90"), TransactionType.EXPENSE, "café", "Cafes", "2026-03-02", null);
        assertTrue(old.contains("Not the current month: do not mention the budget."), old);
    }

    @Test
    void anExpenseWithoutABudgetSaysSo() {
        finance.createCategory("Livros");
        context.open(Source.WHATSAPP, "wamid.BUD5", "livro", LocalDate.of(2026, 4, 11));

        String out = finance.recordTransaction(new BigDecimal("12.90"), TransactionType.EXPENSE, "livro", "Livros", null, null);

        assertTrue(out.contains("No budget for Livros in 2026-04. Say nothing about budgets."), out);
    }

    @Test
    void theMonthStartCanBeSetFromTheChat() {
        context.open(Source.WHATSAPP, "wamid.MON1", "este mês começou dia 27", LocalDate.of(2026, 7, 28));
        try {
            String every = planning.setMonthStart(null, 25, true);
            assertTrue(every.startsWith("Months now start on day 25. 2026-08 runs from 2026-07-25 to 2026-08-24"), every);

            String one = planning.setMonthStart(null, 27, null);
            assertTrue(one.contains("2026-08 runs from 2026-07-27 to 2026-08-24"), one);
            assertTrue(one.contains("The month before, 2026-07, now ends on 2026-07-26."), one);

            String dates = planning.monthDates(null);
            assertTrue(dates.startsWith("2026-08 runs from 2026-07-27 to 2026-08-24."), dates);
            assertTrue(dates.contains("set for this month only"), dates);

            assertTrue(planning.setMonthStart(null, 31, null).startsWith("ERROR"));
        } finally {
            cycle.clearStartOf(YearMonth.of(2026, 8));
            cycle.defaultStartDay(1);
        }
    }
}
