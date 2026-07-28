package com.customore.siege;

/**
 * Outcome of a sphere blast (boomstick, catapult, sapper, hand explosive).
 * Top-level (not nested) so PlugMan / hot-reload classloaders resolve it reliably.
 */
public record BlastResult(int damaged, int destroyed) {
}
