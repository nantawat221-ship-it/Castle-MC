package com.customore.siege.guard;

import java.util.Locale;

/** Defend-only modes for Castle Guards (v1 — no gather). */
public enum GuardMode {
    MELEE,
    RANGED,
    HOLD,
    PATROL;

    public static GuardMode fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return MELEE;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return MELEE;
        }
    }

    public String displayName() {
        return switch (this) {
            case MELEE -> "Melee";
            case RANGED -> "Ranged";
            case HOLD -> "Hold";
            case PATROL -> "Patrol";
        };
    }
}
