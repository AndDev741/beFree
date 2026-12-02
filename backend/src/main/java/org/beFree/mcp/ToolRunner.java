package org.beFree.mcp;

import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.beFree.assistant.ConversationContext;
import org.beFree.transaction.Source;
import org.jboss.logging.Logger;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Runs one MCP call through the tools the in-app assistant already uses, so
 * an outside agent gets the same validation, the same pay-cycle months and
 * the same budget lines as a WhatsApp message does.
 *
 * Those tools answer in text and report a refusal as "ERROR: ...". Here that
 * becomes a tool result flagged as an error, which is how MCP tells an agent
 * its call did not go through.
 */
@ApplicationScoped
public class ToolRunner {

    private static final Logger LOG = Logger.getLogger(ToolRunner.class);
    private static final String ERROR_PREFIX = "ERROR:";

    @Inject
    ConversationContext context;

    public ToolResponse run(Supplier<String> call) {
        // Anything written during the call is marked as coming from MCP. Each call gets its own id:
        // an agent recording the same coffee twice means two coffees.
        context.open(Source.MCP, "mcp-" + UUID.randomUUID(), null);
        // The assistant's reminder about dates the user never typed is for a chat turn, where the
        // message is there to compare with. An agent sends the date as an argument and means it.
        context.current().ifPresent(scope -> scope.dateNoted().set(true));
        try {
            String text = call.get();
            return text.startsWith(ERROR_PREFIX)
                    ? ToolResponse.error(text.substring(ERROR_PREFIX.length()).trim())
                    : ToolResponse.success(text);
        } catch (RuntimeException e) {
            // A stack trace helps nobody on the other end; a tool error at least lets the agent say so
            LOG.warnf(e, "MCP tool call failed");
            return ToolResponse.error("beFree could not complete this call (" + e.getClass().getSimpleName() + ")");
        } finally {
            context.close();
        }
    }
}
