package com.customore.ore;

import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Marker;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.VoxelShape;

import java.util.Collection;

/**
 * Vanilla-like check: solid blocks cannot be placed intersecting entity hitboxes
 * (players, mobs, boats, etc.). Non-colliding blocks (torches) are unaffected.
 */
public final class PlaceEntityCheck {

    private PlaceEntityCheck() {
    }

    /**
     * @return true if placement should be denied because an entity occupies the space
     */
    public static boolean isBlocked(Block target, BlockData data, Player placer) {
        if (target == null || target.getWorld() == null || data == null) {
            return false;
        }
        VoxelShape shape;
        try {
            shape = data.getCollisionShape(target.getLocation());
        } catch (Throwable ignored) {
            shape = null;
        }
        Collection<BoundingBox> localBoxes = shape == null ? null : shape.getBoundingBoxes();
        if (localBoxes == null || localBoxes.isEmpty()) {
            // No collision shape (torch, etc.) — entities do not block placement.
            return false;
        }

        World world = target.getWorld();
        int bx = target.getX();
        int by = target.getY();
        int bz = target.getZ();

        for (BoundingBox local : localBoxes) {
            // Slight inset matches vanilla "almost touching" tolerance.
            BoundingBox worldBox = new BoundingBox(
                    bx + local.getMinX() + 1.0E-5,
                    by + local.getMinY() + 1.0E-5,
                    bz + local.getMinZ() + 1.0E-5,
                    bx + local.getMaxX() - 1.0E-5,
                    by + local.getMaxY() - 1.0E-5,
                    bz + local.getMaxZ() - 1.0E-5
            );
            if (worldBox.getWidthX() <= 0 || worldBox.getHeight() <= 0 || worldBox.getWidthZ() <= 0) {
                continue;
            }
            for (Entity entity : world.getNearbyEntities(worldBox)) {
                if (blocksPlacement(entity, placer) && entity.getBoundingBox().overlaps(worldBox)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Full-cube check when BlockData is not available yet (custom ore hosts). */
    public static boolean isBlockedFullCube(Block target, Player placer) {
        if (target == null || target.getWorld() == null) {
            return false;
        }
        BoundingBox worldBox = BoundingBox.of(target).expand(-1.0E-5);
        for (Entity entity : target.getWorld().getNearbyEntities(worldBox)) {
            if (blocksPlacement(entity, placer) && entity.getBoundingBox().overlaps(worldBox)) {
                return true;
            }
        }
        return false;
    }

    private static boolean blocksPlacement(Entity entity, Player placer) {
        if (entity == null || !entity.isValid()) {
            return false;
        }
        // Soft / non-blocking entities (vanilla ignores these for place checks).
        if (entity instanceof Item
                || entity instanceof ExperienceOrb
                || entity instanceof AbstractArrow
                || entity instanceof AreaEffectCloud
                || entity instanceof Marker) {
            return false;
        }
        if (entity instanceof Player player) {
            if (player.getGameMode() == GameMode.SPECTATOR) {
                return false;
            }
        }
        return true;
    }
}
