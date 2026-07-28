package com.customore.ore;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Marks players who just had a right-click on a custom ore denied,
 * so follow-up arm-swing packets can be cancelled for other viewers.
 */
public final class OreInteractDeny {

    private static final Map<UUID, Long> DENY_SWING_UNTIL_MS = new ConcurrentHashMap<>();
    /** Long enough to catch the follow-up ANIMATION packet; short enough not to eat dig swings. */
    private static final long DENY_MS = 350L;

    private OreInteractDeny() {
    }

    public static void mark(UUID playerId) {
        DENY_SWING_UNTIL_MS.put(playerId, System.currentTimeMillis() + DENY_MS);
    }

    public static boolean shouldCancelSwing(UUID playerId) {
        Long until = DENY_SWING_UNTIL_MS.get(playerId);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() > until) {
            DENY_SWING_UNTIL_MS.remove(playerId, until);
            return false;
        }
        return true;
    }

    public static void clear(UUID playerId) {
        DENY_SWING_UNTIL_MS.remove(playerId);
    }
}
