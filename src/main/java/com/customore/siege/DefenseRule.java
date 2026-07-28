package com.customore.siege;

import org.bukkit.Material;

import java.util.Set;

/**
 * Defense entry for a material (or soft default).
 * Higher {@link #tier()} means more HP (linear within type).
 */
public record DefenseRule(
        String category,
        int tier,
        SiegeToolType requiredTool,
        long onlineHits,
        long offlineHits,
        Set<Material> materials
) {
    public long hitsFor(boolean offline) {
        return offline ? offlineHits : onlineHits;
    }

    public boolean matches(Material material) {
        return materials.contains(material);
    }

    public String displayLabel() {
        return category + " T" + tier;
    }
}
