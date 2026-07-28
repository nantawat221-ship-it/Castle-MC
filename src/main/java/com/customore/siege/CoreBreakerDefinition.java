package com.customore.siege;

import org.bukkit.Material;

/** One Core Breaker pickaxe tier. */
public record CoreBreakerDefinition(
        int tier,
        Material material,
        int customModelData,
        String displayName,
        /** Dig speed percent (100 = normal, 200 = twice as fast). */
        int speedPercent
) {
}
