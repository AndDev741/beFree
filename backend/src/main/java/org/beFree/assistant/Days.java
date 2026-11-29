package org.beFree.assistant;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

/**
 * How days are spelled out to the model. A bare "2026-11-27" next to a
 * confirmation saying "hoje" is a contradiction the model does not notice; the
 * same date written as "2026-11-27 (Fri, yesterday)" is one it does.
 */
final class Days {

    private static final DateTimeFormatter STAMP_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /**
     * Spelled out here instead of asking the JDK for display names: the native
     * image only carries the locales it was built with, and the model should
     * read the same words whatever those were.
     */
    private static final String[] WEEKDAYS = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};

    /**
     * Words and shapes that name a day in Portuguese or English: ontem, sexta,
     * "dia 20", 21/11, 2026-11-21, "3 de novembro". Loose on purpose: a miss
     * only costs a note the model can ignore.
     */
    private static final Pattern NAMES_A_DAY = Pattern.compile(
            "\\b(ontem|anteontem|yesterday|segunda|ter[çc]a|quarta|quinta|sexta|s[áa]bado|domingo"
                    + "|monday|tuesday|wednesday|thursday|friday|saturday|sunday"
                    + "|semana passada|m[êe]s passado|last week|last month|dia \\d{1,2})\\b"
                    // No dot: "12.50" is an amount far more often than a date
                    + "|\\d{1,2}\\s*[/-]\\s*\\d{1,2}"
                    + "|\\b\\d{1,2}\\s+de\\s+(jan|fev|mar|abr|mai|jun|jul|ago|set|out|nov|dez)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private Days() {
    }

    /** "2026-11-27 (Fri, yesterday)", "2026-11-28 (Sat, today)", "2026-10-03 (Sat, 56 days ago)". */
    static String label(LocalDate date, LocalDate today) {
        long diff = ChronoUnit.DAYS.between(today, date);
        String relative;
        if (diff == 0) {
            relative = "today";
        } else if (diff == -1) {
            relative = "yesterday";
        } else if (diff == 1) {
            relative = "tomorrow";
        } else if (diff < 0) {
            relative = -diff + " days ago";
        } else {
            relative = "in " + diff + " days";
        }
        return "%s (%s, %s)".formatted(date, weekday(date), relative);
    }

    /**
     * The stamp put in front of every user message: "[Sat 2026-11-28 13:52]".
     * Kept in the conversation memory, it lets the model see which day each
     * earlier message was sent on, which the bare history never showed.
     */
    static String stamp(ZonedDateTime sentAt) {
        return "[" + weekday(sentAt.toLocalDate()) + " " + STAMP_TIME.format(sentAt) + "]";
    }

    /** Monday → "Mon". English, like the rest of what the model reads from the system. */
    static String weekday(LocalDate date) {
        return weekdayLong(date).substring(0, 3);
    }

    /** Monday → "Monday". */
    static String weekdayLong(LocalDate date) {
        return WEEKDAYS[date.getDayOfWeek().getValue() - 1];
    }

    /**
     * Whether the user's message gives a day of its own. Documents and images
     * carry their rows' dates in the extracted text, so they count as giving one.
     */
    static boolean namesADay(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            return false;
        }
        if (rawInput.startsWith("[The user sent a PDF") || rawInput.startsWith("[The user sent an image")) {
            return true;
        }
        return NAMES_A_DAY.matcher(rawInput).find();
    }
}
