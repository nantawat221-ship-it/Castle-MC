package com.customore.siege;

import java.util.UUID;

/**
 * Stuck-explosive fuse wait state.
 * Top-level (not nested) so PlugMan / hot-reload classloaders resolve it reliably.
 */
record StuckExplosiveRegistration(
        UUID displayId,
        UUID countdownId,
        UUID hitboxId,
        SiegeStuckExplosiveFuse.FuseStarter starter
) {
}
