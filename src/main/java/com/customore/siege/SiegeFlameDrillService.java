package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Flame Drill: plant on a claim wall, bore 1×1 inward with fast 2-HP ticks
 * (200 budget). Members and raiders can use; only outsiders start RAID.
 */
public final class SiegeFlameDrillService {

    private static final int PUNCH_IN_TICKS = 2;
    private static final int PUNCH_OUT_TICKS = 2;
    private static final float PUNCH_DEPTH = 0.15f;
    private static final float SPIN_RAD_PER_TICK = 0.55f;

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<UUID, DeployedDrill> active = new ConcurrentHashMap<>();

    public SiegeFlameDrillService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
    }

    public void clearAll() {
        for (DeployedDrill drill : List.copyOf(active.values())) {
            finish(drill, false, false);
        }
        active.clear();
    }

    public boolean hasActiveDrill(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        for (DeployedDrill drill : active.values()) {
            if (!drill.finished && playerId.equals(drill.ownerId)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param budget remaining damage budget on the item
     * @return true if planted (caller should consume the item when configured)
     */
    public boolean deploy(Player placer, Block target, BlockFace hitFace, int budget) {
        if (placer == null || target == null || target.getWorld() == null) {
            return false;
        }
        if (hasActiveDrill(placer.getUniqueId())) {
            SiegeFeedback.denyMessage(placer, "Only one Flame Drill at a time — wait until yours finishes.");
            return false;
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(target);
        UUID coreId = null;
        if (claimOpt.isPresent() && claimOpt.get().getState() != CoreState.DECAYED) {
            SiegeCore core = claimOpt.get();
            if (!siegeService.canBatteringRamDamage(core, target)) {
                SiegeFeedback.denyMessage(placer, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.label("Flame Drill"), SiegeFeedback.plain(" needs a ", SiegeFeedback.DENY), SiegeFeedback.bold("Protected", SiegeFeedback.DENY), SiegeFeedback.plain(" claim block.", SiegeFeedback.DENY)));
                return false;
            }
            coreId = core.getId();
        } else if (!SiegeBlockEligibility.isWildernessBreakable(siegeService.getConfig(), target)) {
            SiegeFeedback.denyMessage(placer, "Flame Drill needs a breakable block.");
            return false;
        }

        int maxBudget = siegeService.getConfig().getSiegeChargeMax();
        int left = Math.max(siegeService.getConfig().getFlameDrillDamage(),
                Math.min(maxBudget, budget));
        BlockFace face = normalizeFace(hitFace);
        Vector outward = face.getDirection().normalize();
        Vector intoSurface = outward.clone().multiply(-1);

        Location stuck = target.getLocation().add(0.5, 0.5, 0.5)
                .add(outward.clone().multiply(0.62));
        Location punched = stuck.clone().add(intoSurface.clone().multiply(PUNCH_DEPTH));

        Quaternionf baseRotation = alignModelTipTo(intoSurface);
        Vector3f restScale = new Vector3f(1.15f, 1.15f, 1.15f);

        ItemStack visual = siegeService.getItems().createFlameDrillWithDamage(left);
        visual.setAmount(1);

        World world = target.getWorld();
        ItemDisplay display = world.spawn(stuck, ItemDisplay.class, d -> {
            d.setItemStack(visual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setGlowColorOverride(Color.fromRGB(255, 140, 40));
            d.setGlowing(true);
            d.setBrightness(new Display.Brightness(14, 14));
            d.setPersistent(false);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(0);
            d.setTeleportDuration(0);
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    baseRotation,
                    restScale,
                    new Quaternionf()
            ));
        });

        world.playSound(stuck, Sound.ITEM_FIRECHARGE_USE, SoundCategory.BLOCKS, 0.7f, 0.85f);
        world.playSound(stuck, Sound.BLOCK_GRINDSTONE_USE, SoundCategory.BLOCKS, 0.5f, 1.4f);
        world.spawnParticle(Particle.FLAME, stuck, 10, 0.15, 0.15, 0.15, 0.01);
        world.spawnParticle(Particle.SMOKE, stuck, 6, 0.12, 0.12, 0.12, 0.01);

        long intervalTicks = Math.max(1L, siegeService.getConfig().getFlameDrillIntervalMillis() / 50L);

        UUID drillId = UUID.randomUUID();
        DeployedDrill deployed = new DeployedDrill(
                drillId,
                placer.getUniqueId(),
                coreId,
                world.getUID(),
                target.getX(),
                target.getY(),
                target.getZ(),
                face,
                display.getUniqueId(),
                left,
                maxBudget,
                baseRotation,
                restScale,
                stuck.clone(),
                punched.clone(),
                intoSurface.clone()
        );
        active.put(drillId, deployed);

        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            tickDrill(deployed);
        }, 4L, intervalTicks);
        deployed.task = task;

        SiegeFeedback.success(placer, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.label("Flame Drill"),
                SiegeFeedback.plain(" planted", SiegeFeedback.SUCCESS),
                SiegeFeedback.dash(),
                SiegeFeedback.value(left + "/" + maxBudget),
                SiegeFeedback.plain(" siege charges.", SiegeFeedback.SUCCESS)));
        return true;
    }

    public Optional<String> plantDenyReason(Player player, Block block) {
        if (player == null || block == null) {
            return Optional.of("Invalid plant.");
        }
        if (siegeService.findCoreBlock(block).isPresent()) {
            return Optional.of("Use a Core Breaker on the Castle Core.");
        }
        if (hasActiveDrill(player.getUniqueId())) {
            return Optional.of("Only one Flame Drill at a time — wait until yours finishes.");
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(block);
        if (claimOpt.isPresent()) {
            SiegeCore core = claimOpt.get();
            if (core.getState() == CoreState.DECAYED) {
                return Optional.of("This claim has decayed.");
            }
            if (siegeService.isRaidLootChest(core, block)) {
                return Optional.of("Chests cannot be drilled.");
            }
            if (siegeService.getConfig().isMemberOnlyUnbreakable(block.getType())) {
                return Optional.of("Beds are sealed by the Castle Core.");
            }
            if (!siegeService.canBatteringRamDamage(core, block)) {
                return Optional.of("Flame Drill needs a Protected claim block.");
            }
        } else if (!SiegeBlockEligibility.isWildernessBreakable(siegeService.getConfig(), block)) {
            return Optional.of("Flame Drill needs a breakable block.");
        }
        return Optional.empty();
    }

    public SiegeBatteringRamService.FaceStickPreview previewStick(Block target, BlockFace hitFace) {
        if (target == null) {
            return SiegeBatteringRamService.FaceStickPreview.invalid();
        }
        BlockFace face = normalizeFace(hitFace);
        Vector outward = face.getDirection().normalize();
        Vector intoSurface = outward.clone().multiply(-1);
        Location stuck = target.getLocation().add(0.5, 0.5, 0.5)
                .add(outward.clone().multiply(0.62));
        Quaternionf rotation = alignModelTipTo(intoSurface);
        return new SiegeBatteringRamService.FaceStickPreview(stuck, rotation, new Vector3f(1.05f, 1.05f, 1.05f));
    }

    private void tickDrill(DeployedDrill drill) {
        if (drill.finished) {
            return;
        }
        World world = Bukkit.getWorld(drill.worldId);
        if (world == null) {
            finish(drill, false, false);
            return;
        }
        ItemDisplay display = findDisplay(drill.displayId);
        if (display == null || !display.isValid()) {
            finish(drill, false, false);
            return;
        }

        int dmg = siegeService.getConfig().getFlameDrillDamage();
        if (drill.budgetLeft < dmg) {
            finish(drill, true, false);
            return;
        }

        Block target = world.getBlockAt(drill.x, drill.y, drill.z);
        boolean wilderness = drill.coreId == null;
        SiegeCore core = null;
        if (!wilderness) {
            Optional<SiegeCore> coreOpt = siegeService.getCore(drill.coreId);
            if (coreOpt.isEmpty() || coreOpt.get().getState() == CoreState.DECAYED) {
                dropRemaining(drill, "Claim gone — Flame Drill dropped.");
                return;
            }
            core = coreOpt.get();
            if (!siegeService.canBatteringRamDamage(core, target)) {
                dropRemaining(drill, "Nothing left to bore — charges dropped ("
                        + drill.budgetLeft + "/" + drill.maxBudget + ").");
                return;
            }
        } else if (!SiegeBlockEligibility.isWildernessBreakable(siegeService.getConfig(), target)) {
            dropRemaining(drill, "Nothing left to bore — charges dropped ("
                    + drill.budgetLeft + "/" + drill.maxBudget + ").");
            return;
        }

        drill.spinAngle += SPIN_RAD_PER_TICK;
        Quaternionf spun = spinAroundTip(drill.baseRotation, drill.spinAngle);

        // Piston punch in
        display.setTeleportDuration(PUNCH_IN_TICKS);
        display.teleport(drill.punched);
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(PUNCH_IN_TICKS);
        display.setTransformation(new Transformation(
                new Vector3f(0f, 0f, 0f),
                spun,
                new Vector3f(1.25f, 1.05f, 1.05f),
                new Quaternionf()
        ));

        boolean offline = core != null && siegeService.usesOfflineDefense(core);
        SiegeService.SiegeWeaponHitOutcome outcome;
        long remaining;
        long maxHits;
        if (wilderness) {
            outcome = siegeService.applySiegeWeaponHit(
                    target, drill.ownerId, dmg, drill.face, null);
            if (outcome == SiegeService.SiegeWeaponHitOutcome.SKIPPED) {
                dropRemaining(drill, "Nothing left to bore — charges dropped ("
                        + drill.budgetLeft + "/" + drill.maxBudget + ").");
                return;
            }
            remaining = 0L;
            maxHits = 0L;
        } else {
            Optional<SiegeService.ClaimHit> hit = siegeService.damageClaimBlock(
                    core, target, offline, dmg, drill.ownerId);
            if (hit.isEmpty()) {
                dropRemaining(drill, "Nothing left to bore — charges dropped ("
                        + drill.budgetLeft + "/" + drill.maxBudget + ").");
                return;
            }
            outcome = hit.get().remaining() <= 0
                    ? SiegeService.SiegeWeaponHitOutcome.CLAIM_DESTROYED
                    : SiegeService.SiegeWeaponHitOutcome.CLAIM_DAMAGED;
            remaining = hit.get().remaining();
            maxHits = hit.get().maxHits();
        }

        drill.budgetLeft -= dmg;
        Location at = drill.stuck;
        world.playSound(at, Sound.BLOCK_GRINDSTONE_USE, SoundCategory.BLOCKS, 0.4f, 1.55f);
        world.playSound(at, Sound.BLOCK_STONE_HIT, SoundCategory.BLOCKS, 0.45f, 0.7f);
        world.spawnParticle(Particle.FLAME, at, 4, 0.12, 0.12, 0.12, 0.01);
        world.spawnParticle(Particle.SMOKE, at, 2, 0.08, 0.08, 0.08, 0.01);
        world.spawnParticle(Particle.BLOCK, at, 8, 0.2, 0.2, 0.2, target.getBlockData());
        if (drill.tickCount % 3 == 0) {
            world.spawnParticle(Particle.CRIT, at, 2, 0.1, 0.1, 0.1, 0.02);
        }
        drill.tickCount++;

        long remainingHits = remaining;
        long maxHitPool = maxHits;
        if (!wilderness) {
            if (remainingHits > 0) {
                siegeService.getHolograms().showBlockHp(target, drill.face, remainingHits, maxHitPool);
            } else {
                siegeService.getHolograms().clearBlockHp(target);
            }
        }

        Player owner = Bukkit.getPlayer(drill.ownerId);
        if (owner != null && owner.isOnline()) {
            if (wilderness) {
                SiegeFeedback.info(owner, SiegeFeedback.line(SiegeFeedback.INFO,
                        SiegeFeedback.label("Flame Drill"),
                        SiegeFeedback.plain(" "),
                        SiegeFeedback.value(drill.budgetLeft + "/" + drill.maxBudget),
                        SiegeFeedback.sep(),
                        SiegeFeedback.bold("boring…", SiegeFeedback.WARN)));
            } else {
                String label = siegeService.defenseRule(target)
                        .map(DefenseRule::displayLabel)
                        .orElse("Block");
                String offlineTag = offline ? " [OFF]" : " [ON]";
                SiegeFeedback.info(owner, SiegeFeedback.line(SiegeFeedback.INFO,
                        SiegeFeedback.label("Flame Drill"),
                        SiegeFeedback.plain(" "),
                        SiegeFeedback.value(drill.budgetLeft + "/" + drill.maxBudget),
                        SiegeFeedback.sep(),
                        SiegeFeedback.plain(label + " HP: ", SiegeFeedback.HINT),
                        SiegeFeedback.value(formatHp(remainingHits) + "/" + formatHp(maxHitPool)),
                        SiegeFeedback.plain(offlineTag, SiegeFeedback.WARN)));
            }
        }

        // Punch back out
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (drill.finished) {
                return;
            }
            ItemDisplay d = findDisplay(drill.displayId);
            if (d == null || !d.isValid()) {
                return;
            }
            Quaternionf spunOut = spinAroundTip(drill.baseRotation, drill.spinAngle);
            d.setTeleportDuration(PUNCH_OUT_TICKS);
            d.teleport(drill.stuck);
            d.setInterpolationDuration(PUNCH_OUT_TICKS);
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    spunOut,
                    drill.restScale,
                    new Quaternionf()
            ));
        }, PUNCH_IN_TICKS);

        if (outcome == SiegeService.SiegeWeaponHitOutcome.CLAIM_DESTROYED
                || outcome == SiegeService.SiegeWeaponHitOutcome.WILDERNESS_BROKEN) {
            if (!wilderness) {
                siegeService.getHolograms().clearBlockHp(target);
                Player breaker = owner != null && owner.isOnline() ? owner : null;
                siegeService.destroyClaimBlock(target, breaker, null);
            }
            world.playSound(at, Sound.BLOCK_STONE_BREAK, SoundCategory.BLOCKS, 0.9f, 0.85f);
            world.playSound(at, Sound.ITEM_FIRECHARGE_USE, SoundCategory.BLOCKS, 0.6f, 1.1f);
            world.spawnParticle(Particle.FLAME, at, 12, 0.25, 0.25, 0.25, 0.02);
            world.spawnParticle(Particle.LAVA, at, 6, 0.2, 0.2, 0.2, 0);
            world.spawnParticle(Particle.BLOCK, at, 20, 0.3, 0.3, 0.3, target.getBlockData());

            if (!advance(drill, world, core)) {
                return;
            }
        }

        if (drill.budgetLeft < dmg) {
            finish(drill, true, false);
        }
    }

    /** Move one block inward. Returns false if stopped (drop/finish handled). */
    private boolean advance(DeployedDrill drill, World world, SiegeCore core) {
        BlockFace inward = drill.face.getOppositeFace();
        Block next = world.getBlockAt(drill.x, drill.y, drill.z).getRelative(inward);
        drill.x = next.getX();
        drill.y = next.getY();
        drill.z = next.getZ();

        if (drill.coreId == null) {
            if (!SiegeBlockEligibility.isWildernessBreakable(siegeService.getConfig(), next)) {
                dropRemaining(drill, "Tunnel clear — charges dropped ("
                        + drill.budgetLeft + "/" + drill.maxBudget + ").");
                return false;
            }
        } else if (!siegeService.canBatteringRamDamage(core, next)) {
            dropRemaining(drill, "Tunnel clear — charges dropped ("
                    + drill.budgetLeft + "/" + drill.maxBudget + ").");
            return false;
        }

        Vector outward = drill.face.getDirection().normalize();
        Location stuck = next.getLocation().add(0.5, 0.5, 0.5)
                .add(outward.clone().multiply(0.62));
        Location punched = stuck.clone().add(drill.into.clone().multiply(PUNCH_DEPTH));
        drill.stuck = stuck;
        drill.punched = punched;

        ItemDisplay display = findDisplay(drill.displayId);
        if (display != null && display.isValid()) {
            display.setTeleportDuration(3);
            display.teleport(stuck);
            display.setInterpolationDuration(3);
            display.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    drill.baseRotation,
                    new Vector3f(1.3f, 1.3f, 1.3f),
                    new Quaternionf()
            ));
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                ItemDisplay d = findDisplay(drill.displayId);
                if (d != null && d.isValid() && !drill.finished) {
                    d.setInterpolationDuration(2);
                    d.setTransformation(new Transformation(
                            new Vector3f(0f, 0f, 0f),
                            drill.baseRotation,
                            drill.restScale,
                            new Quaternionf()
                    ));
                }
            }, 3L);
        }

        ItemStack visual = siegeService.getItems().createFlameDrillWithDamage(drill.budgetLeft);
        if (display != null && display.isValid() && !visual.getType().isAir()) {
            display.setItemStack(visual);
        }
        return true;
    }

    private void dropRemaining(DeployedDrill drill, String message) {
        if (drill.finished) {
            return;
        }
        int left = Math.max(0, drill.budgetLeft);
        finish(drill, false, false);

        World world = Bukkit.getWorld(drill.worldId);
        Player owner = Bukkit.getPlayer(drill.ownerId);
        if (left > 0) {
            siegeService.getItems().dropSiegeCharges(
                    drill.stuck.clone(), SiegeToolType.FLAME_DRILL, left);
            if (world != null) {
                world.playSound(drill.stuck, Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.8f, 0.7f);
                world.spawnParticle(Particle.SMOKE, drill.stuck, 8, 0.2, 0.2, 0.2, 0.02);
            }
        } else if (world != null) {
            world.playSound(drill.stuck, Sound.ENTITY_ITEM_BREAK, SoundCategory.BLOCKS, 1f, 0.9f);
        }

        if (owner != null && owner.isOnline() && message != null && !message.isBlank()) {
            SiegeFeedback.warn(owner, message);
        }
    }

    private void finish(DeployedDrill drill, boolean spentFx, boolean ignored) {
        if (drill.finished) {
            return;
        }
        drill.finished = true;
        if (drill.task != null) {
            drill.task.cancel();
            drill.task = null;
        }
        active.remove(drill.id);

        ItemDisplay display = findDisplay(drill.displayId);
        World world = Bukkit.getWorld(drill.worldId);
        if (spentFx && world != null) {
            Location at = drill.stuck;
            world.playSound(at, Sound.ENTITY_ITEM_BREAK, SoundCategory.BLOCKS, 1f, 0.85f);
            world.playSound(at, Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.BLOCKS, 0.5f, 1.2f);
            world.spawnParticle(Particle.SMOKE, at, 12, 0.25, 0.25, 0.25, 0.02);
            world.spawnParticle(Particle.FLAME, at, 6, 0.2, 0.2, 0.2, 0.01);
        }
        if (display != null && display.isValid()) {
            display.remove();
        }
        Player owner = Bukkit.getPlayer(drill.ownerId);
        if (owner != null && owner.isOnline() && spentFx) {
            SiegeFeedback.warn(owner, SiegeFeedback.line(SiegeFeedback.WARN, SiegeFeedback.label("Flame Drill"), SiegeFeedback.plain(" burned out.", SiegeFeedback.WARN)));
        }
    }

    private static ItemDisplay findDisplay(UUID id) {
        if (id == null) {
            return null;
        }
        var entity = Bukkit.getEntity(id);
        return entity instanceof ItemDisplay display ? display : null;
    }

    private static BlockFace normalizeFace(BlockFace hitFace) {
        if (hitFace == null || hitFace == BlockFace.SELF || !hitFace.isCartesian()) {
            return BlockFace.NORTH;
        }
        return hitFace;
    }

    private static Quaternionf alignModelTipTo(Vector worldDirection) {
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
     * Spin around the model tip axis (local -X). {@link Quaternionf#rotateAxis} is local-space,
     * so using the world bore direction only looked right for east/west.
     */
    private static Quaternionf spinAroundTip(Quaternionf baseRotation, float spinAngle) {
        return new Quaternionf(baseRotation).rotateAxis(spinAngle, -1f, 0f, 0f);
    }

    private static String formatHp(long value) {
        if (value < 1_000L) {
            return Long.toString(value);
        }
        if (value < 1_000_000L) {
            return String.format("%.1fK", value / 1_000.0);
        }
        if (value < 1_000_000_000L) {
            return String.format("%.1fM", value / 1_000_000.0);
        }
        return String.format("%.1fB", value / 1_000_000_000.0);
    }

    private static final class DeployedDrill {
        private final UUID id;
        private final UUID ownerId;
        private final UUID coreId;
        private final UUID worldId;
        private int x;
        private int y;
        private int z;
        private final BlockFace face;
        private final UUID displayId;
        private final int maxBudget;
        private final Quaternionf baseRotation;
        private final Vector3f restScale;
        private final Vector into;
        private Location stuck;
        private Location punched;
        private int budgetLeft;
        private float spinAngle;
        private int tickCount;
        private boolean finished;
        private BukkitTask task;

        private DeployedDrill(
                UUID id,
                UUID ownerId,
                UUID coreId,
                UUID worldId,
                int x,
                int y,
                int z,
                BlockFace face,
                UUID displayId,
                int budgetLeft,
                int maxBudget,
                Quaternionf baseRotation,
                Vector3f restScale,
                Location stuck,
                Location punched,
                Vector into
        ) {
            this.id = id;
            this.ownerId = ownerId;
            this.coreId = coreId;
            this.worldId = worldId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.face = face;
            this.displayId = displayId;
            this.budgetLeft = budgetLeft;
            this.maxBudget = maxBudget;
            this.baseRotation = baseRotation;
            this.restScale = restScale;
            this.stuck = stuck;
            this.punched = punched;
            this.into = into;
        }
    }
}
