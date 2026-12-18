package com.alcovia.tools.data.internal;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

public final class DataNormalizer {

    private static final DateTimeFormatter SLASH_DMY = DateTimeFormatter.ofPattern("d/M/uuuu");

    private DataNormalizer() {}

    public static String normalizeId(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Trims stray whitespace and normalizes all-lowercase names (e.g. " aarav khanna" -> "Aarav Khanna")
     * while preserving mixed-case surnames like "D'Souza".
     */
    public static String normalizeStudentName(String raw) {
        if (raw == null) {
            return "";
        }
        String collapsed = raw.trim().replaceAll("\\s+", " ");
        if (collapsed.isEmpty()) {
            return collapsed;
        }
        if (collapsed.equals(collapsed.toLowerCase(Locale.ROOT))) {
            StringBuilder out = new StringBuilder(collapsed.length());
            boolean capNext = true;
            for (int i = 0; i < collapsed.length(); i++) {
                char c = collapsed.charAt(i);
                if (Character.isWhitespace(c) || c == '\'' || c == '-') {
                    out.append(c);
                    capNext = true;
                } else if (capNext) {
                    out.append(Character.toUpperCase(c));
                    capNext = false;
                } else {
                    out.append(c);
                }
            }
            return out.toString();
        }
        return collapsed;
    }

    /**
     * Parses both ISO YYYY-MM-DD and Indian DD/MM/YYYY date strings found in progress_logs.json.
     */
    public static LocalDate parseFlexibleDate(String raw) {
        String trimmed = raw.trim();
        if (trimmed.contains("/")) {
            return LocalDate.parse(trimmed, SLASH_DMY);
        }
        return LocalDate.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE);
    }

    /**
     * Converts any ISO-8601 offset datetime (including UTC "Z") to the authoritative programme timezone.
     */
    public static OffsetDateTime normalizeDateTime(String raw, ZoneId zone) {
        try {
            return OffsetDateTime.parse(raw.trim()).atZoneSameInstant(zone).toOffsetDateTime();
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Invalid ISO-8601 datetime with offset: " + raw, ex);
        }
    }

    public static String normalizeNullableText(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
