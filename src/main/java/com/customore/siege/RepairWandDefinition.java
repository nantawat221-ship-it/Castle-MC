package com.customore.siege;

import org.bukkit.Material;

/** One Repair Magic Wand tier. */
public record RepairWandDefinition(
        int tier,
        Material material,
        int customModelData,
        String displayName,
        int maxCharges
) {
}
