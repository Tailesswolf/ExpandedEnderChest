package com.expandedenderchest.permission;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Optional;

/**
 * Permission level granted to an administrator in {@code config.yml} for viewing/editing
 * other players' Expanded Ender Chests via {@code /ec see <player>}.
 */
public enum AccessLevel {
    READONLY,
    EDIT;

    @NotNull
    public static Optional<AccessLevel> parse(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "READONLY" -> Optional.of(READONLY);
            case "EDIT" -> Optional.of(EDIT);
            default -> Optional.empty();
        };
    }
}
