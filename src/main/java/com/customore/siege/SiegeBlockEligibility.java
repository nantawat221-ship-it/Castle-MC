package com.customore.siege;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import java.util.Optional;

/**
 * Shared rules for which blocks siege weapons may affect in wilderness vs claims.
 */
public final class SiegeBlockEligibility {

    private SiegeBlockEligibility() {
    }

    /** True for water, lava, bubble columns, and other fluid blocks. */
    public static boolean isLiquidOrFluid(Block block) {
        if (block == null) {
            return true;
        }
        Material type = block.getType();
        if (type.isAir()) {
            return false;
        }
        if (block.isLiquid()) {
            return true;
        }
        return type == Material.WATER
                || type == Material.LAVA
                || type == Material.BUBBLE_COLUMN;
    }

    /**
     * Soft wilderness block that siege weapons may damage with hardness-based HP.
     * Skips air, fluids, and world-indestructible blocks (bedrock, barriers, negative hardness).
     * Obsidian / crying obsidian are breakable (hardness-capped soft HP).
     */
    public static boolean isWildernessBreakable(SiegeConfig config, Block block) {
        if (block == null || block.getType().isAir() || !block.getType().isBlock()) {
            return false;
        }
        if (isLiquidOrFluid(block)) {
            return false;
        }
        Material type = block.getType();
        if (config.isWorldIndestructible(type)) {
            return false;
        }
        return type.getHardness() >= 0f;
    }

    /** Floor plant: player must click the top face; block above must be clear. */
    public static Optional<Block> resolveFloorPlant(Block clicked, BlockFace hitFace) {
        if (clicked == null || hitFace != BlockFace.UP) {
            return Optional.empty();
        }
        if (clicked.getType().isAir() || !clicked.getType().isBlock()) {
            return Optional.empty();
        }
        Block above = clicked.getRelative(BlockFace.UP);
        if (!above.getType().isAir() && !above.isReplaceable()) {
            return Optional.empty();
        }
        return Optional.of(clicked);
    }
}
