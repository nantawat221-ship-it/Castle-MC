package com.customore.siege;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreTracker;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sapper Charge: plant on claim floor next to a Protected wall → dig + crawl animation → sphere boom.
 */
public final class SiegeSapperChargeService {

    /** Fraction of dig time spent burying into the floor before crawling. */
    private static final double DIG_IN_FRACTION = 0.22;
    private static final long ANIM_PERIOD_TICKS = 2L;

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<UUID, DeployedSapper> byOwner = new ConcurrentHashMap<>();
    private SiegeCastleGateService castleGateService;

    public SiegeSapperChargeService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
    }

    public void setCastleGateService(SiegeCastleGateService castleGateService) {
        this.castleGateService = castleGateService;
    }

    public boolean hasActive(UUID ownerId) {
        return ownerId != null && byOwner.containsKey(ownerId);
    }

    /**
     * @return empty if plant denied (caller plays deny); otherwise the target wall block
     */
    public Optional<String> denyReason(Player player, Block floor) {
        if (player == null || floor == null) {
            return Optional.of("Invalid plant.");
        }
        if (hasActive(player.getUniqueId())) {
            return Optional.of("Only one Sapper Charge at a time — wait for the dig to finish.");
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(floor);
        if (claimOpt.isEmpty()) {
            if (siegeService.findCoreBlock(floor).isPresent()) {
                return Optional.of("Cannot plant on the Castle Core.");
            }
            return Optional.of("Sapper Charge only works inside a Castle Core claim.");
        }
        SiegeCore core = claimOpt.get();
        if (core.getState() == CoreState.DECAYED) {
            return Optional.of("This claim has decayed.");
        }
        if (siegeService.findCoreBlock(floor).isPresent()) {
            return Optional.of("Cannot plant on the Castle Core.");
        }
        if (siegeService.isRaidLootChest(core, floor)) {
            return Optional.of("Cannot plant on claim chests.");
        }
        if (siegeService.getConfig().isMemberOnlyUnbreakable(floor.getType())) {
            return Optional.of("Cannot plant on beds.");
        }
        if (isProtectionWall(floor)) {
            return Optional.of("Cannot plant on walls — use the floor next to a Protected wall.");
        }
        if (findTargetWall(floor, player).isEmpty()) {
            return Optional.of("No Protected wall in front nearby — face a reinforce wall and plant on the floor.");
        }
        return Optional.empty();
    }

    /** ItemDisplay scale for planted sapper charge. */
    static final float PLANT_SCALE = 0.95f;
    /**
     * Lift in block units so the model bottom (NONE space center -0.5) sits on the anchor.
     * Applied as transformation translation while the entity sits on the floor top.
     */
    private static final float FLOOR_LIFT = 0.5f;
    /** FIXED preview slot applies 90° Y in sapper_charge.json — compensate when yawing toward wall. */
    private static final float PREVIEW_MODEL_YAW_OFFSET = -90f;

    /** Target wall for placement preview glow (from resolved plant floor). */
    public Optional<Block> previewTargetWall(Player player, Block floor) {
        return findTargetWall(floor, player);
    }

    /** Anchor on the floor block top center. */
    public Location floorPlantLocation(Block floor) {
        if (floor == null || floor.getWorld() == null) {
            return null;
        }
        return floor.getLocation().add(0.5, 1.0, 0.5);
    }

    /**
     * Deploy start pose: FIXED keeps the Y-axis model upright with tip already at min-Y (down).
     * Dig animation then tips the charge with {@link SiegeDisplayMath#alignSapperTipTo}.
     */
    public Transformation floorPlantTransformation(float scale) {
        float s = Math.max(0.01f, scale);
        return sapperTransformation(s, new Quaternionf());
    }

    Transformation sapperTransformation(float scale, Quaternionf rotation) {
        float s = Math.max(0.01f, scale);
        return new Transformation(
                new Vector3f(0f, FLOOR_LIFT * s, 0f),
                rotation,
                new Vector3f(s, s, s),
                new Quaternionf()
        );
    }

    /** Preview-only: upright on floor, yaw toward resolved target wall (FIXED transform space). */
    public Transformation previewFloorPlantTransformation(Block floor, Player player, float scale) {
        float s = Math.max(0.01f, scale);
        float yaw = resolvePreviewYaw(floor, player);
        Quaternionf rot = SiegeDisplayMath.yawRotation(yaw + PREVIEW_MODEL_YAW_OFFSET);
        return new Transformation(
                new Vector3f(0f, FLOOR_LIFT * s, 0f),
                rot,
                new Vector3f(s, s, s),
                new Quaternionf()
        );
    }

    private float resolvePreviewYaw(Block floor, Player player) {
        if (floor != null) {
            Optional<Block> wall = findTargetWall(floor, player);
            if (wall.isPresent()) {
                return yawTowardWall(floor, wall.get());
            }
        }
        return player == null ? 0f : player.getLocation().getYaw();
    }

    private static float yawTowardWall(Block floor, Block wall) {
        double dx = (wall.getX() + 0.5) - (floor.getX() + 0.5);
        double dz = (wall.getZ() + 0.5) - (floor.getZ() + 0.5);
        if (dx * dx + dz * dz < 1.0e-8) {
            return 0f;
        }
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    public boolean deploy(Player player, Block floor) {
        Optional<String> deny = denyReason(player, floor);
        if (deny.isPresent()) {
            return false;
        }
        Block wall = findTargetWall(floor, player).orElse(null);
        if (wall == null) {
            return false;
        }
        World world = floor.getWorld();
        if (world == null) {
            return false;
        }

        Location start = floorPlantLocation(floor);
        Location buried = floor.getLocation().add(0.5, 0.22, 0.5);
        Location wallApproach = wall.getLocation().add(0.5, 0.28, 0.5);
        // Stop just short of wall center so charge looks like it reaches the foundation
        Vector toWall = wallApproach.toVector().subtract(buried.toVector());
        double wallDist = toWall.length();
        if (wallDist > 0.01) {
            toWall.multiply(Math.max(0.15, wallDist - 0.35) / wallDist);
            wallApproach = buried.clone().add(toWall);
        }

        ItemStack visual = siegeService.getItems().createToolItem(SiegeToolType.SAPPER_CHARGE);
        visual.setAmount(1);

        Vector crawlDir = wallApproach.toVector().subtract(start.toVector());
        if (crawlDir.lengthSquared() < 1.0e-6) {
            crawlDir = new Vector(0, -1, 0);
        } else {
            crawlDir.normalize();
        }
        // Tip down at plant (FIXED / identity); dig anim tips toward the wall
        Transformation plantXform = floorPlantTransformation(PLANT_SCALE);

        ItemDisplay charge = world.spawn(start, ItemDisplay.class, d -> {
            d.setItemStack(visual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            d.setGlowColorOverride(Color.fromRGB(40, 220, 210));
            d.setGlowing(true);
            d.setBrightness(new Display.Brightness(14, 14));
            d.setPersistent(false);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration((int) ANIM_PERIOD_TICKS);
            d.setTeleportDuration((int) ANIM_PERIOD_TICKS);
            d.setTransformation(plantXform);
        });

        Location holoLoc = floor.getLocation().add(0.5, 1.35, 0.5);
        TextDisplay hologram = world.spawn(holoLoc, TextDisplay.class, d -> {
            d.setPersistent(false);
            d.setBillboard(Display.Billboard.CENTER);
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setSeeThrough(true);
            d.setShadowed(true);
            d.setBackgroundColor(Color.fromARGB(160, 40, 28, 16));
            d.setTextOpacity((byte) 255);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f(),
                    new Vector3f(0.5f, 0.5f, 0.5f),
                    new AxisAngle4f()
            ));
            d.setLineWidth(90);
            d.setTeleportDuration((int) ANIM_PERIOD_TICKS);
        });

        int digSeconds = siegeService.getConfig().getSapperDigSeconds();
        int totalTicks = Math.max((int) ANIM_PERIOD_TICKS, digSeconds * 20);
        DeployedSapper sapper = new DeployedSapper(
                player.getUniqueId(),
                floor.getLocation().clone(),
                wall.getLocation().clone(),
                start.clone(),
                buried.clone(),
                wallApproach.clone(),
                charge.getUniqueId(),
                hologram.getUniqueId(),
                digSeconds,
                totalTicks
        );
        byOwner.put(player.getUniqueId(), sapper);
        updateHologram(sapper);
        world.playSound(start, Sound.BLOCK_GRAVEL_BREAK, SoundCategory.BLOCKS, 0.9f, 0.7f);
        world.playSound(start, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.BLOCKS, 0.6f, 0.5f);
        world.spawnParticle(Particle.BLOCK, start, 18, 0.2, 0.15, 0.2, 0.02,
                floor.getBlockData());
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS, SiegeFeedback.label("Sapper"), SiegeFeedback.plain(" planted", SiegeFeedback.SUCCESS), SiegeFeedback.dash(), SiegeFeedback.plain("digging under the wall…", SiegeFeedback.SUCCESS)));

        sapper.task = plugin.getServer().getScheduler().runTaskTimer(plugin,
                () -> tick(sapper), ANIM_PERIOD_TICKS, ANIM_PERIOD_TICKS);
        return true;
    }

    public void clearAll() {
        for (UUID owner : Map.copyOf(byOwner).keySet()) {
            DeployedSapper sapper = byOwner.remove(owner);
            if (sapper != null) {
                finish(sapper, false);
            }
        }
    }

    private void tick(DeployedSapper sapper) {
        if (sapper == null || !byOwner.containsKey(sapper.ownerId)) {
            return;
        }
        World world = sapper.floorLoc.getWorld();
        if (world == null) {
            finish(sapper, false);
            return;
        }
        Block floor = sapper.floorLoc.getBlock();
        Optional<SiegeCore> claim = siegeService.findClaimAt(floor);
        if (claim.isEmpty() || claim.get().getState() == CoreState.DECAYED) {
            finish(sapper, false);
            return;
        }

        sapper.elapsedTicks += (int) ANIM_PERIOD_TICKS;
        double progress = Math.min(1.0, (double) sapper.elapsedTicks / (double) sapper.totalTicks);
        animateCharge(sapper, progress);
        digFx(sapper, progress);

        int secondsLeft = Math.max(0, (int) Math.ceil((sapper.totalTicks - sapper.elapsedTicks) / 20.0));
        if (secondsLeft != sapper.secondsLeft) {
            sapper.secondsLeft = secondsLeft;
            updateHologram(sapper);
        }

        if (sapper.elapsedTicks >= sapper.totalTicks) {
            finish(sapper, true);
        }
    }

    private void animateCharge(DeployedSapper sapper, double progress) {
        ItemDisplay charge = findItemDisplay(sapper.chargeId);
        if (charge == null || !charge.isValid()) {
            return;
        }

        Location loc;
        Vector tipDir;
        float scale;
        float spin;
        if (progress <= DIG_IN_FRACTION) {
            // Phase 1: sink into the floor — tip points down, spins while burying
            double t = easeInOut(progress / DIG_IN_FRACTION);
            loc = lerp(sapper.startLoc, sapper.buriedLoc, t);
            tipDir = new Vector(0, -1, 0);
            scale = 0.95f - (float) (t * 0.08f);
            spin = (float) (t * Math.PI * 4);
            if (progress < 0.05 || (sapper.elapsedTicks / ANIM_PERIOD_TICKS) % 4 == 0) {
                World w = loc.getWorld();
                if (w != null) {
                    w.playSound(loc, Sound.BLOCK_GRAVEL_HIT, SoundCategory.BLOCKS, 0.35f, 0.65f);
                }
            }
        } else {
            // Phase 2: crawl underground toward the wall — tip leads
            double t = easeInOut((progress - DIG_IN_FRACTION) / (1.0 - DIG_IN_FRACTION));
            loc = lerp(sapper.buriedLoc, sapper.wallApproachLoc, t);
            loc.add(0, Math.sin(t * Math.PI * 4) * 0.03, 0);
            tipDir = sapper.wallApproachLoc.toVector().subtract(sapper.buriedLoc.toVector());
            if (tipDir.lengthSquared() < 1.0e-6) {
                tipDir = new Vector(0, 0, 1);
            } else {
                tipDir.normalize();
            }
            // Blend from down to wall during first part of crawl
            if (t < 0.2) {
                double blend = t / 0.2;
                tipDir = new Vector(0, -1, 0).multiply(1.0 - blend).add(tipDir.clone().multiply(blend));
                if (tipDir.lengthSquared() > 1.0e-6) {
                    tipDir.normalize();
                }
            }
            scale = 0.85f;
            spin = (float) (t * Math.PI * 10);
        }

        Quaternionf rot = tipToward(tipDir);
        // Spin around local tip axis (model -Y)
        rot.rotateAxis(spin, 0f, -1f, 0f);

        charge.setInterpolationDelay(0);
        charge.setInterpolationDuration((int) ANIM_PERIOD_TICKS);
        charge.setTeleportDuration((int) ANIM_PERIOD_TICKS);
        charge.teleport(loc);
        charge.setTransformation(sapperTransformation(scale, rot));

        TextDisplay hologram = findTextDisplay(sapper.hologramId);
        if (hologram != null && hologram.isValid()) {
            Location holo = loc.clone().add(0, 0.95, 0);
            hologram.setTeleportDuration((int) ANIM_PERIOD_TICKS);
            hologram.teleport(holo);
        }
    }

    private void digFx(DeployedSapper sapper, double progress) {
        ItemDisplay charge = findItemDisplay(sapper.chargeId);
        Location at = charge != null && charge.isValid()
                ? charge.getLocation()
                : sapper.buriedLoc;
        World world = at.getWorld();
        if (world == null) {
            return;
        }
        Block floor = sapper.floorLoc.getBlock();
        world.spawnParticle(Particle.BLOCK, at.clone().add(0, 0.1, 0), 8, 0.18, 0.08, 0.18, 0.02,
                floor.getBlockData());
        if (progress > DIG_IN_FRACTION) {
            world.spawnParticle(Particle.SMOKE, at, 2, 0.08, 0.04, 0.08, 0.005);
            Location ahead = lerp(at, sapper.wallApproachLoc, 0.35);
            world.spawnParticle(Particle.CRIT, ahead, 2, 0.05, 0.05, 0.05, 0);
            if ((sapper.elapsedTicks / ANIM_PERIOD_TICKS) % 5 == 0) {
                world.playSound(at, Sound.BLOCK_ROOTED_DIRT_HIT, SoundCategory.BLOCKS, 0.4f,
                        0.55f + (float) (Math.random() * 0.25));
            }
        } else {
            world.spawnParticle(Particle.BLOCK, sapper.startLoc.clone().add(0, -0.2, 0),
                    12, 0.22, 0.1, 0.22, 0.03, floor.getBlockData());
        }
    }

    private void updateHologram(DeployedSapper sapper) {
        TextDisplay display = findTextDisplay(sapper.hologramId);
        if (display == null || !display.isValid()) {
            return;
        }
        String phase = sapper.progress() <= DIG_IN_FRACTION ? "BURYING  " : "DIGGING  ";
        display.text(Component.text()
                .append(Component.text(phase, NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(Math.max(0, sapper.secondsLeft) + "s", NamedTextColor.YELLOW))
                .build());
    }

    private void finish(DeployedSapper sapper, boolean boom) {
        byOwner.remove(sapper.ownerId);
        if (sapper.task != null) {
            sapper.task.cancel();
            sapper.task = null;
        }
        ItemDisplay charge = findItemDisplay(sapper.chargeId);
        Location boomFxAt = sapper.wallLoc.clone().add(0.5, 0.5, 0.5);
        if (charge != null && charge.isValid()) {
            boomFxAt = charge.getLocation().clone();
            charge.remove();
        }
        TextDisplay hologram = findTextDisplay(sapper.hologramId);
        if (hologram != null && hologram.isValid()) {
            hologram.remove();
        }
        if (boom) {
            detonate(sapper, boomFxAt);
        }
    }

    private void detonate(DeployedSapper sapper, Location fxAt) {
        World world = sapper.wallLoc.getWorld();
        if (world == null) {
            return;
        }
        Location at = sapper.wallLoc.clone().add(0.5, 0.5, 0.5);
        Location fx = fxAt != null ? fxAt : at;
        playDramaticBlast(world, fx, at);

        int radius = siegeService.getConfig().getSapperRadius();
        int damage = siegeService.getConfig().getSapperDamagePerBlast();
        BlockFace hpFace = BlockFace.NORTH;
        Player viewer = Bukkit.getPlayer(sapper.ownerId);
        if (viewer != null && viewer.isOnline()) {
            hpFace = faceToward(sapper.wallLoc.getBlock(), viewer.getEyeLocation());
        }
        boolean gateHit = false;
        if (castleGateService != null) {
            gateHit = castleGateService.damageGatesNear(
                    at, Math.max(1.0, radius) + 1.5, damage, hpFace, sapper.ownerId) > 0;
        }
        BlastResult blast = siegeService.blastSiegeSphere(
                at, radius, damage, sapper.ownerId, hpFace, null);
        int damaged = blast.damaged();
        int destroyed = blast.destroyed();

        Player owner = Bukkit.getPlayer(sapper.ownerId);
        if (owner != null && owner.isOnline()) {
            if (gateHit) {
                SiegeFeedback.success(owner, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                        SiegeFeedback.label("Sapper"),
                        SiegeFeedback.plain(" blasted a ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.label("castle gate"),
                        SiegeFeedback.plain(" for ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(String.valueOf(damage)),
                        SiegeFeedback.plain(" HP", SiegeFeedback.SUCCESS)));
            }
            if (destroyed > 0 || damaged > 0) {
                SiegeFeedback.success(owner, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                        SiegeFeedback.label("Sapper"),
                        SiegeFeedback.plain(" hit ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(String.valueOf(damaged)),
                        SiegeFeedback.plain(" block(s)", SiegeFeedback.SUCCESS),
                        SiegeFeedback.sep(),
                        SiegeFeedback.plain("destroyed ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(String.valueOf(destroyed))));
            } else if (!gateHit) {
                SiegeFeedback.warn(owner, SiegeFeedback.line(SiegeFeedback.WARN, SiegeFeedback.label("Sapper"), SiegeFeedback.plain(" boom", SiegeFeedback.WARN), SiegeFeedback.dash(), SiegeFeedback.bold("nothing in range", SiegeFeedback.WARN)));
            }
        }
    }

    private void playDramaticBlast(World world, Location fx, Location wallCenter) {
        world.playSound(fx, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 1.6f, 0.55f);
        world.playSound(fx, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 1.1f, 0.9f);
        world.playSound(fx, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, SoundCategory.BLOCKS, 0.7f, 0.75f);
        world.playSound(fx, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, SoundCategory.WEATHER, 0.45f, 0.85f);
        world.playSound(fx, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.55f, 0.45f);

        world.spawnParticle(Particle.EXPLOSION_EMITTER, fx, 1);
        world.spawnParticle(Particle.EXPLOSION, fx, 6, 0.55, 0.45, 0.55, 0.02);
        world.spawnParticle(Particle.FLASH, fx, 2, 0, 0, 0, 0, Color.fromRGB(255, 200, 120));
        world.spawnParticle(Particle.FLAME, fx, 70, 0.85, 0.65, 0.85, 0.09);
        world.spawnParticle(Particle.SOUL_FIRE_FLAME, fx, 28, 0.55, 0.4, 0.55, 0.04);
        world.spawnParticle(Particle.LARGE_SMOKE, fx, 40, 0.7, 0.55, 0.7, 0.04);
        world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, fx, 18, 0.5, 0.35, 0.5, 0.01);
        world.spawnParticle(Particle.LAVA, fx, 22, 0.55, 0.4, 0.55, 0);
        world.spawnParticle(Particle.ASH, fx, 50, 0.9, 0.6, 0.9, 0.02);
        world.spawnParticle(Particle.CRIT, fx, 35, 0.8, 0.5, 0.8, 0.15);

        Location echo = wallCenter.clone();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            World w = echo.getWorld();
            if (w == null) {
                return;
            }
            w.playSound(echo, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 0.9f, 0.7f);
            w.spawnParticle(Particle.EXPLOSION, echo, 3, 0.4, 0.35, 0.4, 0.01);
            w.spawnParticle(Particle.FLAME, echo, 30, 0.6, 0.45, 0.6, 0.06);
            w.spawnParticle(Particle.LARGE_SMOKE, echo, 20, 0.55, 0.4, 0.55, 0.03);
            w.spawnParticle(Particle.SOUL_FIRE_FLAME, echo, 12, 0.4, 0.3, 0.4, 0.03);
        }, 3L);
    }

    Optional<Block> findTargetWall(Block floor, Player player) {
        if (floor == null) {
            return Optional.empty();
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(floor);
        if (claimOpt.isEmpty() || claimOpt.get().getState() == CoreState.DECAYED) {
            return Optional.empty();
        }
        return findTargetProtectedWall(floor, player);
    }

    /**
     * Square seek (Chebyshev radius, diagonals OK). Prefer walls the player is facing,
     * then closer / same-height foundation blocks. Avoids sniping a random side wall.
     */
    Optional<Block> findTargetProtectedWall(Block floor, Player player) {
        return seekWallCandidate(floor, player, this::isProtectionWall);
    }

    private Optional<Block> seekWallCandidate(
            Block floor, Player player, java.util.function.Predicate<Block> wallTest
    ) {
        int range = siegeService.getConfig().getSapperWallSeekRange();
        Vector look = player == null
                ? new Vector(0, 0, 1)
                : player.getLocation().getDirection().clone().setY(0);
        if (look.lengthSquared() < 1.0e-6) {
            look = new Vector(0, 0, 1);
        } else {
            look.normalize();
        }

        Block bestForward = null;
        double bestForwardScore = Double.POSITIVE_INFINITY;
        Block bestAny = null;
        double bestAnyScore = Double.POSITIVE_INFINITY;

        double fx = floor.getX() + 0.5;
        double fz = floor.getZ() + 0.5;
        boolean claimMode = siegeService.findClaimAt(floor)
                .map(c -> c.getState() != CoreState.DECAYED)
                .orElse(false);

        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -range; dx <= range; dx++) {
                for (int dz = -range; dz <= range; dz++) {
                    int cheb = Math.max(Math.abs(dx), Math.abs(dz));
                    if (cheb < 1 || cheb > range) {
                        continue;
                    }
                    Block candidate = floor.getRelative(dx, dy, dz);
                    if (!wallTest.test(candidate)) {
                        continue;
                    }
                    if (claimMode) {
                        Optional<SiegeCore> claim = siegeService.findClaimAt(candidate);
                        if (claim.isEmpty() || claim.get().getState() == CoreState.DECAYED) {
                            continue;
                        }
                    } else if (siegeService.findCoreBlock(candidate).isPresent()) {
                        continue;
                    }

                    double cx = candidate.getX() + 0.5;
                    double cz = candidate.getZ() + 0.5;
                    Vector toWall = new Vector(cx - fx, 0, cz - fz);
                    double horiz = toWall.length();
                    if (horiz < 1.0e-6) {
                        continue;
                    }
                    toWall.multiply(1.0 / horiz);
                    double lookDot = toWall.dot(look);

                    double heightPenalty = dy < 0 ? 0.75 : (dy > 0 ? 0.15 : 0.0);
                    double score = horiz + heightPenalty - Math.max(0.0, lookDot) * 2.5;

                    if (score < bestAnyScore) {
                        bestAnyScore = score;
                        bestAny = candidate;
                    }
                    if (lookDot >= 0.15 && score < bestForwardScore) {
                        bestForwardScore = score;
                        bestForward = candidate;
                    }
                }
            }
        }
        return Optional.ofNullable(bestForward != null ? bestForward : bestAny);
    }

    private boolean isProtectionWall(Block block) {
        if (block == null) {
            return false;
        }
        Optional<String> oreId = OreTracker.getOreId(block);
        return oreId.isPresent() && siegeService.getConfig().isProtectionBlockId(oreId.get());
    }

    /** Dominant axis from block center toward {@code toward} — used for HP label stick face. */
    private static BlockFace faceToward(Block block, Location toward) {
        return SiegeDisplayMath.faceToward(block, toward);
    }

    private static Location lerp(Location a, Location b, double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return new Location(
                a.getWorld(),
                a.getX() + (b.getX() - a.getX()) * t,
                a.getY() + (b.getY() - a.getY()) * t,
                a.getZ() + (b.getZ() - a.getZ()) * t
        );
    }

    private static double easeInOut(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return t * t * (3.0 - 2.0 * t);
    }

    /** Point model drill tip (local -Y) along world direction. */
    private static Quaternionf tipToward(Vector worldDirection) {
        return SiegeDisplayMath.alignSapperTipTo(worldDirection);
    }

    private ItemDisplay findItemDisplay(UUID id) {
        if (id == null) {
            return null;
        }
        var entity = Bukkit.getEntity(id);
        return entity instanceof ItemDisplay display ? display : null;
    }

    private TextDisplay findTextDisplay(UUID id) {
        if (id == null) {
            return null;
        }
        var entity = Bukkit.getEntity(id);
        return entity instanceof TextDisplay display ? display : null;
    }
}
