package org.beFree.assistant;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.beFree.calendar.MonthCycle;
import org.beFree.transaction.Source;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Carries the inbound message's identity to the tools the assistant calls,
 * on the thread running the chat turn. One message may yield several
 * transactions, so external ids are suffixed: wamid#1, wamid#2, ...
 *
 * It also carries the day the message was sent. A message typed at 23:58 and
 * answered after midnight still happened the day it was typed, and every tool
 * that fills in "today" should agree on which day that is.
 */
@ApplicationScoped
public class ConversationContext {

    /**
     * @param sentOn    the day the user sent the message, in the app's zone; null when unknown
     * @param dateNoted whether a tool already warned this turn about a date the message never named
     */
    public record Scope(Source source, String externalId, String rawInput, AtomicInteger counter,
                        LocalDate sentOn, AtomicBoolean dateNoted) {
    }

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    @Inject
    MonthCycle cycle;

    public void open(Source source, String externalId, String rawInput) {
        open(source, externalId, rawInput, null);
    }

    public void open(Source source, String externalId, String rawInput, LocalDate sentOn) {
        CURRENT.set(new Scope(source, externalId, rawInput, new AtomicInteger(), sentOn, new AtomicBoolean()));
    }

    public void close() {
        CURRENT.remove();
    }

    public Optional<Scope> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    /** The day the message being answered was sent, or the clock's day outside a turn. */
    public LocalDate today() {
        return current().map(Scope::sentOn).orElseGet(cycle::today);
    }

    /** The pay-cycle month {@link #today()} falls in: what "this month" means to the user. */
    public YearMonth currentMonth() {
        return cycle.monthOf(today());
    }

    /** A date as the tools report it: "2026-11-27 (Fri, yesterday)". */
    public String label(LocalDate date) {
        return Days.label(date, today());
    }

    public String nextExternalId() {
        Scope scope = CURRENT.get();
        return scope == null ? null : scope.externalId() + "#" + scope.counter().incrementAndGet();
    }

    /**
     * True the first time it is asked in a turn, false after. A note about a
     * suspicious date is worth reading once; repeated on every row of an
     * import it would only push the model to "fix" dates that were right.
     */
    public boolean firstDateNote() {
        Scope scope = CURRENT.get();
        return scope != null && scope.dateNoted().compareAndSet(false, true);
    }
}
