package com.customore.siege;

import org.bukkit.Location;
import org.bukkit.scheduler.BukkitTask;

import java.util.UUID;

/**
 * Active sapper charge dig state.
 * Top-level (not nested) so PlugMan / hot-reload classloaders resolve it reliably.
 */
final class DeployedSapper {
    final UUID ownerId;
    final Location floorLoc;
    final Location wallLoc;
    final Location startLoc;
    final Location buriedLoc;
    final Location wallApproachLoc;
    final UUID chargeId;
    final UUID hologramId;
    int secondsLeft;
    final int totalTicks;
    int elapsedTicks;
    BukkitTask task;

    DeployedSapper(
            UUID ownerId,
            Location floorLoc,
            Location wallLoc,
            Location startLoc,
            Location buriedLoc,
            Location wallApproachLoc,
            UUID chargeId,
            UUID hologramId,
            int digSeconds,
            int totalTicks
    ) {
        this.ownerId = ownerId;
        this.floorLoc = floorLoc;
        this.wallLoc = wallLoc;
        this.startLoc = startLoc;
        this.buriedLoc = buriedLoc;
        this.wallApproachLoc = wallApproachLoc;
        this.chargeId = chargeId;
        this.hologramId = hologramId;
        this.secondsLeft = digSeconds;
        this.totalTicks = totalTicks;
        this.elapsedTicks = 0;
    }

    double progress() {
        return Math.min(1.0, (double) elapsedTicks / (double) Math.max(1, totalTicks));
    }
}
