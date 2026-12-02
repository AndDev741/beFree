package org.beFree.mcp;

import io.quarkiverse.mcp.server.JsonRpcErrorCodes;
import io.quarkiverse.mcp.server.ToolResponse;
import io.quarkiverse.mcp.server.test.McpAssured;
import io.quarkiverse.mcp.server.test.McpAssured.McpStreamableTestClient;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import org.beFree.oauth.OAuthFlow;
import org.beFree.transaction.Source;
import org.beFree.transaction.Transaction;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An outside agent at work: connected through the real sign-in, speaking MCP
 * over HTTP, reading and writing the same ledger the app shows.
 */
@QuarkusTest
class McpToolsTest {

    private static final List<String> READ_ONLY_TOOLS = List.of(
            "budgetStatus", "goalProgress", "listCategories", "listLoans", "listTransactions",
            "monthDates", "monthlySummary", "today");

    private static McpStreamableTestClient agent(String app, boolean write) {
        String cookie = OAuthFlow.signIn(OAuthFlow.seededPassword());
        String access = OAuthFlow.connect(cookie, app, write).access();
        return McpAssured.newStreamableClient().setBearerToken(access).build().connect();
    }

    /** One call, answered before the next one is sent: the calls of a chain may otherwise overtake each other. */
    private static String call(McpStreamableTestClient client, String tool, Map<String, Object> arguments) {
        ToolResponse response = respond(client, tool, arguments);
        assertFalse(response.isError(), tool + " failed: " + text(response));
        return text(response);
    }

    private static ToolResponse respond(McpStreamableTestClient client, String tool, Map<String, Object> arguments) {
        AtomicReference<ToolResponse> seen = new AtomicReference<>();
        client.when().toolsCall(tool, arguments, seen::set).thenAssertResults();
        assertNotNull(seen.get(), tool + " did not answer");
        return seen.get();
    }

    private static String text(ToolResponse response) {
        return response.firstContent().asText().text();
    }

    private static long idAfter(String reply, String marker) {
        // "Recorded #123: ..." or "Loan #123: ..."
        int start = reply.indexOf(marker) + marker.length();
        int end = start;
        while (end < reply.length() && Character.isDigit(reply.charAt(end))) {
            end++;
        }
        return Long.parseLong(reply.substring(start, end));
    }

    @Test
    void theServerSaysWhoItIsAndHowToUseIt() {
        McpStreamableTestClient client = agent("Introductions", true);
        try {
            assertEquals("beFree", client.initResult().serverName());
            String instructions = client.initResult().instructions();
            assertNotNull(instructions, "the rules the assistant gets in its system prompt reach an outside agent here");
            assertTrue(instructions.contains("pay cycle"), instructions);
            assertTrue(instructions.contains("recordLoan"), instructions);
        } finally {
            client.disconnect();
        }
    }

    @Test
    void anAgentAllowedToChangeThingsIsOfferedEveryTool() {
        McpStreamableTestClient client = agent("Full access", true);
        try {
            client.when().toolsList(page -> {
                assertEquals(29, page.size(), "28 assistant tools and today");
                assertNull(page.nextCursor(), "they fit one page, so no client has to ask twice");
                for (String name : READ_ONLY_TOOLS) {
                    assertTrue(page.findByName(name).annotations().orElseThrow().readOnlyHint(), name);
                }
                var record = page.findByName("recordTransaction");
                assertFalse(record.annotations().orElseThrow().readOnlyHint());
                assertEquals(List.of("amount", "type"), record.inputSchema().getJsonArray("required").getList(),
                        "only what a transaction cannot do without is required");
                assertEquals(List.of("EXPENSE", "INCOME"), record.inputSchema().getJsonObject("properties")
                        .getJsonObject("type").getJsonArray("enum").getList());
                assertTrue(page.findByName("deleteTransaction").annotations().orElseThrow().destructiveHint());
            }).thenAssertResults();
        } finally {
            client.disconnect();
        }
    }

    @Test
    void anAgentRecordsReadsBackEditsAndDeletes() {
        McpStreamableTestClient client = agent("Bookkeeper", true);
        try {
            call(client, "createCategory", Map.of("name", "Café MCP"));
            assertTrue(call(client, "listCategories", Map.of()).contains("Café MCP"));

            String recorded = call(client, "recordTransaction", Map.of(
                    "amount", 3.2, "type", "EXPENSE", "description", "galão e nata",
                    "categoryName", "Café MCP", "date", "2031-03-15"));
            assertTrue(recorded.startsWith("Recorded #"), recorded);
            assertTrue(recorded.contains("EXPENSE 3.20 EUR on 2031-03-15"), recorded);
            assertTrue(recorded.contains("in category Café MCP"), recorded);
            // The reminder about dates the user never typed belongs to a chat turn
            assertFalse(recorded.contains("Check:"), recorded);
            long id = idAfter(recorded, "Recorded #");

            // The row says where it came from and whose it is
            QuarkusTransaction.requiringNew().run(() -> {
                Transaction saved = Transaction.findById(id);
                assertEquals(Source.MCP, saved.source);
                assertEquals("andre", saved.owner);
                assertTrue(saved.externalId.startsWith("mcp-"), saved.externalId);
            });

            String listed = call(client, "listTransactions", Map.of("month", "2031-03", "limit", 50));
            assertTrue(listed.contains("#" + id + " 2031-03-15 EXPENSE 3.20 galão e nata [Café MCP]"), listed);

            String summary = call(client, "monthlySummary", Map.of("month", "2031-03"));
            assertTrue(summary.contains("Café MCP: 3.20"), summary);

            String updated = call(client, "updateTransaction", Map.of("transactionId", id, "amount", 3.5));
            assertTrue(updated.contains("3.50 EUR"), updated);

            call(client, "createCategory", Map.of("name", "Pastelaria MCP"));
            assertTrue(call(client, "setCategory", Map.of("transactionId", id, "categoryName", "Pastelaria MCP"))
                    .contains("Pastelaria MCP"));

            assertTrue(call(client, "deleteTransaction", Map.of("transactionId", id)).startsWith("Deleted #" + id));
            assertFalse(call(client, "listTransactions", Map.of("month", "2031-03", "limit", 50)).contains("#" + id + " "));
        } finally {
            client.disconnect();
        }
    }

    @Test
    void twoIdenticalCallsAreTwoMovements() {
        McpStreamableTestClient client = agent("Two coffees", true);
        try {
            Map<String, Object> coffee = Map.of("amount", 0.9, "type", "EXPENSE", "description", "bica MCP", "date", "2031-04-15");
            long first = idAfter(call(client, "recordTransaction", coffee), "Recorded #");
            long second = idAfter(call(client, "recordTransaction", coffee), "Recorded #");
            assertTrue(first != second, "the second coffee must not be taken for a repeat of the first");
        } finally {
            client.disconnect();
        }
    }

    @Test
    void aRefusalComesBackAsAToolErrorTheAgentCanRead() {
        McpStreamableTestClient client = agent("Mistaken", true);
        try {
            ToolResponse unknownCategory = respond(client, "recordTransaction",
                    Map.of("amount", 5, "type", "EXPENSE", "categoryName", "No such category"));
            assertTrue(unknownCategory.isError());
            assertTrue(text(unknownCategory).contains("does not exist"), text(unknownCategory));
            assertFalse(text(unknownCategory).startsWith("ERROR"), "the flag says it is an error, the text says why");

            ToolResponse negative = respond(client, "recordTransaction", Map.of("amount", -5, "type", "EXPENSE"));
            assertTrue(negative.isError());

            ToolResponse missing = respond(client, "deleteTransaction", Map.of("transactionId", 987654321));
            assertTrue(missing.isError());
            assertTrue(text(missing).contains("not found"), text(missing));
        } finally {
            client.disconnect();
        }
    }

    @Test
    void budgetsGoalsLoansAndTheCalendarAreAllThere() {
        McpStreamableTestClient client = agent("Planner", true);
        try {
            assertTrue(call(client, "today", Map.of()).startsWith("Today is "));
            assertTrue(call(client, "monthDates", Map.of("month", "2031-05")).contains("2031-05"));

            call(client, "createCategory", Map.of("name", "Mercearia MCP"));
            assertTrue(call(client, "setBudget", Map.of("categoryName", "Mercearia MCP", "limitAmount", 200, "month", "2031-05"))
                    .contains("200"));
            call(client, "recordTransaction", Map.of("amount", 50, "type", "EXPENSE",
                    "categoryName", "Mercearia MCP", "date", "2031-05-15"));
            String budgets = call(client, "budgetStatus", Map.of("month", "2031-05"));
            assertTrue(budgets.contains("Mercearia MCP"), budgets);
            assertTrue(budgets.contains("50.00"), budgets);
            call(client, "removeBudget", Map.of("categoryName", "Mercearia MCP", "month", "2031-05"));

            call(client, "createGoal", Map.of("name", "Férias MCP", "target", 1000, "alreadySaved", 100));
            call(client, "contributeToGoal", Map.of("goalName", "Férias MCP", "amount", 150));
            String goals = call(client, "goalProgress", Map.of());
            assertTrue(goals.contains("Férias MCP"), goals);
            assertTrue(goals.contains("250.00"), goals);
            call(client, "archiveGoal", Map.of("goalName", "Férias MCP"));
            assertFalse(call(client, "goalProgress", Map.of()).contains("Férias MCP"));
            assertTrue(call(client, "goalProgress", Map.of("includeArchived", true)).contains("Férias MCP"));
            call(client, "unarchiveGoal", Map.of("goalName", "Férias MCP"));
            call(client, "deleteGoal", Map.of("goalName", "Férias MCP"));

            long loan = idAfter(call(client, "recordLoan", Map.of("person", "Rafaela MCP", "amount", 80)), "Loan #");
            String repaid = call(client, "recordLoanRepayment", Map.of("loanId", loan, "amount", 30));
            assertTrue(repaid.contains("still owes 50.00 EUR"), repaid);
            assertTrue(call(client, "listLoans", Map.of()).contains("Rafaela MCP"));
            call(client, "closeLoan", Map.of("loanId", loan, "note", "perdoado"));
            assertFalse(call(client, "listLoans", Map.of()).contains("Rafaela MCP"));
            call(client, "reopenLoan", Map.of("loanId", loan));
            call(client, "deleteLoan", Map.of("loanId", loan));
        } finally {
            client.disconnect();
        }
    }

    @Test
    void anAgentAllowedOnlyToLookIsOfferedAndCanCallOnlyWhatReads() {
        McpStreamableTestClient client = agent("Onlooker", false);
        try {
            List<String> offered = new ArrayList<>();
            client.when().toolsList(page -> page.tools().forEach(tool -> offered.add(tool.name()))).thenAssertResults();
            offered.sort(null);
            assertEquals(READ_ONLY_TOOLS, offered);

            assertTrue(call(client, "today", Map.of()).startsWith("Today is "));
            call(client, "listTransactions", Map.of());

            // Knowing a tool's name is not enough: the role check is on the tool, not on the list
            long before = QuarkusTransaction.requiringNew().call(() -> Transaction.count("description", "intruso MCP"));
            client.when().toolsCall("recordTransaction")
                    .withArguments(Map.of("amount", 1, "type", "EXPENSE", "description", "intruso MCP"))
                    .withErrorAssert(error -> assertTrue(
                            error.code() == JsonRpcErrorCodes.SECURITY_ERROR || error.code() == JsonRpcErrorCodes.INVALID_PARAMS,
                            "expected a refusal, got " + error))
                    .send().thenAssertResults();
            long after = QuarkusTransaction.requiringNew().call(() -> Transaction.count("description", "intruso MCP"));
            assertEquals(before, after, "nothing was written");
        } finally {
            client.disconnect();
        }
    }
}
