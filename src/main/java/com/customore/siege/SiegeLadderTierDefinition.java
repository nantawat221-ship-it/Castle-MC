package com.customore.siege;

/**
 * One Siege Ladder material tier (wood / iron / …).
 */
public record SiegeLadderTierDefinition(
        String id,
        String displayName,
        int customModelData,
        int hp,
        int durationSeconds,
        org.bukkit.Color glowColor
) {
}
