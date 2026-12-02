package org.beFree.assistant;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.beFree.calendar.MonthCycle;
import org.beFree.transaction.Source;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * Runs one conversational turn: opens the conversation scope the tools read
 * (source, external id, raw input, the day it was sent), tells the model what
 * day and which month it is, stamps the message with when it was sent, and
 * closes the scope. Channels call this and only this.
 */
@ApplicationScoped
public class AssistantService {

    private static final Logger LOG = Logger.getLogger(AssistantService.class);

    /** Sentinel kept in application.properties because the extension requires the key to exist. */
    static final String DISABLED = "disabled";

    @Inject
    FinanceAssistant assistant;

    @Inject
    ConversationContext context;

    @Inject
    MonthCycle cycle;

    @ConfigProperty(name = "quarkus.langchain4j.openai.api-key")
    Optional<String> apiKey;

    @ConfigProperty(name = "befree.zone", defaultValue = "Europe/Lisbon")
    String zone;

    void onStart(@Observes StartupEvent event) {
        if (!enabled()) {
            LOG.warn("AI assistant disabled: quarkus.langchain4j.openai.api-key is not set. Chat messages get a configuration notice.");
        }
    }

    public boolean enabled() {
        return apiKey.filter(k -> !k.isBlank() && !DISABLED.equalsIgnoreCase(k.trim())).isPresent();
    }

    /** A message typed just now (the in-app chat). */
    public String chat(String memoryId, Source source, String externalId, String userText) {
        return chat(memoryId, source, externalId, userText, null);
    }

    /**
     * @param memoryId   conversation key (the owner)
     * @param externalId provider message id; tools derive idempotency keys from it
     * @param userText   what the model sees as the user's message (text, or framed media content)
     * @param sentAt     when the user sent it, as the channel reports it; null for now
     * @return the model's reply, to be sent back verbatim (after channel formatting)
     */
    public String chat(String memoryId, Source source, String externalId, String userText, Instant sentAt) {
        ZonedDateTime sent = sentAt(sentAt);
        context.open(source, externalId, userText, sent.toLocalDate());
        try {
            return assistant.chat(memoryId, calendar(sent.toLocalDate()), Days.stamp(sent) + " " + userText);
        } finally {
            context.close();
        }
    }

    /**
     * What the system prompt says about time. The model knew the date before
     * this and still wrote yesterday's on new expenses, and it did not know the
     * user's months follow a pay cycle, so it started summing its own windows.
     * Both now come from the same {@link MonthCycle} every screen uses.
     * An outside agent asks for the same lines through the MCP tool "today".
     */
    public String calendar(LocalDate today) {
        YearMonth current = cycle.monthOf(today);
        YearMonth previous = current.minusMonths(1);
        return """
                Today is %s %s (%s).
                The user's months follow their pay cycle, not the calendar, and are labelled by the month they pay for. \
                The current month is %s, from %s to %s inclusive. The previous month, %s, ran from %s to %s. \
                Month tools take these yyyy-MM labels and already count these exact days.""".formatted(
                Days.weekdayLong(today), today, zone,
                current, cycle.range(current).from(), lastDay(current),
                previous, cycle.range(previous).from(), lastDay(previous));
    }

    private LocalDate lastDay(YearMonth month) {
        return cycle.range(month).to().minusDays(1);
    }

    /**
     * The channel's send time, in the app's zone. Missing, or ahead of the
     * clock (skew), it falls back to now: a stamp from the future would only
     * confuse the model about what "today" is.
     */
    private ZonedDateTime sentAt(Instant reported) {
        Instant now = Instant.now();
        Instant when = reported == null || reported.isAfter(now) ? now : reported;
        return when.atZone(ZoneId.of(zone)).truncatedTo(ChronoUnit.MINUTES);
    }
}
