package org.beFree.mcp;

import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.beFree.assistant.LoanTools;
import org.beFree.oauth.McpTokenAuthMechanism;

import java.math.BigDecimal;

/**
 * Money the owner lent out, for an outside agent. Each tool hands over to the
 * method of the same name in {@link LoanTools}.
 */
@Singleton
public class LoanMcpTools {

    @Inject
    LoanTools loans;

    @Inject
    ToolRunner runner;

    @Tool(description = "Loans still owed to the owner, with what each person still owes. Use it for any question "
            + "about who owes them money. includeClosed also lists loans that were paid back or closed.",
            annotations = @Tool.Annotations(title = "List loans", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public ToolResponse listLoans(
            @ToolArg(description = "true to also list paid back and closed loans", required = false) Boolean includeClosed) {
        return runner.run(() -> loans.listLoans(includeClosed));
    }

    @Tool(description = "Start tracking money the owner lent to someone. When the money left their account, first "
            + "record the expense with recordTransaction in the loan category, then pass that transaction's id "
            + "here so the loan points at it.",
            annotations = @Tool.Annotations(title = "Record a loan", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = false, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse recordLoan(
            @ToolArg(description = "Who borrowed it, as the owner calls them") String person,
            @ToolArg(description = "Amount lent, positive") BigDecimal amount,
            @ToolArg(description = "Currency code such as EUR or BRL. Leave out for EUR", required = false) String currency,
            @ToolArg(description = "Day it was lent as yyyy-MM-dd. Leave out for today", required = false) String date,
            @ToolArg(description = "What it was for", required = false) String description,
            @ToolArg(description = "Id of the expense transaction that paid it out", required = false) Long transactionId) {
        return runner.run(() -> loans.recordLoan(person, amount, currency, date, description, transactionId));
    }

    @Tool(description = "Record money someone paid back on a loan. Get the loan id from listLoans. The money may "
            + "come back in another currency than the loan; it is then listed beside the loan and never "
            + "converted. Do not also record a transaction for it unless the owner asks.",
            annotations = @Tool.Annotations(title = "Record a loan repayment", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = false, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse recordLoanRepayment(
            @ToolArg(description = "Loan id from listLoans") long loanId,
            @ToolArg(description = "Amount paid back, positive") BigDecimal amount,
            @ToolArg(description = "Currency of the money that came back. Leave out for the loan's own currency",
                    required = false) String currency,
            @ToolArg(description = "Day it came back as yyyy-MM-dd. Leave out for today", required = false) String date,
            @ToolArg(description = "Short note", required = false) String note) {
        return runner.run(() -> loans.recordLoanRepayment(loanId, amount, currency, date, note));
    }

    @Tool(description = "Close a loan by hand: when it was paid back in another currency and the owner says the "
            + "conversion adds up, when they forgive it, or when it was settled some other way. Only the owner "
            + "decides that.",
            annotations = @Tool.Annotations(title = "Close a loan", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse closeLoan(
            @ToolArg(description = "Loan id from listLoans") long loanId,
            @ToolArg(description = "How it was settled", required = false) String note) {
        return runner.run(() -> loans.closeLoan(loanId, note));
    }

    @Tool(description = "Reopen a loan that was closed by mistake, so it counts as owed again.",
            annotations = @Tool.Annotations(title = "Reopen a loan", readOnlyHint = false,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse reopenLoan(@ToolArg(description = "Loan id from listLoans with includeClosed") long loanId) {
        return runner.run(() -> loans.reopenLoan(loanId));
    }

    @Tool(description = "Delete a loan and its repayments for good, only for one recorded by mistake. To finish a "
            + "real loan use closeLoan. Confirm with the owner first.",
            annotations = @Tool.Annotations(title = "Delete a loan", readOnlyHint = false,
                    destructiveHint = true, idempotentHint = true, openWorldHint = false))
    @RolesAllowed(McpTokenAuthMechanism.WRITE_ROLE)
    public ToolResponse deleteLoan(@ToolArg(description = "Loan id from listLoans") long loanId) {
        return runner.run(() -> loans.deleteLoan(loanId));
    }
}
