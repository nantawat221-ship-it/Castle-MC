package com.customore.siege;

/**
 * Cost to upgrade a Castle Core to a target tier.
 */
public record CoreUpgradeCost(String itemId, int amount) {

    public static final String RUNE_SHARD = "rune_shard";
    public static final String RUNE_SEAL = "rune_seal";
    public static final String RUNE_GLYPH = "rune_glyph";
    public static final String ELDER_RUNE = "elder_rune";

    /** @deprecated use {@link #RUNE_SHARD} */
    public static final String MANA_CRYSTAL = RUNE_SHARD;
    /** @deprecated use {@link #RUNE_SEAL} */
    public static final String MANA_GEM = RUNE_SEAL;
    /** @deprecated use {@link #RUNE_GLYPH} */
    public static final String MANA_STONE = RUNE_GLYPH;
    /** @deprecated use {@link #ELDER_RUNE} */
    public static final String MANA_RUNE = ELDER_RUNE;

    public String displayName() {
        return switch (itemId == null ? "" : itemId.toLowerCase()) {
            case RUNE_SEAL, "mana_gem", "gem", "mana_orb", "orb", "seal" -> "Rune Seal";
            case RUNE_GLYPH, "mana_stone", "stone", "manastone", "glyph" -> "Rune Glyph";
            case ELDER_RUNE, "mana_rune", "rune", "manarune", "elder" -> "Elder Rune";
            default -> "Rune Shard";
        };
    }

    public boolean isCrystal() {
        String id = itemId == null ? RUNE_SHARD : itemId.toLowerCase();
        return id.equals(RUNE_SHARD) || id.equals("mana_crystal") || id.equals("crystal") || id.equals("mana")
                || id.equals("shard");
    }

    public boolean isGem() {
        String id = itemId == null ? "" : itemId.toLowerCase();
        return id.equals(RUNE_SEAL) || id.equals("mana_gem") || id.equals("gem") || id.equals("mana_orb")
                || id.equals("orb") || id.equals("seal");
    }

    public boolean isStone() {
        String id = itemId == null ? "" : itemId.toLowerCase();
        return id.equals(RUNE_GLYPH) || id.equals("mana_stone") || id.equals("stone") || id.equals("manastone")
                || id.equals("glyph");
    }

    public boolean isRune() {
        String id = itemId == null ? "" : itemId.toLowerCase();
        return id.equals(ELDER_RUNE) || id.equals("mana_rune") || id.equals("rune") || id.equals("manarune")
                || id.equals("elder");
    }
}
