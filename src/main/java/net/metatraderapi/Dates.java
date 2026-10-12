package net.metatraderapi;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Date;

/**
 * Formats date arguments for the API: ISO-8601 UTC with second precision
 * ({@code 2026-10-01T00:00:00Z}) or unix seconds.
 */
public final class Dates {

    /** Integers above this (year 5138 in seconds) are unix milliseconds. */
    public static final long MILLIS_THRESHOLD = 100_000_000_000L;

    private Dates() {
    }

    /**
     * Accepts {@link Instant}, {@link OffsetDateTime}, {@link ZonedDateTime}, {@link Date},
     * {@link LocalDate} (midnight UTC), {@link LocalDateTime} (interpreted as UTC),
     * an integer {@link Number} (unix seconds; a value above {@value #MILLIS_THRESHOLD} is taken as
     * unix milliseconds and converted to seconds) or a non-empty {@link CharSequence} (sent unchanged).
     *
     * @throws IllegalArgumentException for an empty or blank string, a fractional number or an
     *                                  unsupported type
     */
    public static String format(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant) {
            return iso((Instant) value);
        }
        if (value instanceof OffsetDateTime) {
            return iso(((OffsetDateTime) value).toInstant());
        }
        if (value instanceof ZonedDateTime) {
            return iso(((ZonedDateTime) value).toInstant());
        }
        if (value instanceof Date) {
            return iso(((Date) value).toInstant());
        }
        if (value instanceof LocalDateTime) {
            return iso(((LocalDateTime) value).toInstant(ZoneOffset.UTC));
        }
        if (value instanceof LocalDate) {
            return iso(((LocalDate) value).atStartOfDay(ZoneOffset.UTC).toInstant());
        }
        if (value instanceof Long || value instanceof Integer || value instanceof Short) {
            long v = ((Number) value).longValue();
            if (v < 0) {
                throw new IllegalArgumentException("unix time must not be negative, got " + v);
            }
            return Long.toString(v > MILLIS_THRESHOLD ? v / 1000 : v);
        }
        if (value instanceof Number) {
            throw new IllegalArgumentException("unix seconds must be an integer, got " + value);
        }
        if (value instanceof CharSequence) {
            String str = value.toString().trim();
            if (str.isEmpty()) {
                throw new IllegalArgumentException("date must not be an empty string");
            }
            return str;
        }
        throw new IllegalArgumentException("unsupported date type " + value.getClass().getName());
    }

    private static String iso(Instant i) {
        return i.truncatedTo(ChronoUnit.SECONDS).toString();
    }
}
