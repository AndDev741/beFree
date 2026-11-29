package org.beFree.assistant;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DaysTest {

    private static final LocalDate SAT_28_NOV = LocalDate.of(2026, 11, 28);

    @Test
    void datesAreSpelledOutRelativeToToday() {
        assertEquals("2026-11-28 (Sat, today)", Days.label(SAT_28_NOV, SAT_28_NOV));
        assertEquals("2026-11-27 (Fri, yesterday)", Days.label(LocalDate.of(2026, 11, 27), SAT_28_NOV));
        assertEquals("2026-11-29 (Sun, tomorrow)", Days.label(LocalDate.of(2026, 11, 29), SAT_28_NOV));
        assertEquals("2026-10-03 (Sat, 56 days ago)", Days.label(LocalDate.of(2026, 10, 3), SAT_28_NOV));
        assertEquals("2026-12-01 (Tue, in 3 days)", Days.label(LocalDate.of(2026, 12, 1), SAT_28_NOV));
    }

    @Test
    void theStampCarriesWeekdayDateAndTime() {
        var sent = ZonedDateTime.of(2026, 11, 28, 13, 52, 41, 0, ZoneId.of("Europe/Lisbon"));
        assertEquals("[Sat 2026-11-28 13:52]", Days.stamp(sent));
    }

    @Test
    void messagesThatNameADay() {
        assertTrue(Days.namesADay("ontem 17,65 jantar"));
        assertTrue(Days.namesADay("Sexta-feira gastei 20 no mercado"));
        assertTrue(Days.namesADay("dia 20 paguei a luz"));
        assertTrue(Days.namesADay("21/11 farmácia 8,40"));
        assertTrue(Days.namesADay("3 de novembro, 12 euros"));
        assertTrue(Days.namesADay("no sábado fui ao cinema"));
        assertTrue(Days.namesADay("[The user sent a PDF document \"extrato.pdf\" (2 pages)]\n..."));
    }

    @Test
    void messagesThatDoNot() {
        assertFalse(Days.namesADay("26,80 restaurante. Burguer King com a família"));
        assertFalse(Days.namesADay("12.50 almoço"));
        assertFalse(Days.namesADay("4,86 de Uber para voltar pra casa do shopping"));
        assertFalse(Days.namesADay("sim"));
        assertFalse(Days.namesADay(null));
    }
}
