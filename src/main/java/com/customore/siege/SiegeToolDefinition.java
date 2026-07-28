package com.customore.siege;

import org.bukkit.Material;

public record SiegeToolDefinition(
        SiegeToolType type,
        Material material,
        int customModelData,
        String displayName
) {
}
