package com.alcovia.tools.data;

import java.util.Locale;
import java.util.Optional;

public enum Role {
    TEEN("teen"),
    PARENT("parent"),
    COACH("coach");

    private final String value;

    Role(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static Optional<Role> fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (Role r : values()) {
            if (r.value.equals(normalized)) {
                return Optional.of(r);
            }
        }
        return Optional.empty();
    }
}
