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
 * Placeable consumable battering ram: sticks to a wall/floor/ceiling face,
 * auto-rams {@code max-uses} times, then breaks and despawns.
 */
public final class SiegeBatteringRamService {

    private static final int THRUST_TICKS = 4;
    private static final int RETRACT_TICKS = 5;

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<UUID, DeployedRam> active = new ConcurrentHashMap<>();
    private SiegeCastleGateService castleGateService;

    public SiegeBatteringRamService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
    }

    public void setCastleGateService(SiegeCastleGateService castleGateService) {
        this.castleGateService = castleGateService;
    }

    /** Cancel all stuck rams and remove their displays (plugin disable / reload). */
    public void clearAll() {
        for (DeployedRam ram : List.copyOf(active.values())) {
            finish(ram, false);
        }
        active.clear();
    }

    /**
     * Stick a consumable ram to {@code hitFace} of {@code target} and start auto-ramming.
     * @param siegeCharges shared siege charges remaining on the placed item
     * @return true if deployed (caller should consume the item)
     */
    public boolean deploy(Player placer, Block target, BlockFace hitFace, int siegeCharges) {
        if (placer == null || target == null || target.getWorld() == null) {
            return false;
        }
        if (hasActiveRam(placer.getUniqueId())) {
            SiegeFeedback.denyMessage(placer, "Only one Battering Ram at a time — wait until yours finishes smashing.");
            return false;
        }
        // Prefer closed castle gate when the click is on / into the door plane.
        // Do NOT hijack solid-wall clicks via a long eye-ray — that steals normal wall rams.
        SiegeCastleGateService.DeployedGate gateTarget = null;
        if (castleGateService != null) {
            Optional<SiegeCastleGateService.DeployedGate> gateOpt = castleGateService.findGateAt(
                    target.getLocation().add(0.5, 0.5, 0.5));
            if (gateOpt.isEmpty() && hitFace != null && hitFace != BlockFace.SELF) {
                Block inFront = target.getRelative(hitFace);
                gateOpt = castleGateService.findGateAt(inFront.getLocation().add(0.5, 0.5, 0.5));
            }
            if (gateOpt.isEmpty() && (target.getType().isAir() || !target.getType().isSolid())) {
                Location eye = placer.getEyeLocation();
                Location reach = eye.clone().add(eye.getDirection().multiply(5));
                gateOpt = castleGateService.findClosedGateHit(eye, reach);
            }
            if (gateOpt.isPresent()) {
                SiegeCastleGateService.DeployedGate g = gateOpt.get();
                if (g.open || g.animating) {
                    SiegeFeedback.denyMessage(placer, "Close the gate first.");
                    return false;
                }
                gateTarget = g;
                BlockFace clickedFace = normalizeFace(hitFace);
                if (clickedFace == g.outward || clickedFace == g.outward.getOppositeFace()) {
                    hitFace = clickedFace;
                } else {
                    // Stick on the outside face (outward) by default
                    hitFace = g.outward;
                }
            }
        }
        int maxCharges = siegeService.getConfig().getSiegeChargeMax();
        int cost = Math.max(1, siegeService.getConfig().getRamChargeCostPerSmash());
        int charges = Math.max(cost, Math.min(maxCharges, siegeCharges));
        BlockFace face = normalizeFace(hitFace);
        Vector outward = face.getDirection().normalize();
        Vector intoSurface = outward.clone().multiply(-1);

        Location stuck;
        int anchorX;
        int anchorY;
        int anchorZ;
        if (gateTarget != null) {
            Location center;
            if (gateTarget.axisEastWest) {
                center = new Location(target.getWorld(),
                        gateTarget.minX + gateTarget.width * 0.5,
                        gateTarget.minY + gateTarget.height * 0.5,
                        gateTarget.minZ + 0.5);
            } else {
                center = new Location(target.getWorld(),
                        gateTarget.minX + 0.5,
                        gateTarget.minY + gateTarget.height * 0.5,
                        gateTarget.minZ + gateTarget.width * 0.5);
            }
            stuck = center.clone().add(outward.clone().multiply(0.55));
            // Keep a stable non-air logical anchor for particles (floor under the gate).
            anchorX = gateTarget.minX + (gateTarget.axisEastWest ? gateTarget.width / 2 : 0);
            anchorY = gateTarget.minY;
            anchorZ = gateTarget.minZ + (gateTarget.axisEastWest ? 0 : gateTarget.width / 2);
        } else {
            stuck = target.getLocation().add(0.5, 0.5, 0.5)
                    .add(outward.clone().multiply(0.62));
            anchorX = target.getX();
            anchorY = target.getY();
            anchorZ = target.getZ();
        }
        Location pulled = stuck.clone().add(outward.clone().multiply(0.55));

        Quaternionf rotation = alignModelTipTo(intoSurface);
        Vector3f restScale = new Vector3f(1.25f, 1.25f, 1.25f);

        ItemStack visual = siegeService.getItems().createBatteringRamWithCharges(charges);
        visual.setAmount(1);

        World world = target.getWorld();
        ItemDisplay display = world.spawn(stuck, ItemDisplay.class, d -> {
            d.setItemStack(visual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setGlowColorOverride(Color.fromRGB(210, 170, 70));
            d.setGlowing(true);
            d.setBrightness(new Display.Brightness(12, 12));
            d.setPersistent(false);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(0);
            d.setTeleportDuration(0);
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    rotation,
                    restScale,
                    new Quaternionf()
            ));
        });

        world.playSound(stuck, Sound.BLOCK_ANVIL_PLACE, SoundCategory.BLOCKS, 0.7f, 0.75f);
        world.playSound(stuck, Sound.ITEM_ARMOR_EQUIP_IRON, SoundCategory.PLAYERS, 0.8f, 0.6f);
        world.spawnParticle(Particle.CLOUD, stuck, 6, 0.15, 0.15, 0.15, 0.01);

        long intervalTicks = Math.max(20L, siegeService.getConfig().getBatteringRamCooldownMillis() / 50L);

        UUID ramId = UUID.randomUUID();
        DeployedRam deployed = new DeployedRam(
                ramId,
                placer.getUniqueId(),
                target.getWorld().getUID(),
                anchorX,
                anchorY,
                anchorZ,
                face,
                display.getUniqueId(),
                charges,
                maxCharges,
                cost,
                rotation,
                restScale,
                stuck.clone(),
                pulled.clone(),
                gateTarget == null ? null : gateTarget.key
        );
        active.put(ramId, deployed);

        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            tickRam(deployed);
        }, 10L, intervalTicks);
        deployed.task = task;

        int smashes = charges / cost;
        SiegeFeedback.success(placer, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.label("Battering Ram"),
                SiegeFeedback.plain(" stuck", SiegeFeedback.SUCCESS),
                SiegeFeedback.dash(),
                SiegeFeedback.value(charges + "/" + maxCharges),
                SiegeFeedback.plain(" charges (", SiegeFeedback.SUCCESS),
                SiegeFeedback.value(String.valueOf(smashes)),
                SiegeFeedback.plain(" smashes).", SiegeFeedback.SUCCESS)));
        return true;
    }

    /** True if this player already has a ram auto-smashing. */
    public boolean hasActiveRam(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        for (DeployedRam ram : active.values()) {
            if (!ram.finished && playerId.equals(ram.ownerId)) {
                return true;
            }
        }
        return false;
    }

    public Optional<String> plantDenyReason(Player player, Block block) {
        if (player == null || block == null) {
            return Optional.of("Invalid plant.");
        }
        if (siegeService.findCoreBlock(block).isPresent()) {
            return Optional.of("Use a Core Breaker on the Castle Core.");
        }
        if (hasActiveRam(player.getUniqueId())) {
            return Optional.of("Only one Battering Ram at a time — wait until yours finishes.");
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(block);
        if (claimOpt.isPresent()) {
            SiegeCore core = claimOpt.get();
            if (core.getState() == CoreState.DECAYED) {
                return Optional.of("This claim has decayed.");
            }
            if (siegeService.isRaidLootChest(core, block)) {
                return Optional.of("Chests cannot be rammed.");
            }
            if (siegeService.getConfig().isMemberOnlyUnbreakable(block.getType())) {
                return Optional.of("Beds are sealed by the Castle Core.");
            }
        } else if (!SiegeBlockEligibility.isWildernessBreakable(siegeService.getConfig(), block)) {
            return Optional.of("Battering Ram needs a breakable block.");
        }
        return Optional.empty();
    }

    public FaceStickPreview previewStick(Block target, BlockFace hitFace) {
        if (target == null) {
            return FaceStickPreview.invalid();
        }
        BlockFace face = normalizeFace(hitFace);
        Vector outward = face.getDirection().normalize();
        Vector intoSurface = outward.clone().multiply(-1);
        Location stuck = target.getLocation().add(0.5, 0.5, 0.5)
                .add(outward.clone().multiply(0.62));
        Quaternionf rotation = alignModelTipTo(intoSurface);
        return new FaceStickPreview(stuck, rotation, new Vector3f(1.1f, 1.1f, 1.1f));
    }

    public record FaceStickPreview(Location location, Quaternionf rotation, Vector3f scale) {
        static FaceStickPreview invalid() {
            return new FaceStickPreview(null, null, null);
        }

        boolean isUsable() {
            return location != null && rotation != null && scale != null;
        }
    }

    private void tickRam(DeployedRam ram) {
        if (ram.finished) {
            return;
        }
        World world = Bukkit.getWorld(ram.worldId);
        if (world == null) {
            finish(ram, false);
            return;
        }
        ItemDisplay display = findDisplay(ram.displayId);
        if (display == null || !display.isValid()) {
            finish(ram, false);
            return;
        }
        Block anchor = world.getBlockAt(ram.x, ram.y, ram.z);
        // Keep smashing the wall: if the stuck cell is already air, advance inward once.
        // Skip for castle-gate rams — the anchor is the door plane (air) on purpose.
        if (ram.gateKey == null && anchor.getType().isAir()) {
            Block inward = anchor.getRelative(ram.face.getOppositeFace());
            if (!inward.getType().isAir()) {
                ram.x = inward.getX();
                ram.y = inward.getY();
                ram.z = inward.getZ();
                anchor = inward;
                Vector outward = ram.face.getDirection().normalize();
                ram.stuck = anchor.getLocation().add(0.5, 0.5, 0.5)
                        .add(outward.clone().multiply(0.62));
                ram.pulled = ram.stuck.clone().add(outward.clone().multiply(0.55));
            }
        }

        // Pull back briefly, then slam into the surface.
        display.setTeleportDuration(RETRACT_TICKS);
        display.teleport(ram.pulled);
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(RETRACT_TICKS);
        display.setTransformation(new Transformation(
                new Vector3f(0f, 0f, 0f),
                ram.rotation,
                new Vector3f(1.15f, 1.15f, 1.15f),
                new Quaternionf()
        ));

        final Block smashAnchor = anchor;
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (ram.finished) {
                return;
            }
            ItemDisplay d = findDisplay(ram.displayId);
            if (d == null || !d.isValid()) {
                finish(ram, false);
                return;
            }
            d.setTeleportDuration(THRUST_TICKS);
            d.teleport(ram.stuck);
            d.setInterpolationDuration(THRUST_TICKS);
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    ram.rotation,
                    new Vector3f(1.45f, 1.1f, 1.1f),
                    new Quaternionf()
            ));

            RamStrikeResult result;
            if (ram.gateKey != null && castleGateService != null) {
                Optional<SiegeCastleGateService.DeployedGate> gateOpt =
                        castleGateService.findGateByKey(ram.gateKey);
                if (gateOpt.isEmpty()) {
                    gateOpt = castleGateService.findGateAt(ram.stuck);
                }
                if (gateOpt.isPresent()) {
                    int dmg = castleGateService.ramDamageFor(gateOpt.get(),
                            siegeService.getConfig().getBatteringRamDamage());
                    boolean hit = castleGateService.damageGate(gateOpt.get(), dmg, ram.face, ram.ownerId);
                    result = new RamStrikeResult(hit ? 1 : 0, gateOpt.get().hp <= 0 ? 1 : 0);
                } else {
                    // Gate already breached — fall through to normal wall smash
                    result = siegeService.strikeBatteringRamAt(smashAnchor, ram.face, ram.ownerId);
                    ram.clearGateTarget();
                }
            } else {
                result = siegeService.strikeBatteringRamAt(
                        smashAnchor, ram.face, ram.ownerId);
            }
            Location at = ram.stuck;
            world.playSound(at, Sound.ENTITY_IRON_GOLEM_ATTACK, SoundCategory.BLOCKS, 1f, 0.65f);
            world.playSound(at, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.4f, 0.5f);
            world.spawnParticle(Particle.CRIT, at, 14, 0.3, 0.3, 0.3, 0.12);
            world.spawnParticle(Particle.BLOCK, at, 22, 0.35, 0.35, 0.35, smashAnchor.getBlockData());

            // Nothing left to smash — refund remaining shared charges (this hit unused).
            if (result.damaged() <= 0) {
                dropRemaining(ram, "Nothing left to smash — charges dropped ("
                        + ram.chargesLeft + "/" + ram.maxCharges + ").");
                return;
            }

            ram.chargesLeft = Math.max(0, ram.chargesLeft - ram.costPerSmash);
            Player owner = Bukkit.getPlayer(ram.ownerId);
            if (owner != null && owner.isOnline()) {
                int smashes = ram.chargesLeft / ram.costPerSmash;
                if (result.destroyed() > 0) {
                    SiegeFeedback.info(owner, SiegeFeedback.line(SiegeFeedback.INFO,
                            SiegeFeedback.label("Ram"),
                            SiegeFeedback.plain(" "),
                            SiegeFeedback.value(ram.chargesLeft + "/" + ram.maxCharges),
                            SiegeFeedback.plain(" (", SiegeFeedback.HINT),
                            SiegeFeedback.value(String.valueOf(smashes)),
                            SiegeFeedback.plain(" smashes)", SiegeFeedback.HINT),
                            SiegeFeedback.dash(),
                            SiegeFeedback.plain("hit ", SiegeFeedback.HINT),
                            SiegeFeedback.value(String.valueOf(result.damaged())),
                            SiegeFeedback.sep(),
                            SiegeFeedback.bold("breached ", SiegeFeedback.SUCCESS),
                            SiegeFeedback.value(String.valueOf(result.destroyed()))));
                } else {
                    SiegeFeedback.info(owner, SiegeFeedback.line(SiegeFeedback.INFO,
                            SiegeFeedback.label("Ram"),
                            SiegeFeedback.plain(" "),
                            SiegeFeedback.value(ram.chargesLeft + "/" + ram.maxCharges),
                            SiegeFeedback.plain(" (", SiegeFeedback.HINT),
                            SiegeFeedback.value(String.valueOf(smashes)),
                            SiegeFeedback.plain(" smashes)", SiegeFeedback.HINT),
                            SiegeFeedback.dash(),
                            SiegeFeedback.plain("hit ", SiegeFeedback.HINT),
                            SiegeFeedback.value(String.valueOf(result.damaged())),
                            SiegeFeedback.plain(" blocks", SiegeFeedback.HINT)));
                }
            }

            if (ram.chargesLeft < ram.costPerSmash) {
                finish(ram, true);
            } else {
                // Settle back to rest pose.
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                    ItemDisplay rest = findDisplay(ram.displayId);
                    if (rest != null && rest.isValid() && !ram.finished) {
                        rest.setInterpolationDuration(3);
                        rest.setTransformation(new Transformation(
                                new Vector3f(0f, 0f, 0f),
                                ram.rotation,
                                ram.restScale,
                                new Quaternionf()
                        ));
                    }
                }, THRUST_TICKS + 1L);
            }
        }, RETRACT_TICKS);
    }

    /** Despawn display and refund remaining shared charges into inventory. */
    private void dropRemaining(DeployedRam ram, String message) {
        if (ram.finished) {
            return;
        }
        int left = Math.max(0, ram.chargesLeft);
        finish(ram, false);

        World world = Bukkit.getWorld(ram.worldId);
        Player owner = Bukkit.getPlayer(ram.ownerId);
        if (left > 0) {
            siegeService.getItems().dropSiegeCharges(
                    ram.stuck.clone(), SiegeToolType.BATTERING_RAM, left);
            if (world != null) {
                world.playSound(ram.stuck, Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.8f, 0.7f);
                world.spawnParticle(Particle.CLOUD, ram.stuck, 8, 0.2, 0.2, 0.2, 0.02);
            }
        } else if (world != null) {
            world.playSound(ram.stuck, Sound.ENTITY_ITEM_BREAK, SoundCategory.BLOCKS, 1f, 0.8f);
        }

        if (owner != null && owner.isOnline() && message != null && !message.isBlank()) {
            SiegeFeedback.warn(owner, message);
        }
    }

    private void finish(DeployedRam ram, boolean breakFx) {
        if (ram.finished) {
            return;
        }
        ram.finished = true;
        if (ram.task != null) {
            ram.task.cancel();
            ram.task = null;
        }
        active.remove(ram.id);

        ItemDisplay display = findDisplay(ram.displayId);
        World world = Bukkit.getWorld(ram.worldId);
        if (breakFx && world != null) {
            Location at = ram.stuck;
            world.playSound(at, Sound.ENTITY_ITEM_BREAK, SoundCategory.BLOCKS, 1f, 0.8f);
            world.playSound(at, Sound.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 0.7f, 0.6f);
            world.spawnParticle(Particle.CLOUD, at, 10, 0.25, 0.25, 0.25, 0.02);
            world.spawnParticle(Particle.CRIT, at, 8, 0.2, 0.2, 0.2, 0.05);
        }
        if (display != null && display.isValid()) {
            display.remove();
        }
        Player owner = Bukkit.getPlayer(ram.ownerId);
        if (owner != null && owner.isOnline() && breakFx) {
            SiegeFeedback.warn(owner, SiegeFeedback.line(SiegeFeedback.WARN, SiegeFeedback.label("Battering Ram"), SiegeFeedback.plain(" broke apart.", SiegeFeedback.WARN)));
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
        // Model tip is +X in JSON, but ItemDisplay NONE renders that axis flipped.
        return new Quaternionf().rotationTo(new Vector3f(-1f, 0f, 0f), to);
    }

    private static final class DeployedRam {
        private final UUID id;
        private final UUID ownerId;
        private final UUID worldId;
        private int x;
        private int y;
        private int z;
        private final BlockFace face;
        private final UUID displayId;
        private final int maxCharges;
        private final int costPerSmash;
        private final Quaternionf rotation;
        private final Vector3f restScale;
        private Location stuck;
        private Location pulled;
        private int chargesLeft;
        private boolean finished;
        private BukkitTask task;
        private String gateKey;

        private DeployedRam(
                UUID id,
                UUID ownerId,
                UUID worldId,
                int x,
                int y,
                int z,
                BlockFace face,
                UUID displayId,
                int chargesLeft,
                int maxCharges,
                int costPerSmash,
                Quaternionf rotation,
                Vector3f restScale,
                Location stuck,
                Location pulled,
                String gateKey
        ) {
            this.id = id;
            this.ownerId = ownerId;
            this.worldId = worldId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.face = face;
            this.displayId = displayId;
            this.chargesLeft = chargesLeft;
            this.maxCharges = maxCharges;
            this.costPerSmash = costPerSmash;
            this.rotation = rotation;
            this.restScale = restScale;
            this.stuck = stuck;
            this.pulled = pulled;
            this.gateKey = gateKey;
        }

        private void clearGateTarget() {
            this.gateKey = null;
        }
    }
}
