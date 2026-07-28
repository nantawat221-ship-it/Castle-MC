package com.customore.siege;

/**
 * Outcome of a battering-ram plane strike.
 * Top-level (not nested) so PlugMan / hot-reload classloaders resolve it reliably.
 */
public record RamStrikeResult(int damaged, int destroyed) {
}
