package com.customore.siege;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Shared ItemDisplay orientation helpers for siege engines. */
public final class SiegeDisplayMath {

    private SiegeDisplayMath() {
    }

    public static BlockFace normalizeFace(BlockFace hitFace) {
        if (hitFace == null || hitFace == BlockFace.SELF || !hitFace.isCartesian()) {
            return BlockFace.NORTH;
        }
        return hitFace;
    }

    public static BlockFace resolveHitFace(org.bukkit.entity.Player player, org.bukkit.block.Block block) {
        if (player == null || block == null) {
            return BlockFace.NORTH;
        }
        org.bukkit.util.RayTraceResult ray = player.rayTraceBlocks(6);
        if (ray != null && ray.getHitBlockFace() != null
                && ray.getHitBlock() != null
                && ray.getHitBlock().equals(block)) {
            return ray.getHitBlockFace();
        }
        float pitch = player.getLocation().getPitch();
        if (pitch >= 45f) {
            return BlockFace.UP;
        }
        if (pitch <= -45f) {
            return BlockFace.DOWN;
        }
        return player.getFacing();
    }

    public static float snapCardinalYaw(float yaw) {
        float n = ((yaw % 360f) + 360f) % 360f;
        int sector = Math.round(n / 90f) % 4;
        return sector * 90f;
    }

    public static Quaternionf alignModelTipTo(Vector worldDirection) {
        Vector3f to = new Vector3f(
                (float) worldDirection.getX(),
                (float) worldDirection.getY(),
                (float) worldDirection.getZ()
        );
        if (to.lengthSquared() < 1.0e-6f) {
            to.set(0f, 0f, -1f);
        } else {
            to.normalize();
        }
        return new Quaternionf().rotationTo(new Vector3f(-1f, 0f, 0f), to);
    }

    /**
     * Sapper charge: Y-axis JSON model under ItemDisplay FIXED.
     * Drill tip is at min-Y, so local tip direction is -Y.
     */
    public static Quaternionf alignSapperTipTo(Vector worldDirection) {
        Vector3f to = new Vector3f(
                (float) worldDirection.getX(),
                (float) worldDirection.getY(),
                (float) worldDirection.getZ()
        );
        if (to.lengthSquared() < 1.0e-6f) {
            to.set(0f, -1f, 0f);
        } else {
            to.normalize();
        }
        return new Quaternionf().rotationTo(new Vector3f(0f, -1f, 0f), to);
    }

    public static Quaternionf yawRotation(float yawDegrees) {
        float rad = (float) Math.toRadians(-yawDegrees);
        return new Quaternionf().rotateY(rad);
    }

    /**
     * Dominant axis from block center toward {@code toward} — used for HP hologram stick face.
     */
    public static BlockFace faceToward(Block block, Location toward) {
        if (block == null || toward == null || toward.getWorld() == null
                || !toward.getWorld().equals(block.getWorld())) {
            return BlockFace.NORTH;
        }
        double dx = toward.getX() - (block.getX() + 0.5);
        double dy = toward.getY() - (block.getY() + 0.5);
        double dz = toward.getZ() - (block.getZ() + 0.5);
        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);
        if (ay >= ax && ay >= az) {
            return dy >= 0 ? BlockFace.UP : BlockFace.DOWN;
        }
        if (ax >= az) {
            return dx >= 0 ? BlockFace.EAST : BlockFace.WEST;
        }
        return dz >= 0 ? BlockFace.SOUTH : BlockFace.NORTH;
    }

    /**
     * Stick HP text on the face toward the viewer when possible.
     * Avoids UP/DOWN “floating in air” labels for AoE (boomstick) and plane hits (ram)
     * when a side face toward the raider is available.
     */
    public static BlockFace resolveBlockHpFace(Block block, Location viewerEye, BlockFace preferred) {
        BlockFace pref = preferred == null || preferred == BlockFace.SELF ? null : preferred;
        if (viewerEye != null && block != null
                && viewerEye.getWorld() != null
                && viewerEye.getWorld().equals(block.getWorld())) {
            BlockFace toward = faceToward(block, viewerEye);
            if (toward != BlockFace.UP && toward != BlockFace.DOWN) {
                return toward;
            }
            if (pref != null && pref != BlockFace.UP && pref != BlockFace.DOWN && pref.isCartesian()) {
                return pref;
            }
            return toward;
        }
        if (pref != null && pref.isCartesian()) {
            if (pref == BlockFace.UP || pref == BlockFace.DOWN) {
                return BlockFace.NORTH;
            }
            return pref;
        }
        return BlockFace.NORTH;
    }
}
