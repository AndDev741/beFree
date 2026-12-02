package org.beFree.mcp;

import io.quarkiverse.mcp.server.Tool;
import jakarta.annotation.security.RolesAllowed;
import org.beFree.assistant.FinanceTools;
import org.beFree.assistant.LoanTools;
import org.beFree.assistant.PlanningTools;
import org.beFree.oauth.McpTokenAuthMechanism;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The MCP tools are written out by hand, one per assistant tool, so the two
 * lists can drift. This fails the build when a tool is added to the assistant
 * and forgotten here, or when a tool that changes data is left open to a
 * read-only connection.
 */
class McpToolsDeclarationTest {

    private static final List<Class<?>> ASSISTANT = List.of(FinanceTools.class, PlanningTools.class, LoanTools.class);
    private static final List<Class<?>> MCP = List.of(LedgerMcpTools.class, PlanningMcpTools.class, LoanMcpTools.class);

    private static Map<String, Method> assistantTools() {
        Map<String, Method> tools = new TreeMap<>();
        for (Class<?> type : ASSISTANT) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.isAnnotationPresent(dev.langchain4j.agent.tool.Tool.class)) {
                    tools.put(method.getName(), method);
                }
            }
        }
        return tools;
    }

    private static Map<String, Method> mcpTools() {
        Map<String, Method> tools = new TreeMap<>();
        for (Class<?> type : MCP) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.isAnnotationPresent(Tool.class)) {
                    assertFalse(tools.containsKey(method.getName()), "two MCP tools named " + method.getName());
                    tools.put(method.getName(), method);
                }
            }
        }
        return tools;
    }

    @Test
    void everyAssistantToolHasItsMcpTwin() {
        Map<String, Method> mcp = mcpTools();
        assistantTools().forEach((name, method) -> {
            Method twin = mcp.get(name);
            assertNotNull(twin, "the assistant tool " + name + " is not offered over MCP");
            assertArrayEquals(
                    Arrays.stream(method.getParameters()).map(p -> p.getName()).toArray(),
                    Arrays.stream(twin.getParameters()).map(p -> p.getName()).toArray(),
                    "arguments of " + name);
        });
        // The one tool MCP has on its own stands in for what the system prompt tells the assistant
        Map<String, Method> extra = new TreeMap<>(mcp);
        extra.keySet().removeAll(assistantTools().keySet());
        assertEquals(List.of("today"), List.copyOf(extra.keySet()));
    }

    @Test
    void aToolThatChangesDataNeedsTheWriteRoleAndSaysSoInItsHints() {
        mcpTools().forEach((name, method) -> {
            Tool.Annotations hints = method.getAnnotation(Tool.class).annotations();
            RolesAllowed roles = method.getAnnotation(RolesAllowed.class);
            if (hints.readOnlyHint()) {
                assertTrue(roles == null, name + " only reads, so a read-only connection must reach it");
                assertFalse(hints.destructiveHint(), name + " cannot both only read and destroy");
            } else {
                assertNotNull(roles, name + " changes data and has no role check");
                assertArrayEquals(new String[]{McpTokenAuthMechanism.WRITE_ROLE}, roles.value(), name);
            }
            assertFalse(hints.openWorldHint(), name + " reaches nothing outside the ledger");
            assertFalse(hints.title().isBlank(), name + " needs a title for the client's permission prompt");
            assertFalse(method.getAnnotation(Tool.class).description().isBlank(), name);
        });
    }

    @Test
    void whatCannotBeUndoneIsMarkedDestructive() {
        Map<String, Method> mcp = mcpTools();
        for (String name : List.of("deleteTransaction", "deleteCategory", "deleteGoal", "deleteLoan", "removeBudget")) {
            assertTrue(mcp.get(name).getAnnotation(Tool.class).annotations().destructiveHint(), name);
        }
        for (String name : List.of("recordTransaction", "createGoal", "contributeToGoal", "recordLoan")) {
            assertFalse(mcp.get(name).getAnnotation(Tool.class).annotations().destructiveHint(), name);
        }
    }
}
