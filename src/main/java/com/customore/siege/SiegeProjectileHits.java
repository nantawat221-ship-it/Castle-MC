package com.customore.siege;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Resolves siege projectile impact to a solid block + stick face.
 * Snowballs often report a null face or zeroed velocity on hit; without this
 * stick/blast centers land in air beside (or away from) the intended wall.
 */
public final class SiegeProjectileHits {

    private static final double STICK_OUTSET = 0.52;
    private static final BlockFace[] CARTESIAN = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST,
            BlockFace.UP, BlockFace.DOWN
    };

    private SiegeProjectileHits() {
    }

    public record ResolvedHit(Block solid, BlockFace face, Location stickLocation) {
        public Location blastCenter() {
            if (solid == null || solid.getWorld() == null) {
                return stickLocation;
            }
            return solid.getLocation().add(0.5, 0.5, 0.5);
        }
    }

    public static ResolvedHit resolve(ProjectileHitEvent event, Projectile projectile) {
        Location fallback = projectile != null && projectile.getLocation().getWorld() != null
                ? projectile.getLocation().clone()
                : null;
        Vector vel = projectile != null ? projectile.getVelocity().clone() : null;

        Block hitBlock = event != null ? event.getHitBlock() : null;
        BlockFace hitFace = event != null ? event.getHitBlockFace() : null;
        if (isSolid(hitBlock)) {
            BlockFace face = normalizeFace(hitFace, hitBlock, fallback, vel);
            return ofSolid(hitBlock, face);
        }

        ResolvedHit traced = rayTraceSolid(projectile, vel);
        if (traced != null) {
            return traced;
        }

        Entity hitEntity = event != null ? event.getHitEntity() : null;
        if (hitEntity != null) {
            ResolvedHit fromEntity = rayTraceToward(hitEntity.getLocation().add(0, 0.5, 0), vel);
            if (fromEntity != null) {
                return fromEntity;
            }
            Location at = hitEntity.getLocation().add(0, 0.5, 0);
            ResolvedHit adjacent = findAdjacentSolid(at);
            if (adjacent != null) {
                return adjacent;
            }
            return new ResolvedHit(null, BlockFace.UP, at);
        }

        if (fallback != null) {
            ResolvedHit adjacent = findAdjacentSolid(fallback);
            if (adjacent != null) {
                return adjacent;
            }
            Block inside = fallback.getBlock();
            if (isSolid(inside)) {
                BlockFace face = normalizeFace(null, inside, fallback, vel);
                return ofSolid(inside, face);
            }
            return new ResolvedHit(null, BlockFace.UP, fallback);
        }

        return new ResolvedHit(null, BlockFace.UP, null);
    }

    /**
     * Prefer the solid block a stuck explosive is attached to when the display
     * sits slightly outside that block (in air along {@code stickFace}).
     */
    public static Location blastCenterFromStick(Location stickAt, BlockFace stickFace) {
        if (stickAt == null || stickAt.getWorld() == null) {
            return stickAt;
        }
        Block cell = stickAt.getBlock();
        if (isSolid(cell)) {
            return cell.getLocation().add(0.5, 0.5, 0.5);
        }
        BlockFace face = SiegeDisplayMath.normalizeFace(stickFace);
        Block solid = cell.getRelative(face.getOppositeFace());
        if (isSolid(solid)) {
            return solid.getLocation().add(0.5, 0.5, 0.5);
        }
        ResolvedHit adjacent = findAdjacentSolid(stickAt);
        if (adjacent != null && adjacent.solid() != null) {
            return adjacent.blastCenter();
        }
        return stickAt.clone();
    }

    private static ResolvedHit ofSolid(Block solid, BlockFace face) {
        BlockFace f = SiegeDisplayMath.normalizeFace(face);
        Location stick = solid.getLocation().add(0.5, 0.5, 0.5)
                .add(f.getDirection().multiply(STICK_OUTSET));
        return new ResolvedHit(solid, f, stick);
    }

    private static ResolvedHit rayTraceSolid(Projectile projectile, Vector vel) {
        if (projectile == null || projectile.getWorld() == null) {
            return null;
        }
        Location loc = projectile.getLocation();
        Vector dir = directionOrNull(vel);
        if (dir != null) {
            // Back up slightly then cast along travel — works even if impact zeroed most speed.
            Location start = loc.clone().subtract(dir.clone().multiply(0.75));
            RayTraceResult ray = projectile.getWorld().rayTraceBlocks(
                    start, dir, 2.5, FluidCollisionMode.NEVER, true);
            if (ray != null && isSolid(ray.getHitBlock())) {
                BlockFace face = ray.getHitBlockFace() != null
                        ? ray.getHitBlockFace()
                        : faceFromVelocity(dir);
                return ofSolid(ray.getHitBlock(), face);
            }
            // Also cast backward in case we already clipped through.
            RayTraceResult back = projectile.getWorld().rayTraceBlocks(
                    loc, dir.clone().multiply(-1), 2.0, FluidCollisionMode.NEVER, true);
            if (back != null && isSolid(back.getHitBlock())) {
                BlockFace face = back.getHitBlockFace() != null
                        ? back.getHitBlockFace()
                        : faceFromVelocity(dir);
                return ofSolid(back.getHitBlock(), face);
            }
        }
        return findAdjacentSolid(loc);
    }

    private static ResolvedHit rayTraceToward(Location target, Vector vel) {
        if (target == null || target.getWorld() == null) {
            return null;
        }
        Vector dir = directionOrNull(vel);
        Location start = dir != null
                ? target.clone().subtract(dir.clone().multiply(1.25))
                : target.clone().add(0, 0.8, 0);
        Vector cast = dir != null ? dir : new Vector(0, -1, 0);
        RayTraceResult ray = target.getWorld().rayTraceBlocks(
                start, cast, 2.5, FluidCollisionMode.NEVER, true);
        if (ray != null && isSolid(ray.getHitBlock())) {
            BlockFace face = ray.getHitBlockFace() != null
                    ? ray.getHitBlockFace()
                    : faceFromVelocity(cast);
            return ofSolid(ray.getHitBlock(), face);
        }
        return findAdjacentSolid(target);
    }

    private static ResolvedHit findAdjacentSolid(Location at) {
        if (at == null || at.getWorld() == null) {
            return null;
        }
        Block air = at.getBlock();
        if (isSolid(air)) {
            return ofSolid(air, BlockFace.UP);
        }
        Block best = null;
        BlockFace bestFace = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockFace towardSolid : CARTESIAN) {
            Block solid = air.getRelative(towardSolid);
            if (!isSolid(solid)) {
                continue;
            }
            double dist = solid.getLocation().add(0.5, 0.5, 0.5).distanceSquared(at);
            if (dist < bestDist) {
                bestDist = dist;
                best = solid;
                // Face of the solid that points toward the projectile (air cell).
                bestFace = towardSolid.getOppositeFace();
            }
        }
        return best == null ? null : ofSolid(best, bestFace);
    }

    private static BlockFace normalizeFace(BlockFace reported, Block solid, Location from, Vector vel) {
        if (reported != null && reported != BlockFace.SELF && reported.isCartesian()) {
            return reported;
        }
        Vector dir = directionOrNull(vel);
        if (dir != null) {
            return faceFromVelocity(dir);
        }
        if (from != null && solid != null) {
            // faceToward returns the face of the solid that points at the projectile.
            return SiegeDisplayMath.faceToward(solid, from);
        }
        return BlockFace.UP;
    }

    /** Incoming travel direction → face of the block that was struck. */
    private static BlockFace faceFromVelocity(Vector vel) {
        double ax = Math.abs(vel.getX());
        double ay = Math.abs(vel.getY());
        double az = Math.abs(vel.getZ());
        if (ay >= ax && ay >= az) {
            return vel.getY() > 0 ? BlockFace.DOWN : BlockFace.UP;
        }
        if (ax >= az) {
            return vel.getX() > 0 ? BlockFace.WEST : BlockFace.EAST;
        }
        return vel.getZ() > 0 ? BlockFace.NORTH : BlockFace.SOUTH;
    }

    private static Vector directionOrNull(Vector vel) {
        if (vel == null || vel.lengthSquared() < 1.0e-8) {
            return null;
        }
        return vel.clone().normalize();
    }

    private static boolean isSolid(Block block) {
        return block != null
                && !block.getType().isAir()
                && block.getType().isBlock()
                && !SiegeBlockEligibility.isLiquidOrFluid(block);
    }
}
