package org.beFree.assistant;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.beFree.calendar.MonthCycle;
import org.beFree.transaction.Source;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

/** What the model is told about time on every turn. */
@QuarkusTest
class AssistantServiceTest {

    /** 2026-09-01 12:00 UTC, which is 13:00 in Lisbon. */
    private static final Instant TUE_1_SEP_NOON_UTC = Instant.parse("2026-09-01T12:00:00Z");

    @InjectMock
    FinanceAssistant assistant;

    @Inject
    AssistantService service;

    @Inject
    ConversationContext context;

    @Inject
    MonthCycle cycle;

    @AfterEach
    void backToTheFirst() {
        cycle.clearStartOf(YearMonth.of(2026, 9));
        cycle.defaultStartDay(1);
    }

    @Test
    void theMessageIsStampedWithWhenItWasSent() {
        service.chat("andre", Source.WHATSAPP, "wamid.SVC1", "12,50 almoço", TUE_1_SEP_NOON_UTC);

        verify(assistant).chat(eq("andre"), anyString(), eq("[Tue 2026-09-01 13:00] 12,50 almoço"));
    }

    @Test
    void theSystemPromptNamesTheDayAndThePayCycleMonth() {
        cycle.defaultStartDay(25);
        cycle.startOf(YearMonth.of(2026, 9), 27);

        service.chat("andre", Source.WHATSAPP, "wamid.SVC2", "quanto gastei?", TUE_1_SEP_NOON_UTC);

        var calendar = ArgumentCaptor.forClass(String.class);
        verify(assistant).chat(eq("andre"), calendar.capture(), anyString());
        String text = calendar.getValue();
        assertTrue(text.startsWith("Today is Tuesday 2026-09-01 (Europe/Lisbon)."), text);
        assertTrue(text.contains("The current month is 2026-09, from 2026-08-27 to 2026-09-24 inclusive."), text);
        assertTrue(text.contains("The previous month, 2026-08, ran from 2026-07-25 to 2026-08-26."), text);
    }

    @Test
    void toolsDuringTheTurnSeeTheDayTheMessageWasSent() {
        var seen = new AtomicReference<LocalDate>();
        doAnswer(inv -> {
            seen.set(context.today());
            return "ok";
        }).when(assistant).chat(anyString(), anyString(), anyString());

        // Typed at 23:58 on the 1st, answered whenever: still the 1st
        service.chat("andre", Source.WHATSAPP, "wamid.SVC3", "café", Instant.parse("2026-09-01T22:58:00Z"));

        assertEquals(LocalDate.of(2026, 9, 1), seen.get());
    }

    @Test
    void aSendTimeFromTheFutureFallsBackToNow() {
        service.chat("andre", Source.MANUAL, "app-SVC4", "café", Instant.now().plusSeconds(86_400 * 3));

        var message = ArgumentCaptor.forClass(String.class);
        verify(assistant).chat(eq("andre"), anyString(), message.capture());
        String today = LocalDate.now(ZoneId.of("Europe/Lisbon")).toString();
        assertTrue(message.getValue().contains(today), message.getValue());
    }
}
