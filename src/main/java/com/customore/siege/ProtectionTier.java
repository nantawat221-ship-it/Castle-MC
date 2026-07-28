package com.customore.siege;

/**
 * One of the 12 reinforce protection tiers.
 */
public record ProtectionTier(
        int tier,
        int group,
        String blockId,
        String displayName,
        long onlineHits,
        long offlineHits,
        String craftBase,
        /** Optional secondary mat for checkerboard recipes (e.g. CHAIN with IRON_BLOCK). */
        String craftSecondary,
        String craftMana
) {
    public boolean hasCraftSecondary() {
        return craftSecondary != null && !craftSecondary.isBlank();
    }

    public String groupLabel() {
        return switch (group) {
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            default -> "I";
        };
    }

    public DefenseRule toRule(SiegeToolType tool) {
        return new DefenseRule(
                "protection",
                tier,
                tool,
                onlineHits,
                offlineHits,
                java.util.EnumSet.noneOf(org.bukkit.Material.class)
        );
    }
}
