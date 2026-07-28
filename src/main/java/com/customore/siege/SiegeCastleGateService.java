package com.customore.siege;

import com.customore.CustomOrePlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Claim castle gates: placeable double doors in a framed wall opening
 * (floor + side walls + ceiling). Leaves fill the hollow, hinge on the sides,
 * meet at center, and open away from the player (NS and EW walls).
 */
public final class SiegeCastleGateService implements Listener {

    /** Hand / tool item (3×4 leaf models). */
    public static final int CMD_LEFT = 5036;
    public static final int CMD_RIGHT = 5037;
    /** Hand / inventory Gate Brace item. */
    public static final int CMD_BRACE_HAND = 5048;
    /** Placed brace visuals: 5500 + (width-3) for W=3..7. */
    public static final int CMD_BRACE_WIDTH_BASE = 5500;
    /** Sized flat leaves: 5400 + ((w-3)*5 + (h-4))*2 (+1 for right). W=3..7, H=4..8.
     * Kept clear of reinforce-block paper CMDs 5201–5212. */
    public static final int CMD_SIZE_BASE = 5400;
    /** Arched-top leaves (same size index): 5450+. */
    public static final int CMD_ARCH_BASE = 5450;
    private static final int MODEL_MIN_WIDTH = 3;
    private static final int MODEL_MAX_WIDTH = 7;
    private static final int MODEL_MIN_HEIGHT = 4;
    private static final int MODEL_MAX_HEIGHT = 8;
    private static final int MODEL_HEIGHT_STEPS = MODEL_MAX_HEIGHT - MODEL_MIN_HEIGHT + 1;

    private static final float OPEN_ANGLE_RAD = (float) Math.toRadians(95.0);
    private static final float LEAF_CLEARANCE = 0.02f;
    /** Half-thickness of the closed door plane (model Z is ~0.5 block). */
    private static final double DOOR_HALF_THICK = 0.22;
    /**
     * Interaction footprint (square). Tiny target — look + F opens/closes.
     */
    private static final float HITBOX_WIDTH = 0.28f;
    private static final int SHAKE_TICKS = 10;
    private static final int HOLO_SECONDS = 4;
    private static final int HINT_PERIOD_TICKS = 10;
    private static final double HINT_LOOK_REACH = 6.0;

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final NamespacedKey gateKeyPdc;
    private final Map<String, DeployedGate> byKey = new ConcurrentHashMap<>();
    private final Map<UUID, DeployedGate> byHitbox = new ConcurrentHashMap<>();
    private final Set<String> breached = ConcurrentHashMap.newKeySet();
    private final Map<String, PersistedGate> persisted = new ConcurrentHashMap<>();
    private final Map<UUID, Long> toggleCooldownMs = new ConcurrentHashMap<>();
    private final Map<UUID, BraceChannel> braceChannels = new ConcurrentHashMap<>();
    private BukkitTask tickTask;
    private File storageFile;
    private boolean persistDirty;
    private int persistCooldownTicks;
    private int hintTick;
    private SiegeBoomstickService boomstickService;
    private SiegeCatapultExplosiveService catapultExplosiveService;

    public SiegeCastleGateService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.gateKeyPdc = new NamespacedKey(plugin, "castle_gate_key");
        this.storageFile = new File(plugin.getDataFolder(), "castle_gates.yml");
        loadPersisted();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        // Restore planted gates after worlds/claims settle (retry once for late chunks).
        Bukkit.getScheduler().runTaskLater(plugin, this::restorePersistedGates, 60L);
        Bukkit.getScheduler().runTaskLater(plugin, this::restorePersistedGates, 200L);
    }

    public void setBoomstickService(SiegeBoomstickService boomstickService) {
        this.boomstickService = boomstickService;
    }

    public void setCatapultExplosiveService(SiegeCatapultExplosiveService catapultExplosiveService) {
        this.catapultExplosiveService = catapultExplosiveService;
    }

    /**
     * Damage every non-breached gate whose portal center is within {@code radius} of {@code at}.
     * @return number of gates that took damage
     */
    public int damageGatesNear(Location at, double radius, int damage, BlockFace fromFace, UUID raiderId) {
        if (at == null || at.getWorld() == null || damage <= 0 || radius < 0) {
            return 0;
        }
        double rSq = radius * radius;
        int hit = 0;
        for (DeployedGate gate : byKey.values()) {
            if (gate.breached || !gate.worldId.equals(at.getWorld().getUID())) {
                continue;
            }
            Location center = portalCenter(gate);
            if (center.getWorld() == null || center.distanceSquared(at) > rSq) {
                // Also count if blast overlaps the door plane volume.
                if (!blastTouchesGate(gate, at, radius)) {
                    continue;
                }
            }
            if (damageGate(gate, damage, fromFace != null ? fromFace : gate.outward, raiderId)) {
                hit++;
            }
        }
        return hit;
    }

    private boolean blastTouchesGate(DeployedGate gate, Location at, double radius) {
        Location center = portalCenter(gate);
        if (center.getWorld() == null || !center.getWorld().equals(at.getWorld())) {
            return false;
        }
        // Inflate portal AABB by radius.
        double halfW = gate.width * 0.5 + radius;
        double halfH = gate.height * 0.5 + radius;
        double depth = 0.45 + radius;
        Vector rel = at.toVector().subtract(center.toVector());
        Vector out = gate.outward.getDirection();
        Vector along = gate.axisEastWest ? new Vector(1, 0, 0) : new Vector(0, 0, 1);
        return Math.abs(rel.dot(along)) <= halfW
                && Math.abs(rel.getY()) <= halfH
                && Math.abs(rel.dot(out)) <= depth;
    }

    public void clearAll() {
        flushPersist();
        braceChannels.clear();
        for (DeployedGate gate : List.copyOf(byKey.values())) {
            removeVisuals(gate, true);
        }
        byKey.clear();
        byHitbox.clear();
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        braceChannels.clear();
        flushPersist();
        for (DeployedGate gate : List.copyOf(byKey.values())) {
            removeVisuals(gate, true);
        }
        byKey.clear();
        byHitbox.clear();
    }

    public Optional<DeployedGate> findGateAt(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return Optional.empty();
        }
        for (DeployedGate gate : byKey.values()) {
            if (gate.worldId.equals(loc.getWorld().getUID()) && containsPlane(gate, loc)) {
                return Optional.of(gate);
            }
        }
        return Optional.empty();
    }

    public Optional<DeployedGate> findGateByKey(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(byKey.get(key));
    }

    public Optional<DeployedGate> findClosedGateHit(Location from, Location to) {
        if (from == null || to == null || from.getWorld() == null || !from.getWorld().equals(to.getWorld())) {
            return Optional.empty();
        }
        for (DeployedGate gate : byKey.values()) {
            if (!gate.worldId.equals(from.getWorld().getUID()) || gate.open || gate.animating) {
                continue;
            }
            if (segmentCrossesPlane(gate, from, to)) {
                return Optional.of(gate);
            }
        }
        return Optional.empty();
    }

    public Optional<DeployedGate> findGateByHitbox(UUID interactionId) {
        return Optional.ofNullable(byHitbox.get(interactionId));
    }

    public boolean isClosedBlocking(DeployedGate gate) {
        return gate != null && !gate.breached && !gate.open && !gate.animating;
    }

    /** Ram / boomstick / tools: damage shared gate HP. Brace pool absorbs first. */
    public boolean damageGate(DeployedGate gate, int damage, BlockFace fromFace, UUID raiderId) {
        if (gate == null || damage <= 0 || gate.breached) {
            return false;
        }
        Optional<SiegeCore> claim = siegeService.findClaimAt(gate.anchorBlock());
        if (claim.isPresent() && raiderId != null && !siegeService.isMember(claim.get(), raiderId)) {
            siegeService.refreshRaidTimer(claim.get(), raiderId);
        }
        int remaining = damage;
        if (gate.braceHp > 0L) {
            long absorbed = Math.min(gate.braceHp, remaining);
            gate.braceHp -= absorbed;
            remaining -= (int) absorbed;
            if (gate.braceHp <= 0L) {
                gate.braceHp = 0L;
                playBraceBreak(gate);
            }
        }
        if (remaining > 0) {
            gate.hp = Math.max(0L, gate.hp - remaining);
        }
        shakeLeaves(gate);
        showHpHologram(gate, fromFace);
        persistGate(gate);
        markPersistDirty();
        if (gate.hp <= 0L) {
            gate.braceHp = 0L;
            breachGate(gate);
        }
        return true;
    }

    public int ramDamageFor(DeployedGate gate, int baseDamage) {
        if (gate == null) {
            return Math.max(1, baseDamage);
        }
        double mult = siegeService.getConfig().getCastleGateRamDamageMultiplier();
        if (gate.braceHp > 0L) {
            mult *= siegeService.getConfig().getCastleGateBraceRamDamageMultiplier();
        }
        double raw = baseDamage * mult * gate.sizeScale;
        int floored = 5 * (int) Math.floor(raw / 5.0);
        return Math.max(5, floored);
    }

    /** Result of charge-based castle-gate repair (1 charge = 1 HP). */
    public record GateRepairResult(boolean touched, long hpRestored, long chargesSpent) {
        public static GateRepairResult none() {
            return new GateRepairResult(false, 0L, 0L);
        }
    }

    /**
     * Repair Magic Wand on a nearby castle gate: restore up to {@code budget} HP (1:1 charges).
     * Clears {@code breached} once HP &gt; 0 and removes the BREACHED hologram.
     */
    public GateRepairResult repairNear(Player player, Block center, long budget) {
        if (player == null || center == null || budget <= 0L) {
            return GateRepairResult.none();
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(center);
        if (claimOpt.isEmpty() || !siegeService.isMember(claimOpt.get(), player.getUniqueId())) {
            return GateRepairResult.none();
        }
        DeployedGate near = findGateNear(center, 8);
        String breachKey = nearestBreachKey(center);
        if (near == null && breachKey != null) {
            return repairPersistedBreach(player, breachKey, claimOpt.get(), budget);
        }
        if (near == null) {
            return GateRepairResult.none();
        }
        return repairDeployedGate(player, near, claimOpt.get(), budget);
    }

    /** @deprecated use {@link #repairNear(Player, Block, long)} */
    @Deprecated
    public boolean tryRepairNear(Player player, Block center) {
        return repairNear(player, center, Long.MAX_VALUE / 4L).touched();
    }

    private DeployedGate findGateNear(Block center, int range) {
        if (center == null || center.getWorld() == null) {
            return null;
        }
        DeployedGate near = null;
        int best = Integer.MAX_VALUE;
        for (DeployedGate gate : byKey.values()) {
            if (!gate.worldId.equals(center.getWorld().getUID())) {
                continue;
            }
            int dx = Math.abs(gate.minX - center.getX());
            int dy = Math.abs(gate.minY - center.getY());
            int dz = Math.abs(gate.minZ - center.getZ());
            if (dx > range || dy > range || dz > range) {
                continue;
            }
            int dist = dx + dy + dz;
            if (dist < best) {
                best = dist;
                near = gate;
            }
        }
        return near;
    }

    private GateRepairResult repairDeployedGate(
            Player player, DeployedGate gate, SiegeCore core, long budget
    ) {
        boolean offline = siegeService.usesOfflineDefense(core);
        long max = computeMaxHp(gate, core, offline);
        gate.maxHp = max;
        if (gate.breached) {
            gate.hp = Math.min(gate.hp, 0L);
        } else if (gate.hp > max) {
            gate.hp = max;
        }
        long missing = Math.max(0L, max - Math.max(0L, gate.hp));
        if (missing <= 0L && !gate.breached) {
            return GateRepairResult.none();
        }
        if (missing <= 0L && gate.breached) {
            // Breached with stale full HP — treat as needing a full rebuild.
            missing = max;
            gate.hp = 0L;
        }
        long spend = Math.min(missing, budget);
        if (spend <= 0L) {
            return GateRepairResult.none();
        }
        gate.hp = Math.min(max, Math.max(0L, gate.hp) + spend);
        clearBreachState(gate);
        persistGate(gate);
        flushPersist();
        if (gate.hp < gate.maxHp) {
            showHpHologram(gate, gate.outward);
        } else {
            clearGateHolograms(gate);
        }
        Location at = portalCenter(gate);
        World world = at.getWorld();
        if (world != null) {
            world.spawnParticle(Particle.HAPPY_VILLAGER, at, 10, gate.width * 0.25, gate.height * 0.25, 0.2, 0);
        }
        if (player != null) {
            if (gate.hp >= gate.maxHp) {
                SiegeFeedback.success(player, gate.open
                        ? "Castle gate fully repaired — you can close it again."
                        : "Castle gate fully repaired.");
            } else {
                SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                        SiegeFeedback.bold("Gate", SiegeFeedback.SUCCESS),
                        SiegeFeedback.plain(" ", SiegeFeedback.SUCCESS),
                        SiegeFeedback.value(gate.hp + "/" + gate.maxHp),
                        SiegeFeedback.plain(" HP", SiegeFeedback.SUCCESS),
                        SiegeFeedback.sep(),
                        SiegeFeedback.plain("-", SiegeFeedback.HINT),
                        SiegeFeedback.value(String.valueOf(spend)),
                        SiegeFeedback.plain(" charges", SiegeFeedback.HINT)));
            }
        }
        return new GateRepairResult(true, spend, spend);
    }

    private GateRepairResult repairPersistedBreach(
            Player player, String breachKey, SiegeCore core, long budget
    ) {
        PersistedGate pg = persisted.get(breachKey);
        if (pg == null) {
            breached.remove(breachKey);
            return GateRepairResult.none();
        }
        long max = Math.max(1L, pg.maxHp);
        long hp = Math.max(0L, pg.hp);
        if (!pg.breached && hp >= max) {
            return GateRepairResult.none();
        }
        if (pg.breached) {
            hp = Math.min(hp, 0L);
        }
        long missing = Math.max(0L, max - hp);
        if (missing <= 0L) {
            missing = max;
            hp = 0L;
        }
        long spend = Math.min(missing, budget);
        if (spend <= 0L) {
            return GateRepairResult.none();
        }
        pg.hp = Math.min(max, hp + spend);
        pg.maxHp = max;
        if (pg.hp > 0L) {
            pg.breached = false;
            breached.remove(breachKey);
        }
        flushPersist();
        restoreFromPersisted(pg);
        DeployedGate restored = byKey.get(breachKey);
        if (restored != null) {
            clearBreachState(restored);
            if (restored.hp < restored.maxHp) {
                showHpHologram(restored, restored.outward);
            } else {
                clearGateHolograms(restored);
            }
        }
        if (player != null) {
            SiegeFeedback.success(player, pg.hp >= max
                    ? "Castle gate fully restored."
                    : "Castle gate partially restored (" + pg.hp + "/" + max + ").");
        }
        return new GateRepairResult(true, spend, spend);
    }

    /** Clear breached flag + BREACHED/HP holograms (including nearby orphan TextDisplays). */
    private void clearBreachState(DeployedGate gate) {
        if (gate == null) {
            return;
        }
        if (gate.hp > 0L) {
            gate.breached = false;
            breached.remove(gate.key);
            PersistedGate pg = persisted.get(gate.key);
            if (pg != null) {
                pg.breached = false;
                pg.hp = gate.hp;
                pg.maxHp = gate.maxHp;
            }
        }
        clearGateHolograms(gate);
        despawnOrphanTextHolos(gate);
    }

    private void clearGateHolograms(DeployedGate gate) {
        if (gate == null) {
            return;
        }
        if (gate.holo != null && gate.holo.isValid()) {
            gate.holo.remove();
        }
        gate.holo = null;
        clearHoloInside(gate);
        gate.holoUntilMs = 0L;
    }

    /** Strip leftover BREACHED TextDisplays that lost their DeployedGate reference. */
    private void despawnOrphanTextHolos(DeployedGate gate) {
        if (gate == null) {
            return;
        }
        Location center = portalCenter(gate);
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        double r = Math.max(gate.width, gate.height) + 3.0;
        for (Entity entity : world.getNearbyEntities(center, r, r, r)) {
            if (!(entity instanceof TextDisplay display)) {
                continue;
            }
            if (gate.holo != null && gate.holo.getUniqueId().equals(display.getUniqueId())) {
                continue;
            }
            if (gate.holoInside != null && gate.holoInside.getUniqueId().equals(display.getUniqueId())) {
                continue;
            }
            Component text = display.text();
            if (text == null) {
                continue;
            }
            String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(text);
            if (plain != null && plain.toUpperCase(java.util.Locale.ROOT).contains("BREACHED")) {
                display.remove();
            }
        }
    }

    /**
     * Why planting is denied, if any.
     */
    public Optional<String> denyPlantReason(Player player, Block clicked, BlockFace hitFace) {
        if (player == null || clicked == null) {
            return Optional.of("Invalid plant target.");
        }
        BlockFace outward = resolveOutward(player, hitFace);
        if (outward == null) {
            return Optional.of("Right-click a wall face or opening.");
        }
        Optional<Portal> portalOpt = buildPlantedPortal(clicked, outward, hitFace);
        if (portalOpt.isEmpty()) {
            return Optional.of("Need a framed opening "
                    + siegeService.getConfig().getCastleGateMinWidth() + "×"
                    + siegeService.getConfig().getCastleGateMinHeight()
                    + " to "
                    + siegeService.getConfig().getCastleGateMaxWidth() + "×"
                    + siegeService.getConfig().getCastleGateMaxHeight()
                    + " (floor, side walls, and ceiling"
                    + (siegeService.getConfig().isCastleGateAllowArchedTop()
                    ? "; arched tops OK if every column is at least "
                    + siegeService.getConfig().getCastleGateMinHeight() + " tall"
                    : "")
                    + ").");
        }
        Portal portal = portalOpt.get();
        if (byKey.containsKey(portal.key()) || breached.contains(portal.key())) {
            return Optional.of("A castle gate is already here.");
        }
        for (DeployedGate other : byKey.values()) {
            if (other.worldId.equals(portal.world.getUID()) && portalsOverlap(other, portal)) {
                return Optional.of("Too close to another castle gate.");
            }
        }
        if (siegeService.getConfig().isCastleGateRequireClaim()) {
            Optional<SiegeCore> claimOpt = findClaimForPortal(portal);
            if (claimOpt.isEmpty()) {
                return Optional.of("Castle gates can only be placed in a claim.");
            }
            if (!siegeService.isMember(claimOpt.get(), player.getUniqueId())) {
                return Optional.of("Only claim members can place castle gates.");
            }
            if (siegeService.isRaidActive(claimOpt.get())) {
                return Optional.of("Cannot place a castle gate during a siege.");
            }
        } else {
            Optional<SiegeCore> claimOpt = findClaimForPortal(portal);
            if (claimOpt.isPresent() && siegeService.isRaidActive(claimOpt.get())) {
                return Optional.of("Cannot place a castle gate during a siege.");
            }
        }
        return Optional.empty();
    }

    /** Plant a fixed-size castle gate. Returns true if spawned. */
    public boolean deploy(Player player, Block clicked, BlockFace hitFace) {
        return deploy(player, clicked, hitFace, null);
    }

    /** Plant using optional source item (stores HP / brace CD from retrieve). */
    public boolean deploy(Player player, Block clicked, BlockFace hitFace, ItemStack sourceItem) {
        Optional<String> deny = denyPlantReason(player, clicked, hitFace);
        if (deny.isPresent()) {
            return false;
        }
        BlockFace outward = resolveOutward(player, hitFace);
        Optional<Portal> portalOpt = buildPlantedPortal(clicked, outward, hitFace);
        if (portalOpt.isEmpty()) {
            return false;
        }
        Portal portal = portalOpt.get();
        Long storedHp = null;
        long braceBrokenUntil = 0L;
        if (sourceItem != null) {
            storedHp = siegeService.getItems().readCastleGateHp(sourceItem).orElse(null);
            braceBrokenUntil = siegeService.getItems().readCastleGateBraceBrokenUntil(sourceItem).orElse(0L);
        }
        spawnGate(portal, findClaimForPortal(portal).orElse(null), player.getUniqueId(),
                storedHp, braceBrokenUntil);
        Location at = portalCenter(portal);
        World world = at.getWorld();
        if (world != null) {
            world.playSound(at, Sound.BLOCK_WOODEN_DOOR_CLOSE, SoundCategory.BLOCKS, 0.8f, 0.7f);
            world.spawnParticle(Particle.CLOUD, at, 12, portal.width * 0.2, portal.height * 0.15, 0.2, 0.01);
        }
        SiegeFeedback.success(player, "Castle gate placed.");
        return true;
    }

    /** Ghost preview while holding the castle gate tool. */
    public GatePlantPreview buildPlantPreview(Player player, Block clicked, BlockFace hitFace) {
        BlockFace outward = resolveOutward(player, hitFace);
        if (outward == null || clicked == null) {
            return GatePlantPreview.invalid("Right-click a wall face or opening.");
        }
        Optional<Portal> portalOpt = buildPlantedPortal(clicked, outward, hitFace);
        Optional<String> deny = denyPlantReason(player, clicked, hitFace);
        if (portalOpt.isEmpty()) {
            // Approximate pose at the aimed block so the player still sees a red ghost.
            Portal approx = approximatePortal(clicked, outward);
            return toPreview(approx, false, deny.orElse("Need a framed opening (floor, sides, ceiling)."));
        }
        return toPreview(portalOpt.get(), deny.isEmpty(), deny.orElse(null));
    }

    private GatePlantPreview toPreview(Portal portal, boolean valid, String deny) {
        Location leftLoc = hingeLocation(portal, true);
        Location rightLoc = hingeLocation(portal, false);
        float leafW = leafWidth(portal.width);
        return new GatePlantPreview(
                valid,
                deny,
                leftLoc,
                rightLoc,
                leafTransform(true, 0f, 1f, leafW, (float) portal.height, portal.outward, 0f),
                leafTransform(false, 0f, 1f, leafW, (float) portal.height, portal.outward, 0f),
                paperCmd(leafCmd(portal.width, modelHeight(portal), true, isArched(portal))),
                paperCmd(leafCmd(portal.width, modelHeight(portal), false, isArched(portal))),
                portal.minX,
                portal.minY,
                portal.minZ,
                portal.width,
                portal.clearHeight,
                portal.axisEastWest
        );
    }

    private Portal approximatePortal(Block clicked, BlockFace outward) {
        int width = siegeService.getConfig().getCastleGateMinWidth();
        int height = siegeService.getConfig().getCastleGateMinHeight();
        boolean axisEastWest = outward == BlockFace.NORTH || outward == BlockFace.SOUTH;
        BlockFace along = axisEastWest ? BlockFace.EAST : BlockFace.SOUTH;
        // Best-effort: if clicking inside a clear hole, show measured size for the red ghost.
        if (isPlantClear(clicked)) {
            Block seed = snapToOpeningFloor(clicked, siegeService.getConfig().getCastleGateMaxHeight());
            MeasuredOpening m = measureClearOpening(
                    seed, along,
                    siegeService.getConfig().getCastleGateMaxWidth(),
                    siegeService.getConfig().getCastleGateMaxHeight());
            if (m != null) {
                width = Math.max(1, m.width);
                height = Math.max(1, m.height);
                Block origin = m.origin;
                int minX = axisEastWest
                        ? Math.min(origin.getX(), origin.getRelative(along, width - 1).getX())
                        : origin.getX();
                int minZ = axisEastWest
                        ? origin.getZ()
                        : Math.min(origin.getZ(), origin.getRelative(along, width - 1).getZ());
                return new Portal(clicked.getWorld(), minX, origin.getY(), minZ, width, height, height,
                        axisEastWest, outward, 1.0, "preview");
            }
        }
        Block origin = clicked.getRelative(along.getOppositeFace(), width / 2);
        int minX = axisEastWest
                ? Math.min(origin.getX(), origin.getRelative(along, width - 1).getX())
                : origin.getX();
        int minZ = axisEastWest
                ? origin.getZ()
                : Math.min(origin.getZ(), origin.getRelative(along, width - 1).getZ());
        return new Portal(clicked.getWorld(), minX, origin.getY(), minZ, width, height, height,
                axisEastWest, outward, 1.0, "preview");
    }

    private Optional<SiegeCore> findClaimForPortal(Portal portal) {
        Optional<SiegeCore> atCorner = siegeService.findClaimAt(
                portal.world.getBlockAt(portal.minX, portal.minY, portal.minZ));
        if (atCorner.isPresent()) {
            return atCorner;
        }
        int cx = portal.axisEastWest ? portal.minX + portal.width / 2 : portal.minX;
        int cz = portal.axisEastWest ? portal.minZ : portal.minZ + portal.width / 2;
        return siegeService.findClaimAt(portal.world.getBlockAt(cx, portal.minY + portal.clearHeight / 2, cz));
    }

    /** Horizontal plant facing: wall hit face, or opposite of player look when aiming floor/ceiling. */
    private BlockFace resolveOutward(Player player, BlockFace hitFace) {
        BlockFace horizontal = horizontalFace(hitFace);
        if (horizontal != null) {
            return horizontal;
        }
        if (player == null) {
            return null;
        }
        // Looking at floor/ceiling near a doorway — face the door toward the player.
        BlockFace facing = player.getFacing();
        return switch (facing) {
            case NORTH, SOUTH, EAST, WEST -> facing.getOppositeFace();
            default -> BlockFace.SOUTH;
        };
    }

    /** Sneak + left-click hitbox: retrieve gate as item for members. */
    public boolean tryRetrieve(Player player, DeployedGate gate) {
        if (player == null || gate == null) {
            return false;
        }
        if (!player.isSneaking()) {
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.action("Sneak + left-click"),
                    SiegeFeedback.plain(" the gate to retrieve it.")));
            return false;
        }
        if (gate.open || gate.animating) {
            SiegeFeedback.denyMessage(player, "Close the gate before retrieving it.");
            return false;
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(gate.anchorBlock());
        if (siegeService.getConfig().isCastleGateRequireClaim() && claimOpt.isEmpty()) {
            SiegeFeedback.denyMessage(player, "This castle gate has no claim.");
            return false;
        }
        if (claimOpt.isPresent() && !siegeService.isMember(claimOpt.get(), player.getUniqueId())) {
            SiegeFeedback.denyMessage(player, "Only claim members can retrieve this castle gate.");
            return false;
        }
        if (claimOpt.isPresent() && siegeService.isRaidActive(claimOpt.get())) {
            SiegeFeedback.denyMessage(player, "Cannot retrieve the gate during a siege.");
            return false;
        }
        long savedHp = Math.max(0L, gate.hp);
        long braceCd = gate.braceBrokenUntilMs > System.currentTimeMillis()
                ? gate.braceBrokenUntilMs
                : 0L;
        ItemStack item = siegeService.getItems().createCastleGateItem(savedHp, braceCd);
        removeGate(gate, false);
        player.getInventory().addItem(item).values()
                .forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.plain("Castle gate retrieved · "),
                SiegeFeedback.value(String.valueOf(savedHp)),
                SiegeFeedback.plain(" HP")));
        return true;
    }

    /**
     * Sneak + left-click while looking at the door plane (same aim as F).
     * Brace must be removed first via sneak+hold RMB; then the gate can be retrieved.
     */
    public boolean tryRetrieveLookedAt(Player player) {
        if (player == null || !player.isSneaking()) {
            return false;
        }
        Optional<DeployedGate> gateOpt = findGateLookedAt(player, 6.0);
        if (gateOpt.isEmpty()) {
            return false;
        }
        DeployedGate gate = gateOpt.get();
        if (gate.braceHp > 0L) {
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.action("Sneak + hold right-click"),
                    SiegeFeedback.plain(" 4s to retrieve the "),
                    SiegeFeedback.label("Gate Brace")));
            return true;
        }
        return tryRetrieve(player, gate);
    }

    /** Member removes brace and gets the Gate Brace item back (no break cooldown). */
    public boolean tryRetrieveBrace(Player player, DeployedGate gate) {
        if (player == null || gate == null || gate.braceHp <= 0L) {
            return false;
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(gate.anchorBlock());
        if (siegeService.getConfig().isCastleGateRequireClaim() && claimOpt.isEmpty()) {
            SiegeFeedback.denyMessage(player, "This castle gate has no claim.");
            return false;
        }
        if (claimOpt.isPresent() && !siegeService.isMember(claimOpt.get(), player.getUniqueId())) {
            SiegeFeedback.denyMessage(player, "Only claim members can retrieve the brace.");
            return false;
        }
        gate.braceHp = 0L;
        removeBraceDisplay(gate);
        showHpHologram(gate, gate.outward.getOppositeFace());
        persistGate(gate);
        flushPersist();
        ItemStack item = siegeService.getItems().createToolItem(SiegeToolType.GATE_BRACE);
        player.getInventory().addItem(item).values()
                .forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
        Location at = portalCenter(gate);
        World world = at.getWorld();
        if (world != null) {
            world.playSound(at, Sound.BLOCK_CHAIN_BREAK, SoundCategory.BLOCKS, 0.95f, 1.15f);
            world.playSound(at, Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.8f, 0.9f);
            world.spawnParticle(Particle.BLOCK, at, 32, gate.width * 0.25, 0.18, 0.14,
                    Material.IRON_BARS.createBlockData());
            world.spawnParticle(Particle.CLOUD, at, 10, gate.width * 0.15, 0.1, 0.1, 0.01);
        }
        if (player != null) {
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.7f, 1.1f);
        }
        SiegeFeedback.success(player, "Gate Brace retrieved.");
        return true;
    }

    public void scanAround(Block block) {
        if (block == null || block.getWorld() == null || byKey.isEmpty()) {
            return;
        }
        World world = block.getWorld();
        int r = siegeService.getConfig().getCastleGateMaxWidth() + 2;
        boolean dirty = false;
        for (DeployedGate gate : List.copyOf(byKey.values())) {
            if (!gate.worldId.equals(world.getUID())) {
                continue;
            }
            if (Math.abs(gate.minX - block.getX()) > r + 4
                    || Math.abs(gate.minZ - block.getZ()) > r + 4
                    || Math.abs(gate.minY - block.getY()) > gate.clearHeight + 4) {
                continue;
            }
            WorldClearState clear = plantedClearState(gate);
            if (clear == WorldClearState.WORLD_MISSING) {
                continue;
            }
            if (clear == WorldClearState.BLOCKED) {
                Location dropAt = portalCenter(gate);
                long savedHp = Math.max(0L, gate.hp);
                long braceCd = gate.braceBrokenUntilMs > System.currentTimeMillis()
                        ? gate.braceBrokenUntilMs : 0L;
                removeGate(gate, false);
                if (dropAt.getWorld() != null) {
                    dropAt.getWorld().dropItemNaturally(dropAt,
                            siegeService.getItems().createCastleGateItem(savedHp, braceCd));
                }
                dirty = true;
            }
        }
        if (dirty) {
            markPersistDirty();
        }
    }

    private enum WorldClearState {
        CLEAR, BLOCKED, WORLD_MISSING
    }

    private WorldClearState plantedClearState(DeployedGate gate) {
        World world = Bukkit.getWorld(gate.worldId);
        if (world == null) {
            return WorldClearState.WORLD_MISSING;
        }
        BlockFace along = gate.axisEastWest ? BlockFace.EAST : BlockFace.SOUTH;
        Block origin = world.getBlockAt(gate.minX, gate.minY, gate.minZ);
        for (int i = 0; i < gate.width; i++) {
            Block col = origin.getRelative(along, i);
            for (int y = 0; y < gate.clearHeight; y++) {
                Block cell = col.getRelative(BlockFace.UP, y);
                if (!isPlantClear(cell)) {
                    return WorldClearState.BLOCKED;
                }
            }
        }
        return WorldClearState.CLEAR;
    }

    /** Remove visuals + maps; optionally keep breached persistence. */
    private void removeGate(DeployedGate gate, boolean asBreach) {
        if (gate == null) {
            return;
        }
        removeVisuals(gate, true);
        byKey.remove(gate.key);
        if (asBreach) {
            persistBreach(gate.key);
        } else {
            persisted.remove(gate.key);
            breached.remove(gate.key);
        }
        markPersistDirty();
    }

    private Optional<Portal> buildPlantedPortal(Block clicked, BlockFace outward, BlockFace hitFace) {
        int minW = siegeService.getConfig().getCastleGateMinWidth();
        int minH = siegeService.getConfig().getCastleGateMinHeight();
        int maxW = siegeService.getConfig().getCastleGateMaxWidth();
        int maxH = siegeService.getConfig().getCastleGateMaxHeight();
        boolean axisEastWest = outward == BlockFace.NORTH || outward == BlockFace.SOUTH;
        BlockFace along = axisEastWest ? BlockFace.EAST : BlockFace.SOUTH;

        for (Block candidate : plantSeedCandidates(clicked, outward, hitFace, along, maxW, maxH)) {
            Optional<Portal> portal = portalFromSeed(candidate, outward, along, axisEastWest, minW, minH, maxW, maxH);
            if (portal.isPresent()) {
                return portal;
            }
        }
        return Optional.empty();
    }

    private Optional<Portal> portalFromSeed(
            Block seed, BlockFace outward, BlockFace along, boolean axisEastWest,
            int minW, int minH, int maxW, int maxH
    ) {
        if (seed == null) {
            return Optional.empty();
        }
        // Drop to the floor of the opening, then measure the full clear hollow.
        seed = snapToOpeningFloor(seed, maxH);
        MeasuredOpening measured = measureClearOpening(seed, along, maxW, maxH);
        if (measured == null || measured.width < minW || measured.height < minH) {
            return Optional.empty();
        }

        int width = measured.width;
        int inscribed = measured.height;
        int tall = measured.maxHeight;
        int[] colHeights = measured.colHeights;
        Block origin = measured.origin;
        if (siegeService.getConfig().isCastleGateRequireOddWidth() && width % 2 == 0) {
            // Shrink one column so leaves stay symmetric.
            width -= 1;
            if (width < minW) {
                return Optional.empty();
            }
            colHeights = java.util.Arrays.copyOf(colHeights, width);
            inscribed = Integer.MAX_VALUE;
            tall = 0;
            for (int h : colHeights) {
                inscribed = Math.min(inscribed, h);
                tall = Math.max(tall, h);
            }
        }
        if (width > maxW || tall > maxH || inscribed < minH) {
            return Optional.empty();
        }

        int minX;
        int minZ;
        if (axisEastWest) {
            minX = Math.min(origin.getX(), origin.getRelative(along, width - 1).getX());
            minZ = origin.getZ();
        } else {
            minZ = Math.min(origin.getZ(), origin.getRelative(along, width - 1).getZ());
            minX = origin.getX();
        }
        int minY = origin.getY();
        if (!rectangleClear(origin, along, width, inscribed)) {
            return Optional.empty();
        }
        if (!hasFramedOpening(origin.getWorld(), minX, minY, minZ, width, colHeights, axisEastWest,
                siegeService.getConfig().isCastleGateAllowArchedTop(), maxH)) {
            return Optional.empty();
        }
        double sizeScale = (width * (double) tall) / (double) (minW * minH);
        String key = origin.getWorld().getUID() + ":" + minX + ":" + minY + ":" + minZ
                + ":" + (axisEastWest ? "X" : "Z");
        BlockFace facing = faceOutwardAwayFromClaim(
                origin.getWorld(), minX, minY, minZ, width, tall, axisEastWest, outward);
        // clearHeight = inscribed rectangle; height = tallest column (fills under arch).
        return Optional.of(new Portal(origin.getWorld(), minX, minY, minZ, width, inscribed, tall,
                axisEastWest, facing, sizeScale, key));
    }

    /**
     * Ordered hollow-cell guesses from a click. Floor/ceiling prefer the doorway side
     * of the block, then step into the wall plane so courtyard sill clicks still work.
     */
    private java.util.List<Block> plantSeedCandidates(
            Block clicked, BlockFace outward, BlockFace hitFace, BlockFace along, int width, int height
    ) {
        java.util.LinkedHashSet<Block> ordered = new java.util.LinkedHashSet<>();
        if (isPlantClear(clicked)) {
            ordered.add(clicked);
        }
        if (hitFace == BlockFace.UP || hitFace == BlockFace.DOWN) {
            Block onFace = clicked.getRelative(hitFace);
            if (isPlantClear(onFace)) {
                ordered.add(onFace);
            }
            // Walk into / out of the wall at doorway height (courtyard floor → opening).
            for (int step = 1; step <= 3; step++) {
                Block towardWall = onFace.getRelative(outward.getOppositeFace(), step);
                if (isPlantClear(towardWall)) {
                    ordered.add(towardWall);
                }
                Block towardOut = onFace.getRelative(outward, step);
                if (isPlantClear(towardOut)) {
                    ordered.add(towardOut);
                }
            }
        }
        Block primary = findPlantSeed(clicked, outward, hitFace, along, width, height);
        if (primary != null) {
            ordered.add(primary);
        }
        return new java.util.ArrayList<>(ordered);
    }

    private static final class MeasuredOpening {
        final Block origin;
        final int width;
        /** Inscribed / min column height. */
        final int height;
        final int maxHeight;
        final int[] colHeights;

        MeasuredOpening(Block origin, int width, int height, int maxHeight, int[] colHeights) {
            this.origin = origin;
            this.width = width;
            this.height = height;
            this.maxHeight = maxHeight;
            this.colHeights = colHeights;
        }
    }

    /**
     * Largest clear opening from a floor-level seed. With arched tops allowed, side
     * columns may be shorter than the center; the planted height is the inscribed
     * rectangle (min column height) so the door fits under the arch.
     */
    private MeasuredOpening measureClearOpening(Block seed, BlockFace along, int maxW, int maxH) {
        if (!isPlantClear(seed)) {
            return null;
        }
        int minH = siegeService.getConfig().getCastleGateMinHeight();
        boolean allowArch = siegeService.getConfig().isCastleGateAllowArchedTop();
        int seedH = columnClearHeight(seed, maxH);
        if (seedH < minH) {
            return null;
        }

        BlockFace opposite = along.getOppositeFace();
        // Expand while each neighbor column is tall enough (minH), or matches seed when flat.
        int left = 0;
        while (left + 1 < maxW) {
            Block col = seed.getRelative(opposite, left + 1);
            int colH = columnClearHeight(col, maxH);
            if (allowArch) {
                if (colH < minH) {
                    break;
                }
            } else if (colH < seedH) {
                break;
            }
            left++;
        }
        int right = 0;
        while (left + 1 + right < maxW) {
            Block col = seed.getRelative(along, right + 1);
            int colH = columnClearHeight(col, maxH);
            if (allowArch) {
                if (colH < minH) {
                    break;
                }
            } else if (colH < seedH) {
                break;
            }
            right++;
        }
        int width = left + 1 + right;
        Block origin = seed.getRelative(opposite, left);

        int[] colHeights = new int[width];
        int height = Integer.MAX_VALUE;
        int maxHeight = 0;
        for (int i = 0; i < width; i++) {
            int colH = columnClearHeight(origin.getRelative(along, i), maxH);
            colHeights[i] = colH;
            height = Math.min(height, colH);
            maxHeight = Math.max(maxHeight, colH);
        }
        if (height == Integer.MAX_VALUE) {
            height = 0;
        }
        if (!allowArch) {
            // Flat ceiling: every column must match.
            for (int colH : colHeights) {
                if (colH < height) {
                    return null;
                }
            }
            maxHeight = height;
        }
        height = Math.min(height, maxH);
        maxHeight = Math.min(maxHeight, maxH);
        if (height < minH || width <= 0) {
            return null;
        }
        return new MeasuredOpening(origin, width, height, maxHeight, colHeights);
    }

    /** Clear air cells upward from base until solid / max. */
    private int columnClearHeight(Block base, int maxH) {
        if (base == null || !isPlantClear(base)) {
            return 0;
        }
        int h = 0;
        for (int y = 0; y < maxH; y++) {
            if (!isPlantClear(base.getRelative(BlockFace.UP, y))) {
                break;
            }
            h++;
        }
        return h;
    }

    /** Drop through clear cells until standing on the opening floor. */
    private Block snapToOpeningFloor(Block seed, int maxDrop) {
        Block feet = seed;
        for (int step = 0; step < maxDrop; step++) {
            Block below = feet.getRelative(BlockFace.DOWN);
            if (!isPlantClear(below)) {
                break;
            }
            feet = below;
        }
        return feet;
    }

    /**
     * Floor + side jambs + ceiling. With {@code allowArch}, each column may have its
     * own ceiling height (stepped / arched lintel) from {@code colHeights}.
     * Jambs only need to reach the spring line (edge column heights), not the
     * arch apex — otherwise normal arched gateways cannot be planted.
     */
    private static boolean hasFramedOpening(
            World world, int minX, int minY, int minZ, int width, int[] colHeights,
            boolean axisEastWest, boolean allowArch, int maxH
    ) {
        if (world == null || colHeights == null || colHeights.length < width) {
            return false;
        }
        int tallest = 0;
        for (int i = 0; i < width; i++) {
            int x = axisEastWest ? minX + i : minX;
            int z = axisEastWest ? minZ : minZ + i;
            int colH = Math.max(1, colHeights[i]);
            tallest = Math.max(tallest, colH);
            if (!isFrameSolid(world.getBlockAt(x, minY - 1, z))) {
                return false;
            }
            for (int y = 0; y < colH; y++) {
                if (!isPlantClear(world.getBlockAt(x, minY + y, z))) {
                    return false;
                }
            }
            if (!hasColumnLintel(world, x, minY, z, colH, maxH, allowArch)) {
                return false;
            }
        }
        int leftJambH = allowArch ? Math.max(1, colHeights[0]) : tallest;
        int rightJambH = allowArch ? Math.max(1, colHeights[width - 1]) : tallest;
        for (int y = 0; y < leftJambH; y++) {
            if (axisEastWest) {
                if (!isFrameSolid(world.getBlockAt(minX - 1, minY + y, minZ))) {
                    return false;
                }
            } else if (!isFrameSolid(world.getBlockAt(minX, minY + y, minZ - 1))) {
                return false;
            }
        }
        for (int y = 0; y < rightJambH; y++) {
            if (axisEastWest) {
                if (!isFrameSolid(world.getBlockAt(minX + width, minY + y, minZ))) {
                    return false;
                }
            } else if (!isFrameSolid(world.getBlockAt(minX, minY + y, minZ + width))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Each column needs a solid lintel at or above its clear height.
     * For arches, stairs/slabs/full blocks all count; ignore decorative
     * non-solids in the search path.
     */
    private static boolean hasColumnLintel(
            World world, int x, int minY, int z, int colH, int maxH, boolean allowArch
    ) {
        if (!allowArch) {
            return isFrameSolid(world.getBlockAt(x, minY + colH, z));
        }
        int limit = Math.max(colH, maxH);
        for (int y = colH; y <= limit; y++) {
            Block b = world.getBlockAt(x, minY + y, z);
            if (isFrameSolid(b)) {
                return true;
            }
            // Hollow gap above the clear column is fine; keep scanning for a lintel.
            if (isPlantClear(b) || b.getType().isAir()) {
                continue;
            }
            // Non-full blocks that still close the top (stairs, slabs, etc.)
            if (b.getType().isSolid()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFrameSolid(Block block) {
        if (block == null) {
            return false;
        }
        Material t = block.getType();
        return t.isSolid() && !isFluid(t) && !isClearCell(block);
    }

    /**
     * {@code outward} is the outside face of the wall (away from claim core when claimed).
     */
    private BlockFace faceOutwardAwayFromClaim(
            World world, int minX, int minY, int minZ, int width, int height,
            boolean axisEastWest, BlockFace clickedOutward
    ) {
        BlockFace outward = clickedOutward;
        Location center = axisEastWest
                ? new Location(world, minX + width * 0.5, minY + height * 0.5, minZ + 0.5)
                : new Location(world, minX + 0.5, minY + height * 0.5, minZ + width * 0.5);
        Optional<SiegeCore> claim = siegeService.findClaimAt(center.getBlock());
        if (claim.isPresent()) {
            SiegeCore c = claim.get();
            Vector toCore = new Vector(c.getX() + 0.5, c.getY() + 0.5, c.getZ() + 0.5)
                    .subtract(center.toVector());
            if (toCore.dot(outward.getDirection()) > 0) {
                outward = outward.getOppositeFace();
            }
        }
        return outward;
    }

    /**
     * Pick an air cell inside the wall opening layer (never freestanding courtyard air).
     * Floor clicks prefer upward (into the doorway); ceiling clicks prefer downward.
     * Searching under the sill first used to steal the seed into basements/caves.
     */
    private Block findPlantSeed(
            Block clicked, BlockFace outward, BlockFace hitFace, BlockFace along, int width, int height
    ) {
        if (isPlantClear(clicked)) {
            return clicked;
        }
        // Floor/ceiling: the block on the clicked face is the doorway hollow.
        if (hitFace == BlockFace.UP || hitFace == BlockFace.DOWN) {
            Block onFace = clicked.getRelative(hitFace);
            if (isPlantClear(onFace)) {
                return onFace;
            }
        }
        boolean preferUp = hitFace == BlockFace.UP;
        boolean preferDown = hitFace == BlockFace.DOWN;
        Block inLayer = findNearbyClearInLayer(clicked, along, width, height, preferUp, preferDown);
        if (inLayer != null) {
            return inLayer;
        }
        // Peek one block toward the player into a thick wall's opening plane.
        Block inward = clicked.getRelative(outward.getOppositeFace());
        if (isPlantClear(inward)) {
            return inward;
        }
        // Floor near a doorway: step into the wall plane along look facing.
        if (hitFace == BlockFace.UP || hitFace == BlockFace.DOWN) {
            Block inPlane = clicked.getRelative(outward.getOppositeFace()).getRelative(hitFace);
            if (isPlantClear(inPlane)) {
                return inPlane;
            }
            Block outPlane = clicked.getRelative(outward).getRelative(hitFace);
            if (isPlantClear(outPlane)) {
                return outPlane;
            }
        }
        return null;
    }

    private Block findNearbyClearInLayer(
            Block solid, BlockFace along, int width, int height, boolean preferUp, boolean preferDown
    ) {
        BlockFace opposite = along.getOppositeFace();
        int maxShift = Math.max(width, 2);
        int[] dys = buildVerticalSearchOrder(height, preferUp, preferDown);
        for (int dy : dys) {
            Block row = dy >= 0 ? solid.getRelative(BlockFace.UP, dy) : solid.getRelative(BlockFace.DOWN, -dy);
            if (isPlantClear(row)) {
                return row;
            }
            for (int s = 1; s <= maxShift; s++) {
                for (BlockFace dir : new BlockFace[]{along, opposite}) {
                    Block candidate = row.getRelative(dir, s);
                    if (isPlantClear(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    /** Vertical offsets to scan from a solid click: floor → up first, ceiling → down first. */
    private static int[] buildVerticalSearchOrder(int height, boolean preferUp, boolean preferDown) {
        int upMax = Math.max(1, height);
        if (preferUp) {
            int[] order = new int[upMax + 2];
            int i = 0;
            for (int dy = 0; dy < upMax; dy++) {
                order[i++] = dy;
            }
            order[i++] = -1;
            order[i] = -2;
            return order;
        }
        if (preferDown) {
            int[] order = new int[upMax + 2];
            int i = 0;
            order[i++] = -1;
            order[i++] = -2;
            for (int dy = 0; dy < upMax; dy++) {
                order[i++] = dy;
            }
            return order;
        }
        // Wall face: slight downward bias keeps thick-wall sill clicks working.
        int[] order = new int[upMax + 1];
        int i = 0;
        order[i++] = -1;
        for (int dy = 0; dy < upMax; dy++) {
            order[i++] = dy;
        }
        return order;
    }

    private Block snapDownInOpening(Block seed, int height) {
        Block feet = seed;
        for (int step = 0; step < height; step++) {
            Block below = feet.getRelative(BlockFace.DOWN);
            if (!isPlantClear(below)) {
                break;
            }
            // Keep the full gate height clear above the new feet.
            if (!columnClearFrom(below, height)) {
                break;
            }
            feet = below;
        }
        return feet;
    }

    /**
     * Find an origin (low corner along +along) such that width×height from origin is clear.
     * Tries centering on {@code seed}, then shifts to fit inside the opening.
     */
    private Block fitClearRectangle(Block seed, BlockFace along, int width, int height) {
        int half = width / 2;
        BlockFace opposite = along.getOppositeFace();
        // Preferred: centered on seed
        for (int shift = 0; shift <= width + 1; shift++) {
            int[] deltas = shift == 0 ? new int[]{0} : new int[]{-shift, shift};
            for (int delta : deltas) {
                Block center = delta == 0 ? seed : seed.getRelative(delta > 0 ? along : opposite, Math.abs(delta));
                Block origin = center.getRelative(opposite, half);
                if (rectangleClear(origin, along, width, height)) {
                    return origin;
                }
            }
        }
        return null;
    }

    private boolean rectangleClear(Block origin, BlockFace along, int width, int height) {
        for (int i = 0; i < width; i++) {
            Block col = origin.getRelative(along, i);
            for (int y = 0; y < height; y++) {
                if (!isPlantClear(col.getRelative(BlockFace.UP, y))) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean columnClearFrom(Block base, int height) {
        for (int y = 0; y < height; y++) {
            if (!isPlantClear(base.getRelative(BlockFace.UP, y))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isPlantClear(Block block) {
        if (block == null || isForbiddenInClear(block)) {
            return false;
        }
        if (isClearCell(block)) {
            return true;
        }
        // Tall-grass / snow / etc. in the opening should not block planting.
        Material t = block.getType();
        return block.isReplaceable() && !t.isSolid() && !isFluid(t);
    }

    private static boolean portalsOverlap(DeployedGate gate, Portal portal) {
        if (gate.axisEastWest != portal.axisEastWest) {
            return Math.abs(gate.minX - portal.minX) < gate.width + portal.width
                    && Math.abs(gate.minZ - portal.minZ) < gate.width + portal.width
                    && rangesOverlap(gate.minY, gate.clearHeight, portal.minY, portal.clearHeight);
        }
        if (gate.axisEastWest) {
            return gate.minZ == portal.minZ
                    && rangesOverlap(gate.minX, gate.width, portal.minX, portal.width)
                    && rangesOverlap(gate.minY, gate.clearHeight, portal.minY, portal.clearHeight);
        }
        return gate.minX == portal.minX
                && rangesOverlap(gate.minZ, gate.width, portal.minZ, portal.width)
                && rangesOverlap(gate.minY, gate.clearHeight, portal.minY, portal.clearHeight);
    }

    private static boolean rangesOverlap(int a0, int aLen, int b0, int bLen) {
        return a0 < b0 + bLen && b0 < a0 + aLen;
    }

    private static BlockFace horizontalFace(BlockFace face) {
        if (face == null) {
            return null;
        }
        return switch (face) {
            case NORTH, SOUTH, EAST, WEST -> face;
            default -> null;
        };
    }

    // --- events ---

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (byKey.isEmpty()) {
            return;
        }
        Block block = event.getBlock();
        Bukkit.getScheduler().runTaskLater(plugin, () -> scanAround(block), 1L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (byKey.isEmpty() && breached.isEmpty()) {
            return;
        }
        Block block = event.getBlock();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            tryRestoreBreachedNear(block);
            scanAround(block);
        }, 1L);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (byKey.isEmpty()) {
            return;
        }
        if (event.getTo() == null || event.getFrom().getWorld() == null) {
            return;
        }
        if (event.getTo().getWorld() == null || !event.getTo().getWorld().equals(event.getFrom().getWorld())) {
            return;
        }
        Location from = event.getFrom();
        Location toLoc = event.getTo();
        if (from.getX() == toLoc.getX() && from.getY() == toLoc.getY() && from.getZ() == toLoc.getZ()) {
            return;
        }
        Player player = event.getPlayer();
        if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            return;
        }
        Location to = null;
        boolean changed = false;
        DeployedGate hit = null;
        UUID worldId = toLoc.getWorld().getUID();
        double height = player.getHeight();
        double width = player.getWidth();
        for (DeployedGate gate : byKey.values()) {
            if (!gate.worldId.equals(worldId) || gate.open || gate.breached) {
                continue;
            }
            if (gate.animating && gate.opening) {
                continue;
            }
            if (Math.abs(gate.minX - toLoc.getBlockX()) > gate.width + 2
                    || Math.abs(gate.minZ - toLoc.getBlockZ()) > gate.width + 2
                    || Math.abs(gate.minY - toLoc.getBlockY()) > gate.height + 2) {
                continue;
            }
            if (to == null) {
                to = toLoc.clone();
            }
            if (!resolveSlide(gate, from, to, height, width)) {
                continue;
            }
            changed = true;
            hit = gate;
        }
        if (changed && to != null) {
            event.setTo(to);
            if (hit != null) {
                dampInwardVelocity(player, hit, from);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFluid(BlockFromToEvent event) {
        if (byKey.isEmpty()) {
            return;
        }
        Block to = event.getToBlock();
        Block from = event.getBlock();
        if (!isFluid(from.getType()) && !isFluid(to.getType())) {
            return;
        }
        Location a = from.getLocation().add(0.5, 0.5, 0.5);
        Location b = to.getLocation().add(0.5, 0.5, 0.5);
        for (DeployedGate gate : byKey.values()) {
            if (!gate.worldId.equals(from.getWorld().getUID())) {
                continue;
            }
            if (gate.open || (gate.animating && gate.opening)) {
                continue;
            }
            if (segmentCrossesPlane(gate, a, b) || containsPlane(gate, b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onHitbox(PlayerInteractEntityEvent event) {
        DeployedGate gate = resolveInteractGate(event.getRightClicked());
        if (gate == null) {
            return;
        }
        event.setCancelled(true);
        if (tryBeginOrRefreshBrace(event.getPlayer(), gate)) {
            return;
        }
        if (tryPlantRamFromInteract(event.getPlayer(), gate)) {
            return;
        }
        hintPressF(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onHitboxAt(PlayerInteractAtEntityEvent event) {
        DeployedGate gate = resolveInteractGate(event.getRightClicked());
        if (gate == null) {
            return;
        }
        event.setCancelled(true);
        if (tryBeginOrRefreshBrace(event.getPlayer(), gate)) {
            return;
        }
        if (tryPlantRamFromInteract(event.getPlayer(), gate)) {
            return;
        }
        hintPressF(event.getPlayer());
    }

    /** Keep brace hold channel alive while RMB is held (air/block pulses). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onBraceHoldPulse(PlayerInteractEvent event) {
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.isSneaking()) {
            return;
        }
        Optional<DeployedGate> looked = findGateLookedAt(player, 6.0);
        if (looked.isEmpty()) {
            return;
        }
        DeployedGate gate = looked.get();
        ItemStack hand = player.getInventory().getItemInMainHand();
        Optional<SiegeToolType> held = siegeService.getItems().readToolType(hand);
        boolean holdingBrace = held.isPresent() && held.get() == SiegeToolType.GATE_BRACE;
        // Install needs the item; retrieve works empty-handed (item was consumed on install).
        if (!holdingBrace && gate.braceHp <= 0L) {
            return;
        }
        if (tryBeginOrRefreshBrace(player, gate)) {
            event.setCancelled(true);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    /** Sneak + left-click while looking at the portal retrieves (empty hand / gate item only). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onLeftClickRetrieve(PlayerInteractEvent event) {
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_AIR && action != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.isSneaking()) {
            return;
        }
        ItemStack main = player.getInventory().getItemInMainHand();
        if (main != null && !main.getType().isAir()) {
            Optional<SiegeToolType> held = siegeService.getItems().readToolType(main);
            if (held.isPresent()
                    && held.get() != SiegeToolType.CASTLE_GATE
                    && held.get() != SiegeToolType.GATE_BRACE) {
                return;
            }
            if (siegeService.getItems().isCatapultExplosive(main)) {
                return;
            }
        }
        if (tryRetrieveLookedAt(player)) {
            event.setCancelled(true);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    /** Right-click gate while holding a ram tool → plant against this gate. */
    private boolean tryPlantRamFromInteract(Player player, DeployedGate gate) {
        if (player == null || gate == null || plugin.getSiegeListener() == null) {
            return false;
        }
        return plugin.getSiegeListener().tryPlantRamAgainstGate(player, gate);
    }

    /**
     * Member sneak + hold right-click:
     * install needs Gate Brace item; retrieve works empty-handed (one brace per gate).
     */
    public boolean tryBeginOrRefreshBrace(Player player, DeployedGate gate) {
        if (player == null || gate == null) {
            return false;
        }
        boolean retrieve = gate.braceHp > 0L;
        ItemStack hand = player.getInventory().getItemInMainHand();
        Optional<SiegeToolType> held = siegeService.getItems().readToolType(hand);
        boolean holdingBrace = held.isPresent() && held.get() == SiegeToolType.GATE_BRACE;
        if (!retrieve && !holdingBrace) {
            return false;
        }
        if (!player.isSneaking()) {
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.action("Sneak + hold right-click"),
                    SiegeFeedback.plain(retrieve
                            ? " to retrieve the brace."
                            : " from inside to brace.")));
            return true;
        }
        Optional<String> deny = retrieve
                ? braceRetrieveDenyReason(player, gate)
                : braceInstallDenyReason(player, gate);
        if (deny.isPresent()) {
            braceChannels.remove(player.getUniqueId());
            SiegeFeedback.denyMessage(player, deny.get());
            return true;
        }
        long now = System.currentTimeMillis();
        BraceChannel channel = braceChannels.get(player.getUniqueId());
        if (channel == null || !channel.gateKey.equals(gate.key) || channel.retrieve != retrieve) {
            channel = new BraceChannel(gate.key, retrieve, now, now, now);
            braceChannels.put(player.getUniqueId(), channel);
        } else {
            channel.lastPulseMs = now;
            channel.lastLookOkMs = now;
        }
        return true;
    }

    /** True while this player is mid brace install/retrieve hold. */
    public boolean isBraceChanneling(UUID playerId) {
        return playerId != null && braceChannels.containsKey(playerId);
    }

    /**
     * Packet / interact pulse while holding RMB. Starts a channel if looking at a valid gate.
     */
    public void pulseBraceHold(Player player) {
        if (player == null || !player.isOnline() || !player.isSneaking()) {
            return;
        }
        BraceChannel existing = braceChannels.get(player.getUniqueId());
        if (existing != null) {
            long now = System.currentTimeMillis();
            existing.lastPulseMs = now;
            existing.lastLookOkMs = now;
            return;
        }
        Optional<DeployedGate> looked = findGateLookedAt(player, 7.0);
        if (looked.isEmpty()) {
            return;
        }
        tryBeginOrRefreshBrace(player, looked.get());
    }

    private Optional<String> braceInstallDenyReason(Player player, DeployedGate gate) {
        if (!mayToggleGate(player, gate)) {
            return Optional.of("Only claim members can brace this gate.");
        }
        if (gate.breached) {
            return Optional.of("Repair the gate before bracing it.");
        }
        if (gate.open || gate.animating) {
            return Optional.of("Close the gate before bracing it.");
        }
        if (gate.braceHp > 0L) {
            return Optional.of("This gate is already braced.");
        }
        long now = System.currentTimeMillis();
        if (gate.braceBrokenUntilMs > now) {
            long left = (gate.braceBrokenUntilMs - now + 999L) / 1000L;
            return Optional.of("Brace cooldown · " + left + "s left.");
        }
        if (!isStandingInside(player, gate)) {
            return Optional.of("Brace only from the inside of the gate.");
        }
        return Optional.empty();
    }

    private Optional<String> braceRetrieveDenyReason(Player player, DeployedGate gate) {
        if (!mayToggleGate(player, gate)) {
            return Optional.of("Only claim members can retrieve the brace.");
        }
        if (gate.braceHp <= 0L) {
            return Optional.of("No brace on this gate.");
        }
        if (!isStandingInside(player, gate)) {
            return Optional.of("Retrieve brace only from the inside.");
        }
        return Optional.empty();
    }

    /** Bailey side = opposite of {@code outward}. */
    private boolean isStandingInside(Player player, DeployedGate gate) {
        if (player == null || gate == null || player.getWorld() == null
                || !player.getWorld().getUID().equals(gate.worldId)) {
            return false;
        }
        Location center = portalCenter(gate);
        Vector toPlayer = player.getEyeLocation().toVector().subtract(center.toVector());
        // Outside shares outward; inside is opposite.
        return toPlayer.dot(gate.outward.getDirection()) < -0.05;
    }

    private void tickBraceChannels() {
        if (braceChannels.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        int holdMs = siegeService.getConfig().getCastleGateBraceHoldMillis();
        int timeoutMs = Math.max(800, siegeService.getConfig().getCastleGateBraceHoldTimeoutMillis());
        int lookGraceMs = Math.max(timeoutMs, 900);
        for (Map.Entry<UUID, BraceChannel> entry : List.copyOf(braceChannels.entrySet())) {
            UUID playerId = entry.getKey();
            BraceChannel channel = entry.getValue();
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline()) {
                braceChannels.remove(playerId);
                continue;
            }
            DeployedGate gate = byKey.get(channel.gateKey);
            if (gate == null) {
                braceChannels.remove(playerId);
                continue;
            }
            boolean retrieve = channel.retrieve;
            // Hard cancels only — do not re-check inside / brief look wobble.
            if (!player.isSneaking()
                    || gate.breached
                    || (!retrieve && (gate.open || gate.animating || gate.braceHp > 0L))
                    || (retrieve && gate.braceHp <= 0L)) {
                braceChannels.remove(playerId);
                SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.DENY,
                        SiegeFeedback.plain(retrieve ? "Retrieve cancelled." : "Brace cancelled.")));
                continue;
            }
            ItemStack hand = player.getInventory().getItemInMainHand();
            Optional<SiegeToolType> held = siegeService.getItems().readToolType(hand);
            boolean holdingBrace = held.isPresent() && held.get() == SiegeToolType.GATE_BRACE;
            if (!retrieve && !holdingBrace) {
                braceChannels.remove(playerId);
                continue;
            }
            Optional<DeployedGate> looked = findGateLookedAt(player, 7.0);
            if (looked.isPresent() && looked.get().key.equals(gate.key)) {
                channel.lastLookOkMs = now;
            } else if (now - channel.lastLookOkMs > lookGraceMs) {
                Location center = portalCenter(gate);
                if (player.getWorld() == null
                        || !player.getWorld().getUID().equals(gate.worldId)
                        || player.getLocation().distanceSquared(center) > 10.0 * 10.0) {
                    braceChannels.remove(playerId);
                    SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.DENY,
                            SiegeFeedback.plain("Cancelled — stay near the gate.")));
                    continue;
                }
            }
            // Install and retrieve both require continuous RMB pulses (no look-only complete).
            if (now - channel.lastPulseMs > timeoutMs) {
                braceChannels.remove(playerId);
                SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.DENY,
                        SiegeFeedback.plain("Cancelled — keep holding right-click.")));
                continue;
            }
            long elapsed = now - channel.startedMs;
            double pct = Math.min(1.0, elapsed / (double) holdMs);
            playBraceChannelFx(player, gate, retrieve, pct);
            // Own the action bar every tick so other hints cannot interrupt.
            int filled = (int) Math.round(pct * 10);
            String bar = "█".repeat(Math.max(0, filled)) + "░".repeat(Math.max(0, 10 - filled));
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.label(retrieve ? "Retrieving" : "Bracing"),
                    SiegeFeedback.plain(" " + bar + " ", SiegeFeedback.HINT),
                    SiegeFeedback.value((int) Math.round(pct * 100) + "%")));
            if (elapsed >= holdMs) {
                braceChannels.remove(playerId);
                if (retrieve) {
                    tryRetrieveBrace(player, gate);
                } else {
                    completeBraceInstall(player, gate, hand);
                }
            }
        }
    }

    /** Rising creak + wood chips while holding brace install/retrieve. */
    private void playBraceChannelFx(Player player, DeployedGate gate, boolean retrieve, double pct) {
        if (gate == null) {
            return;
        }
        Location at = portalCenter(gate);
        World world = at.getWorld();
        if (world == null) {
            return;
        }
        // ~5 Hz particle, ~2.5 Hz click — keyed off server tick via hintTick.
        if (hintTick % 4 == 0) {
            Material chip = retrieve ? Material.IRON_BARS : Material.OAK_PLANKS;
            world.spawnParticle(Particle.BLOCK, at, 6,
                    gate.width * 0.18, 0.12, 0.12, 0.02, chip.createBlockData());
            if (pct > 0.55) {
                world.spawnParticle(Particle.CRIT, at, 3, gate.width * 0.12, 0.08, 0.08, 0.01);
            }
        }
        if (hintTick % 8 == 0) {
            float pitch = (float) (0.7 + pct * 0.85);
            Sound sound = retrieve ? Sound.BLOCK_CHAIN_STEP : Sound.BLOCK_WOOD_HIT;
            world.playSound(at, sound, SoundCategory.BLOCKS, 0.35f, pitch);
            if (player != null) {
                player.playSound(player.getLocation(), sound, SoundCategory.PLAYERS, 0.25f, pitch);
            }
        }
    }

    private void completeBraceInstall(Player player, DeployedGate gate, ItemStack hand) {
        Optional<String> deny = braceInstallDenyReason(player, gate);
        if (deny.isPresent()) {
            SiegeFeedback.denyMessage(player, deny.get());
            return;
        }
        long braceHp = Math.max(1L, Math.round(gate.maxHp * siegeService.getConfig().getCastleGateBraceHpPercent()));
        gate.braceHp = braceHp;
        if (siegeService.getConfig().isCastleGateBraceConsumeOnApply()) {
            consumeOne(player, hand);
        }
        ensureBraceDisplay(gate);
        Location at = portalCenter(gate);
        World world = at.getWorld();
        if (world != null) {
            world.playSound(at, Sound.BLOCK_ANVIL_USE, SoundCategory.BLOCKS, 1.0f, 1.05f);
            world.playSound(at, Sound.BLOCK_WOODEN_DOOR_CLOSE, SoundCategory.BLOCKS, 0.85f, 0.75f);
            world.spawnParticle(Particle.BLOCK, at, 40, gate.width * 0.28, 0.22, 0.16,
                    Material.OAK_PLANKS.createBlockData());
            world.spawnParticle(Particle.CRIT, at, 18, gate.width * 0.2, 0.15, 0.12, 0.02);
            world.spawnParticle(Particle.CLOUD, at, 8, gate.width * 0.15, 0.1, 0.1, 0.01);
        }
        if (player != null) {
            player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, SoundCategory.PLAYERS, 0.7f, 1.2f);
        }
        showHpHologram(gate, gate.outward.getOppositeFace());
        persistGate(gate);
        flushPersist();
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.label("Gate Brace"),
                SiegeFeedback.plain(" installed · ", SiegeFeedback.SUCCESS),
                SiegeFeedback.value(String.valueOf(braceHp)),
                SiegeFeedback.plain(" HP", SiegeFeedback.SUCCESS)));
    }

    private static void consumeOne(Player player, ItemStack hand) {
        if (hand == null || hand.getType().isAir()) {
            return;
        }
        int amount = hand.getAmount();
        if (amount <= 1) {
            player.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(amount - 1);
        }
    }

    private void playBraceBreak(DeployedGate gate) {
        removeBraceDisplay(gate);
        gate.braceBrokenUntilMs = System.currentTimeMillis()
                + siegeService.getConfig().getCastleGateBraceBreakCooldownMillis();
        showBraceCooldownHolograms(gate);
        Location at = portalCenter(gate);
        World world = at.getWorld();
        if (world == null) {
            return;
        }
        world.playSound(at, Sound.ENTITY_ITEM_BREAK, SoundCategory.BLOCKS, 1.0f, 0.7f);
        world.spawnParticle(Particle.BLOCK, at, 36, gate.width * 0.28, gate.height * 0.28, 0.18,
                Material.IRON_BARS.createBlockData());
        for (Player nearby : world.getPlayers()) {
            if (nearby.getLocation().distanceSquared(at) <= 48 * 48) {
                SiegeFeedback.warn(nearby, SiegeFeedback.line(SiegeFeedback.WARN,
                        SiegeFeedback.label("Gate Brace"),
                        SiegeFeedback.plain(" shattered!", SiegeFeedback.WARN)));
            }
        }
    }

    private void ensureBraceDisplay(DeployedGate gate) {
        if (gate == null || gate.braceHp <= 0L || gate.breached || gate.open || gate.animating) {
            removeBraceDisplay(gate);
            return;
        }
        World world = Bukkit.getWorld(gate.worldId);
        if (world == null) {
            return;
        }
        Location at = braceDisplayLocation(gate);
        ItemStack visual = createBraceVisualItem(gate.width);
        if (gate.braceDisplay != null && gate.braceDisplay.isValid()) {
            gate.braceDisplay.teleport(at);
            gate.braceDisplay.setItemStack(visual);
            gate.braceDisplay.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
        } else {
            gate.braceDisplay = world.spawn(at, ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.setBillboard(Display.Billboard.FIXED);
                // Match gate leaves — FIXED applies extra item display offsets.
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setItemStack(visual);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setShadowRadius(0f);
                d.setShadowStrength(0f);
                d.setViewRange(64f);
                d.setTeleportDuration(0);
                d.setInterpolationDuration(0);
                d.getPersistentDataContainer().set(gateKeyPdc, PersistentDataType.STRING, gate.key);
            });
        }
        applyBracePose(gate);
        syncBraceHitbox(gate);
    }

    /** Per-width wood brace model (CMD 5500+(W-3)); unit mesh scaled by door width. */
    private ItemStack createBraceVisualItem(int width) {
        int w = Math.max(MODEL_MIN_WIDTH, Math.min(MODEL_MAX_WIDTH, width));
        return paperCmd(CMD_BRACE_WIDTH_BASE + (w - MODEL_MIN_WIDTH));
    }

    private void applyBracePose(DeployedGate gate) {
        if (gate.braceDisplay == null || !gate.braceDisplay.isValid()) {
            return;
        }
        gate.braceDisplay.setTransformation(braceTransformation(gate));
    }

    /** Shared by placed brace + placement ghost preview. */
    private Transformation braceTransformation(DeployedGate gate) {
        // ItemDisplay origin is the item CENTER (unlike BlockDisplay corner).
        float sx = Math.max(1f, gate.width * 0.96f);
        float sy = 1.0f;
        float sz = 1.0f;
        Quaternionf rot = leafFacing(gate.outward);
        // local +Z = outside → negative Z is inside face of the door plane.
        float inside = (float) (DOOR_HALF_THICK + 0.12);
        Vector3f offset = new Vector3f(0f, 0f, -inside);
        rot.transform(offset);
        return new Transformation(offset, rot, new Vector3f(sx, sy, sz), new Quaternionf());
    }

    private Location braceDisplayLocation(DeployedGate gate) {
        // Portal mid-plane; ItemDisplay centers the model on this point.
        Location at = portalCenter(gate);
        at.setYaw(0f);
        at.setPitch(0f);
        return at;
    }

    /**
     * Ghost preview while holding Gate Brace and looking at a closed gate portal.
     * Empty when no gate aimed, or when a brace is already installed (real display shows).
     */
    public BracePlantPreview buildBracePreview(Player player) {
        Optional<DeployedGate> gateOpt = findGateLookedAt(player, 6.0);
        if (gateOpt.isEmpty()) {
            return BracePlantPreview.none();
        }
        DeployedGate gate = gateOpt.get();
        if (gate.braceHp > 0L) {
            return BracePlantPreview.none();
        }
        Optional<String> deny = braceInstallDenyReason(player, gate);
        return new BracePlantPreview(
                deny.isEmpty(),
                deny.orElse(null),
                braceDisplayLocation(gate),
                braceTransformation(gate),
                createBraceVisualItem(gate.width),
                gate.key,
                gate.minX,
                gate.minY,
                gate.minZ,
                gate.width
        );
    }

    private void removeBraceDisplay(DeployedGate gate) {
        if (gate == null) {
            return;
        }
        if (gate.braceDisplay != null && gate.braceDisplay.isValid()) {
            gate.braceDisplay.remove();
        }
        gate.braceDisplay = null;
        // Restore tiny F-target hitbox after brace is gone.
        if (!gate.breached) {
            setHitboxBlocking(gate, !gate.open);
        }
    }

    /**
     * While braced, grow the Interaction to the portal so empty-hand hold-RMB
     * keeps sending interact pulses (needed for retrieve channel).
     */
    private void syncBraceHitbox(DeployedGate gate) {
        if (gate == null || gate.hitbox == null || !gate.hitbox.isValid()) {
            return;
        }
        if (gate.braceHp <= 0L || gate.breached || gate.open || gate.animating) {
            setHitboxBlocking(gate, !gate.open && !gate.breached);
            return;
        }
        float width = Math.max(1.4f, gate.width * 0.92f);
        float height = Math.max(1.2f, (float) (gate.height * 0.9));
        gate.hitbox.setInteractionWidth(width);
        gate.hitbox.setInteractionHeight(height);
        gate.hitbox.setResponsive(true);
        Location at = portalCenter(gate);
        // Prefer bailey side so defenders can aim the brace easily.
        at.add(gate.outward.getOppositeFace().getDirection().normalize().multiply(0.2));
        at.subtract(0, Math.min(0.55, gate.height * 0.12), 0);
        at.setYaw(0f);
        at.setPitch(0f);
        gate.hitbox.teleport(at);
    }

    private void syncBraceVisual(DeployedGate gate) {
        if (gate == null) {
            return;
        }
        if (gate.braceHp > 0L && !gate.breached && !gate.open && !gate.animating) {
            ensureBraceDisplay(gate);
        } else {
            removeBraceDisplay(gate);
        }
    }

    /** F (swap offhand) while looking at the door plane toggles open/close. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onSwapToggle(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (trySwapToggleFromPacket(player)) {
            event.setCancelled(true);
        }
    }

    /**
     * Packet / Bukkit F press: toggle gate if looked at and F is not owned by ram/catapult.
     * @return true if this press was consumed (gate looked at, even if toggle denied).
     */
    public boolean trySwapToggleFromPacket(Player player) {
        if (player == null) {
            return false;
        }
        // Ram (in range) / planted catapult own F — do not open the gate on top of them.
        if (siegeFOccupied(player)) {
            return false;
        }
        Optional<DeployedGate> gateOpt = findGateLookedAt(player, 6.0);
        if (gateOpt.isEmpty()) {
            return false;
        }
        tryToggle(player, gateOpt.get());
        return true;
    }

    /**
     * True when another siege tool should eat F instead of the gate.
     * Large ram only while in operate range / winding; catapult while planted.
     */
    private boolean siegeFOccupied(Player player) {
        if (player == null || plugin.getSiegeListener() == null) {
            return false;
        }
        var ram = plugin.getSiegeListener().getLargeBatteringRamService();
        if (ram != null && ram.claimsSwapHands(player)) {
            return true;
        }
        var catapult = plugin.getSiegeListener().getCatapultService();
        return catapult != null && catapult.hasActive(player.getUniqueId());
    }

    private void hintPressF(Player player) {
        Optional<DeployedGate> looked = findGateLookedAt(player, 6.0);
        if (looked.isPresent() && looked.get().breached) {
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.plain("Gate is broken — repair it to close.")));
            return;
        }
        SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                SiegeFeedback.plain("Press "),
                SiegeFeedback.action("F"),
                SiegeFeedback.plain(" to open/close")));
    }

    private void tryToggle(Player player, DeployedGate gate) {
        if (player == null || gate == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = toggleCooldownMs.get(player.getUniqueId());
        if (last != null && now - last < 350L) {
            return;
        }
        if (!canToggleGate(player, gate)) {
            return;
        }
        toggleCooldownMs.put(player.getUniqueId(), now);
        toggle(gate, player);
    }

    /**
     * Packet / external F path: toggle if looking at a gate.
     * @return true when a gate was aimed (event should cancel hand-swap).
     */
    public boolean tryToggleLookedAt(Player player) {
        if (siegeFOccupied(player)) {
            return false;
        }
        Optional<DeployedGate> gateOpt = findGateLookedAt(player, 6.0);
        if (gateOpt.isEmpty()) {
            return false;
        }
        tryToggle(player, gateOpt.get());
        return true;
    }

    /** Eye-ray hits a closed gate portal (for ram / tool plant). */
    public Optional<DeployedGate> findClosedGateLookedAt(Player player, double reach) {
        Optional<DeployedGate> gate = findGateLookedAt(player, reach);
        if (gate.isEmpty() || gate.get().open || gate.get().animating || gate.get().breached) {
            return Optional.empty();
        }
        return gate;
    }

    /** Eye-ray hits the gate portal rectangle (works open or closed). */
    public Optional<DeployedGate> findGateLookedAt(Player player, double reach) {
        if (player == null || byKey.isEmpty()) {
            return Optional.empty();
        }
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        UUID worldId = eye.getWorld().getUID();
        DeployedGate best = null;
        double bestT = Double.MAX_VALUE;
        for (DeployedGate gate : byKey.values()) {
            if (!gate.worldId.equals(worldId)) {
                continue;
            }
            double t = rayHitPortalT(gate, eye, dir, reach);
            if (t >= 0 && t < bestT) {
                bestT = t;
                best = gate;
            }
        }
        return Optional.ofNullable(best);
    }

    /** @return distance along ray, or -1 if no hit within reach */
    private double rayHitPortalT(DeployedGate gate, Location eye, Vector dir, double reach) {
        // Thin slab on the door plane; slightly deeper when open so swung leaves stay aimable.
        double depth = gate.open || gate.animating ? 0.85 : 0.32;
        double halfW = gate.width * 0.5 + 0.05;
        double halfH = gate.height * 0.5 + 0.05;
        Location center = portalCenter(gate);
        Vector out = gate.outward.getDirection();
        Vector along = gate.axisEastWest
                ? new Vector(1, 0, 0)
                : new Vector(0, 0, 1);
        double step = 0.12;
        for (double t = 0.1; t <= reach; t += step) {
            double x = eye.getX() + dir.getX() * t;
            double y = eye.getY() + dir.getY() * t;
            double z = eye.getZ() + dir.getZ() * t;
            Vector rel = new Vector(x - center.getX(), y - center.getY(), z - center.getZ());
            double alongD = Math.abs(rel.dot(along));
            double outD = Math.abs(rel.dot(out));
            double upD = Math.abs(rel.getY());
            if (alongD <= halfW && upD <= halfH && outD <= depth) {
                return t;
            }
        }
        return -1;
    }

    private DeployedGate resolveInteractGate(Entity clicked) {
        if (clicked instanceof Interaction interaction) {
            DeployedGate gate = byHitbox.get(interaction.getUniqueId());
            if (gate != null) {
                return gate;
            }
            // Pre-restart hitbox still has PDC key but a new UUID — re-link.
            String key = interaction.getPersistentDataContainer()
                    .get(gateKeyPdc, PersistentDataType.STRING);
            if (key != null) {
                gate = byKey.get(key);
                if (gate != null) {
                    byHitbox.put(interaction.getUniqueId(), gate);
                    return gate;
                }
            }
            return null;
        }
        if (clicked instanceof ItemDisplay display) {
            for (DeployedGate gate : byKey.values()) {
                if ((gate.left != null && gate.left.getUniqueId().equals(display.getUniqueId()))
                        || (gate.right != null && gate.right.getUniqueId().equals(display.getUniqueId()))
                        || (gate.braceDisplay != null && gate.braceDisplay.getUniqueId().equals(display.getUniqueId()))) {
                    return gate;
                }
            }
            String key = display.getPersistentDataContainer()
                    .get(gateKeyPdc, PersistentDataType.STRING);
            return key != null ? byKey.get(key) : null;
        }
        return null;
    }

    private boolean canToggleGate(Player player, DeployedGate gate) {
        if (!mayToggleGate(player, gate)) {
            Optional<SiegeCore> claimOpt = siegeService.findClaimAt(gate.anchorBlock());
            if (claimOpt.isEmpty()) {
                if (siegeService.getConfig().isCastleGateRequireClaim()) {
                    SiegeFeedback.denyMessage(player, "This castle gate has no claim.");
                }
                return false;
            }
            if (!siegeService.isMember(claimOpt.get(), player.getUniqueId())
                    && siegeService.areAccessControlsLocked(claimOpt.get())) {
                SiegeFeedback.denyMessage(player, "The castle gate is sealed.");
            }
            return false;
        }
        return true;
    }

    /** Membership / claim check without action-bar spam. */
    private boolean mayToggleGate(Player player, DeployedGate gate) {
        if (player == null || gate == null) {
            return false;
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(gate.anchorBlock());
        if (claimOpt.isEmpty()) {
            return !siegeService.getConfig().isCastleGateRequireClaim();
        }
        return siegeService.isMember(claimOpt.get(), player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRedstone(BlockRedstoneEvent event) {
        Block block = event.getBlock();
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (DeployedGate gate : byKey.values()) {
                if (!gate.worldId.equals(block.getWorld().getUID())) {
                    continue;
                }
                if (Math.abs(gate.minX - block.getX()) > 10
                        || Math.abs(gate.minZ - block.getZ()) > 10) {
                    continue;
                }
                boolean powered = isPortalPowered(gate);
                if (gate.braceHp > 0L) {
                    continue;
                }
                if (powered && !gate.open && !gate.animating && !gate.breached) {
                    beginOpen(gate);
                } else if (!powered && gate.open && !gate.animating && !gate.breached) {
                    beginClose(gate);
                }
            }
        });
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        Chunk chunk = event.getChunk();
        // Only restore known persisted gates in this chunk — never air-scan the chunk.
        Bukkit.getScheduler().runTaskLater(plugin, () -> restorePersistedInChunk(chunk), 10L);
    }

    // --- core logic ---

    private void spawnGate(Portal portal, SiegeCore claim, UUID ownerId) {
        spawnGate(portal, claim, ownerId, null, 0L);
    }

    /**
     * @param storedHp from retrieved item (null = full / yml persist); clamped to computed max
     * @param itemBraceBrokenUntilMs brace CD from item (merged with persisted)
     */
    private void spawnGate(
            Portal portal,
            SiegeCore claim,
            UUID ownerId,
            Long storedHp,
            long itemBraceBrokenUntilMs
    ) {
        boolean offline = claim != null && siegeService.usesOfflineDefense(claim);
        long maxHp = computeMaxHp(portal, claim, offline);
        PersistedGate p = persisted.get(portal.key());
        long hp;
        if (storedHp != null) {
            hp = Math.max(1L, Math.min(storedHp, maxHp));
        } else if (p != null) {
            hp = Math.min(Math.max(1L, p.hp), maxHp);
        } else {
            hp = maxHp;
        }
        boolean open = p != null && p.open;
        UUID owner = ownerId != null ? ownerId : (p != null ? p.ownerId : null);

        World world = portal.world;
        // Chunk may still hold leftover displays/hitboxes from before restart.
        despawnOrphans(portal, null);

        Location center = portalCenter(portal);
        ItemDisplay left = spawnLeaf(world, hingeLocation(portal, true), portal, true);
        ItemDisplay right = spawnLeaf(world, hingeLocation(portal, false), portal, false);
        Location hitAt = center.clone().subtract(0, Math.min(0.6, portal.height * 0.15), 0);
        Interaction hitbox = world.spawn(hitAt, Interaction.class, i -> {
            i.setInteractionWidth(HITBOX_WIDTH);
            i.setInteractionHeight(hitboxHeight(portal.height));
            i.setResponsive(true);
            i.getPersistentDataContainer().set(gateKeyPdc, PersistentDataType.STRING, portal.key());
        });

        DeployedGate gate = new DeployedGate(portal.key(), portal.world.getUID(),
                portal.minX, portal.minY, portal.minZ, portal.width, portal.clearHeight,
                portal.height, portal.axisEastWest, portal.outward, portal.sizeScale,
                left, right, hitbox, maxHp, hp, open);
        gate.ownerId = owner;
        gate.openSign = 1f;
        if (p != null) {
            gate.braceHp = Math.max(0L, p.braceHp);
            gate.braceBrokenUntilMs = Math.max(0L, p.braceBrokenUntilMs);
        }
        if (itemBraceBrokenUntilMs > gate.braceBrokenUntilMs) {
            gate.braceBrokenUntilMs = itemBraceBrokenUntilMs;
        }
        // Item plant into a new opening: no world brace left on the item.
        if (storedHp != null) {
            gate.braceHp = 0L;
            gate.open = false;
            open = false;
        }
        if (p != null && p.breached && storedHp == null) {
            gate.breached = true;
            gate.hp = 0;
            gate.braceHp = 0;
            gate.open = true;
            open = true;
            breached.add(gate.key);
        }
        applyLeafPose(gate, open ? OPEN_ANGLE_RAD : 0f, 0);
        setHitboxBlocking(gate, !open);
        byKey.put(gate.key, gate);
        byHitbox.put(hitbox.getUniqueId(), gate);
        if (gate.breached) {
            showBreachedHologram(gate);
        } else {
            syncBraceVisual(gate);
            if (gate.braceBrokenUntilMs > System.currentTimeMillis()) {
                showBraceCooldownHolograms(gate);
            }
        }
        persistGate(gate);
        markPersistDirty();
    }

    /**
     * HP depleted: swing open into the bailey and stay open until repaired.
     * Leaves remain; closing is locked while {@code breached}.
     */
    private void breachGate(DeployedGate gate) {
        gate.breached = true;
        gate.hp = 0;
        gate.braceHp = 0;
        removeBraceDisplay(gate);
        breached.add(gate.key);
        Location at = portalCenter(gate);
        World world = at.getWorld();
        if (world != null) {
            world.playSound(at, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, SoundCategory.BLOCKS, 1.1f, 0.7f);
            world.spawnParticle(Particle.BLOCK, at, 40, gate.width * 0.3, gate.height * 0.3, 0.2,
                    Material.OAK_PLANKS.createBlockData());
        }
        // Force open inward (into bailey = openSign +1).
        gate.openSign = 1f;
        if (!gate.open || gate.animating || gate.angle < OPEN_ANGLE_RAD * 0.9f) {
            gate.animating = true;
            gate.opening = true;
            gate.animTick = 0;
            gate.animFrom = gate.angle;
            gate.animTo = OPEN_ANGLE_RAD + (float) Math.toRadians(
                    siegeService.getConfig().getCastleGateOpenOvershootDegrees());
            gate.settlePhase = false;
            setHitboxBlocking(gate, false);
            playCreak(gate);
        } else {
            gate.open = true;
            gate.animating = false;
            gate.angle = OPEN_ANGLE_RAD;
            applyLeafPose(gate, OPEN_ANGLE_RAD, 2);
            setHitboxBlocking(gate, false);
        }
        showBreachedHologram(gate);
        persistGate(gate);
        flushPersist();
    }

    private void toggle(DeployedGate gate, Player player) {
        if (gate.animating) {
            return;
        }
        if (gate.braceHp > 0L) {
            if (player != null) {
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY,
                        SiegeFeedback.plain("Remove the ", SiegeFeedback.DENY),
                        SiegeFeedback.label("Gate Brace"),
                        SiegeFeedback.plain(" before opening.", SiegeFeedback.DENY)));
            }
            return;
        }
        if (gate.breached) {
            SiegeFeedback.denyMessage(player, "Gate is broken — repair it before closing.");
            return;
        }
        if (gate.open) {
            beginClose(gate);
        } else {
            beginOpen(gate, player);
        }
    }

    private void beginOpen(DeployedGate gate) {
        beginOpen(gate, null);
    }

    private void beginOpen(DeployedGate gate, Player player) {
        if (gate.braceHp > 0L) {
            return;
        }
        if (gate.breached) {
            gate.openSign = 1f;
        } else {
            gate.openSign = resolveOpenSign(gate, player);
        }
        gate.animating = true;
        gate.opening = true;
        gate.animTick = 0;
        gate.animFrom = gate.angle;
        gate.animTo = OPEN_ANGLE_RAD + (float) Math.toRadians(
                siegeService.getConfig().getCastleGateOpenOvershootDegrees());
        gate.settlePhase = false;
        setHitboxBlocking(gate, false);
        syncBraceVisual(gate);
        playCreak(gate);
    }

    /**
     * +1 = swing meeting edges toward −outward (into bailey);
     * −1 = swing toward +outward. Away from the opener when a player is present.
     */
    private float resolveOpenSign(DeployedGate gate, Player player) {
        if (player != null && player.getWorld() != null
                && player.getWorld().getUID().equals(gate.worldId)) {
            Location center = portalCenter(gate);
            Vector toPlayer = player.getEyeLocation().toVector().subtract(center.toVector());
            Vector out = gate.outward.getDirection();
            // Player on outside (same side as outward) → open inward (+1)
            return toPlayer.dot(out) > 0 ? 1f : -1f;
        }
        if (gate.openSign != 0f) {
            return gate.openSign > 0 ? 1f : -1f;
        }
        return 1f;
    }

    private void beginClose(DeployedGate gate) {
        if (gate.breached) {
            return;
        }
        gate.animating = true;
        gate.opening = false;
        gate.animTick = 0;
        gate.animFrom = gate.angle;
        gate.animTo = -(float) Math.toRadians(
                siegeService.getConfig().getCastleGateOpenOvershootDegrees());
        gate.settlePhase = false;
        pushPlayersOut(gate);
        setHitboxBlocking(gate, true);
        syncBraceVisual(gate);
        playCreak(gate);
    }

    private void tick() {
        tickBraceChannels();
        if (persistDirty) {
            persistCooldownTicks++;
            if (persistCooldownTicks >= 40) {
                flushPersist();
            }
        }
        if (byKey.isEmpty()) {
            return;
        }
        for (DeployedGate gate : List.copyOf(byKey.values())) {
            if (gate.animating) {
                tickAnim(gate);
            }
            if (gate.shakeTicks > 0) {
                tickShake(gate);
            }
            if (gate.holo != null
                    || gate.holoInside != null
                    || gate.breached
                    || gate.braceBrokenUntilMs > System.currentTimeMillis()) {
                tickHolo(gate);
            }
        }
        blockProjectiles();
        hintTick++;
        if (hintTick >= HINT_PERIOD_TICKS) {
            hintTick = 0;
            tickOpenCloseHints();
        }
    }

    /** Action bar: Press F to open/close when looking at a nearby usable gate. */
    private void tickOpenCloseHints() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
                continue;
            }
            if (braceChannels.containsKey(player.getUniqueId())) {
                continue;
            }
            if (siegeFOccupied(player)) {
                continue;
            }
            Optional<DeployedGate> gateOpt = findGateLookedAt(player, HINT_LOOK_REACH);
            if (gateOpt.isEmpty()) {
                continue;
            }
            DeployedGate gate = gateOpt.get();
            if (!mayToggleGate(player, gate)) {
                continue;
            }
            if (gate.braceHp > 0L) {
                SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                        SiegeFeedback.label("Braced"),
                        SiegeFeedback.plain(" — sneak+hold RMB 4s to retrieve")));
                continue;
            }
            if (gate.breached) {
                SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                        SiegeFeedback.plain("Gate is broken — repair it to close.")));
                continue;
            }
            if (gate.animating) {
                continue;
            }
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.plain("Press "),
                    SiegeFeedback.action("F"),
                    SiegeFeedback.plain(gate.open ? " to close" : " to open")));
        }
    }

    /**
     * Closed gates sit in air (ItemDisplays), so vanilla projectiles would pass
     * through. Sweep each projectile's last-tick segment against the door plane.
     */
    private void blockProjectiles() {
        for (DeployedGate gate : byKey.values()) {
            if (!blocksProjectiles(gate)) {
                continue;
            }
            Location center = portalCenter(gate);
            World world = center.getWorld();
            if (world == null) {
                continue;
            }
            double r = Math.max(gate.width, gate.height) + 3.0;
            for (Entity entity : world.getNearbyEntities(center, r, r, r)) {
                if (!(entity instanceof Projectile projectile) || !projectile.isValid()) {
                    continue;
                }
                tryBlockProjectile(gate, projectile);
            }
        }
    }

    /** True unless the gate is fully open (blocks while closed or animating). */
    private static boolean blocksProjectiles(DeployedGate gate) {
        return gate != null && !gate.breached && (!gate.open || gate.animating);
    }

    private boolean tryBlockProjectile(DeployedGate gate, Projectile projectile) {
        Location to = projectile.getLocation();
        Vector vel = projectile.getVelocity();
        double speed = vel.length();
        Location from;
        Location ahead;
        if (speed < 1e-4) {
            from = to;
            ahead = to;
        } else {
            // Cover last tick and a bit ahead so fast arrows cannot tunnel.
            from = to.clone().subtract(vel);
            ahead = to.clone().add(vel.clone().normalize().multiply(Math.min(1.5, speed * 0.35)));
        }
        boolean hit = segmentCrossesPlane(gate, from, ahead)
                || segmentCrossesPlane(gate, from, to)
                || containsPlane(gate, to);
        if (!hit) {
            return false;
        }
        // Boomsticks stick + fuse — never absorb/delete them.
        if (isBoomstickProjectile(projectile)) {
            if (boomstickService != null) {
                boomstickService.tryStickProjectileToGate(projectile, gate);
            }
            return true;
        }
        // Catapult explosives detonate on the gate (damageGate + wall splash).
        if (isCatapultShot(projectile)) {
            if (catapultExplosiveService != null && projectile instanceof Snowball ball) {
                catapultExplosiveService.detonateOnGate(ball, gate);
            } else {
                absorbProjectile(gate, projectile, to);
            }
            return true;
        }
        absorbProjectile(gate, projectile, to);
        return true;
    }

    private boolean isBoomstickProjectile(Projectile projectile) {
        if (boomstickService != null && boomstickService.isBoomstickEntity(projectile)) {
            return true;
        }
        return SiegeBoomstickService.isBoomstickProjectile(projectile);
    }

    private static boolean isCatapultShot(Projectile projectile) {
        if (projectile == null) {
            return false;
        }
        String kind = projectile.getPersistentDataContainer().get(
                SiegeItems.Keys.SIEGE_ITEM_KIND, PersistentDataType.STRING);
        return SiegeCatapultExplosiveService.CATAPULT_SHOT_TAG.equals(kind)
                || "catapult_shot".equals(kind);
    }

    private void absorbProjectile(DeployedGate gate, Projectile projectile, Location at) {
        // Hard rule: gates must never delete boomsticks.
        if (isBoomstickProjectile(projectile)) {
            if (boomstickService != null) {
                boomstickService.tryStickProjectileToGate(projectile, gate);
            }
            return;
        }
        if (isCatapultShot(projectile)) {
            if (catapultExplosiveService != null && projectile instanceof Snowball ball) {
                catapultExplosiveService.detonateOnGate(ball, gate);
            }
            return;
        }
        World world = at.getWorld();
        if (world != null) {
            world.playSound(at, Sound.BLOCK_WOOD_HIT, SoundCategory.BLOCKS, 0.7f, 0.85f);
            world.spawnParticle(Particle.BLOCK, at, 8, 0.12, 0.12, 0.12, 0.02,
                    Material.OAK_PLANKS.createBlockData());
        }
        shakeLeaves(gate);
        if (projectile.isValid()) {
            projectile.remove();
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onProjectileHitGate(ProjectileHitEvent event) {
        Entity hit = event.getHitEntity();
        if (!(hit instanceof Interaction interaction)) {
            return;
        }
        DeployedGate gate = byHitbox.get(interaction.getUniqueId());
        if (gate == null) {
            String key = interaction.getPersistentDataContainer()
                    .get(gateKeyPdc, PersistentDataType.STRING);
            if (key != null) {
                gate = byKey.get(key);
            }
        }
        if (gate == null || !blocksProjectiles(gate)) {
            return;
        }
        Projectile projectile = event.getEntity();
        if (isBoomstickProjectile(projectile)) {
            if (boomstickService != null) {
                boomstickService.tryStickProjectileToGate(projectile, gate);
            }
            return;
        }
        if (isCatapultShot(projectile)) {
            if (catapultExplosiveService != null && projectile instanceof Snowball ball) {
                event.setCancelled(true);
                catapultExplosiveService.detonateOnGate(ball, gate);
            }
            return;
        }
        absorbProjectile(gate, projectile, projectile.getLocation());
    }

    private void tickAnim(DeployedGate gate) {
        if (!gate.animating) {
            return;
        }
        int swing = siegeService.getConfig().getCastleGateOpenTicks();
        int settle = siegeService.getConfig().getCastleGateOpenSettleTicks();
        gate.animTick++;
        if (!gate.settlePhase) {
            float t = Math.min(1f, gate.animTick / (float) Math.max(1, swing));
            float eased = easeOutCubic(t);
            gate.angle = lerp(gate.animFrom, gate.animTo, eased);
            applyLeafPose(gate, gate.angle, 1);
            if (gate.animTick >= swing) {
                gate.settlePhase = true;
                gate.animTick = 0;
                gate.animFrom = gate.angle;
                gate.animTo = gate.opening ? OPEN_ANGLE_RAD : 0f;
            }
            return;
        }
        float t = Math.min(1f, gate.animTick / (float) Math.max(1, settle));
        gate.angle = lerp(gate.animFrom, gate.animTo, easeOutCubic(t));
        applyLeafPose(gate, gate.angle, 1);
        if (gate.animTick >= settle) {
            gate.animating = false;
            gate.open = gate.opening;
            gate.angle = gate.open ? OPEN_ANGLE_RAD : 0f;
            applyLeafPose(gate, gate.angle, 2);
            setHitboxBlocking(gate, !gate.open);
            syncBraceVisual(gate);
            playSlam(gate);
            if (!gate.open) {
                pushPlayersOut(gate);
            }
            persistGate(gate);
            markPersistDirty();
        }
    }

    private void shakeLeaves(DeployedGate gate) {
        gate.shakeTicks = SHAKE_TICKS;
        Location at = portalCenter(gate);
        World world = at.getWorld();
        if (world != null) {
            world.playSound(at, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, SoundCategory.BLOCKS, 0.7f, 0.55f);
        }
    }

    private void tickHolo(DeployedGate gate) {
        if (gate.holo != null && !gate.holo.isValid()) {
            gate.holo = null;
        }
        if (gate.holoInside != null && !gate.holoInside.isValid()) {
            gate.holoInside = null;
        }
        if (gate.breached) {
            clearHoloInside(gate);
            if (gate.holo == null) {
                showBreachedHologram(gate);
            }
            return;
        }
        long now = System.currentTimeMillis();
        if (gate.braceBrokenUntilMs > now) {
            showBraceCooldownHolograms(gate);
            return;
        }
        if (gate.braceBrokenUntilMs > 0L) {
            gate.braceBrokenUntilMs = 0L;
            clearBraceCooldownHolograms(gate);
        }
        if (gate.holo == null) {
            return;
        }
        if (now > gate.holoUntilMs) {
            gate.holo.remove();
            gate.holo = null;
        }
    }

    /** Inside-only countdown while brace re-install is locked. */
    private void showBraceCooldownHolograms(DeployedGate gate) {
        if (gate == null || gate.breached) {
            return;
        }
        long now = System.currentTimeMillis();
        if (gate.braceBrokenUntilMs <= now) {
            clearBraceCooldownHolograms(gate);
            return;
        }
        long leftSec = (gate.braceBrokenUntilMs - now + 999L) / 1000L;
        Component label = Component.text()
                .append(Component.text("Brace CD", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(" · ", NamedTextColor.DARK_GRAY))
                .append(Component.text(leftSec + "s", NamedTextColor.YELLOW, TextDecoration.BOLD))
                .build();
        int digits = 12 + String.valueOf(leftSec).length();
        float scale = holoScale(gate, digits);
        // Defenders only — clear any outside HP/CD label.
        if (gate.holo != null && gate.holo.isValid()) {
            gate.holo.remove();
        }
        gate.holo = null;
        upsertHolo(gate, true, gate.outward.getOppositeFace(), label, scale);
        gate.holoUntilMs = gate.braceBrokenUntilMs;
    }

    private void clearBraceCooldownHolograms(DeployedGate gate) {
        if (gate == null) {
            return;
        }
        if (gate.holo != null && gate.holo.isValid()) {
            gate.holo.remove();
        }
        gate.holo = null;
        clearHoloInside(gate);
        gate.holoUntilMs = 0L;
    }

    private void clearHoloInside(DeployedGate gate) {
        if (gate == null) {
            return;
        }
        if (gate.holoInside != null && gate.holoInside.isValid()) {
            gate.holoInside.remove();
        }
        gate.holoInside = null;
    }

    private void upsertHolo(
            DeployedGate gate,
            boolean inside,
            BlockFace face,
            Component label,
            float scale
    ) {
        Location loc = holoLocation(gate, face);
        TextDisplay existing = inside ? gate.holoInside : gate.holo;
        if (existing != null && existing.isValid()) {
            existing.teleport(loc);
            existing.text(label);
            existing.setBillboard(Display.Billboard.FIXED);
            applyHoloTransform(existing, scale);
            return;
        }
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        TextDisplay spawned = world.spawn(loc, TextDisplay.class, d -> {
            d.setBillboard(Display.Billboard.FIXED);
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setSeeThrough(true);
            d.setShadowed(true);
            d.text(label);
            applyHoloTransform(d, scale);
        });
        if (inside) {
            gate.holoInside = spawned;
        } else {
            gate.holo = spawned;
        }
    }

    private void tickShake(DeployedGate gate) {
        if (gate.shakeTicks <= 0) {
            return;
        }
        gate.shakeTicks--;
        float mag = 0.11f * gate.shakeTicks / (float) SHAKE_TICKS;
        applyLeafPose(gate, gate.angle, 1, mag);
        if (gate.shakeTicks <= 0) {
            applyLeafPose(gate, gate.angle, 2, 0f);
        }
    }

    /** Permanent hologram while the gate is breached (until repaired). */
    private void showBreachedHologram(DeployedGate gate) {
        if (gate == null) {
            return;
        }
        clearHoloInside(gate);
        Location loc = holoLocation(gate, gate.outward);
        Component label = Component.text("BREACHED", NamedTextColor.RED, TextDecoration.BOLD);
        float scale = holoScale(gate, 8);
        if (gate.holo != null && gate.holo.isValid()) {
            gate.holo.teleport(loc);
            gate.holo.text(label);
            gate.holo.setBillboard(Display.Billboard.FIXED);
            applyHoloTransform(gate.holo, scale);
        } else {
            World world = loc.getWorld();
            if (world == null) {
                return;
            }
            gate.holo = world.spawn(loc, TextDisplay.class, d -> {
                d.setBillboard(Display.Billboard.FIXED);
                d.setAlignment(TextDisplay.TextAlignment.CENTER);
                d.setSeeThrough(true);
                d.setShadowed(true);
                d.text(label);
                applyHoloTransform(d, scale);
            });
        }
        gate.holoUntilMs = Long.MAX_VALUE;
    }

    private void showHpHologram(DeployedGate gate, BlockFace fromFace) {
        if (gate != null && gate.breached) {
            showBreachedHologram(gate);
            return;
        }
        // Brace re-install lock: keep CD labels on both faces (don't overwrite with HP flash).
        if (gate != null && gate.braceBrokenUntilMs > System.currentTimeMillis()) {
            showBraceCooldownHolograms(gate);
            return;
        }
        clearHoloInside(gate);
        BlockFace face = fromFace == null || fromFace == BlockFace.SELF ? gate.outward : fromFace;
        Location loc = holoLocation(gate, face);
        Component label;
        if (gate.braceHp > 0L) {
            label = Component.text()
                    .append(Component.text(String.valueOf(gate.hp), NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text(" / ", NamedTextColor.GRAY))
                    .append(Component.text(String.valueOf(gate.maxHp), NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text("  ·  ", NamedTextColor.DARK_GRAY))
                    .append(Component.text("Brace ", NamedTextColor.GOLD))
                    .append(Component.text(String.valueOf(gate.braceHp), NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .build();
        } else {
            label = Component.text()
                    .append(Component.text(String.valueOf(gate.hp), NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text(" / ", NamedTextColor.GRAY))
                    .append(Component.text(String.valueOf(gate.maxHp), NamedTextColor.GREEN, TextDecoration.BOLD))
                    .build();
        }
        int digits = String.valueOf(gate.hp).length() + String.valueOf(gate.maxHp).length() + 3;
        if (gate.braceHp > 0L) {
            digits += 10 + String.valueOf(gate.braceHp).length();
        }
        float scale = holoScale(gate, digits);
        if (gate.holo != null && gate.holo.isValid()) {
            gate.holo.teleport(loc);
            gate.holo.text(label);
            gate.holo.setBillboard(Display.Billboard.FIXED);
            applyHoloTransform(gate.holo, scale);
        } else {
            World world = loc.getWorld();
            if (world == null) {
                return;
            }
            gate.holo = world.spawn(loc, TextDisplay.class, d -> {
                d.setBillboard(Display.Billboard.FIXED);
                d.setAlignment(TextDisplay.TextAlignment.CENTER);
                d.setSeeThrough(true);
                d.setShadowed(true);
                d.text(label);
                applyHoloTransform(d, scale);
            });
        }
        gate.holoUntilMs = System.currentTimeMillis() + HOLO_SECONDS * 1000L;
    }

    /** Center of the door plane, slightly toward the viewer so it sits in front of the leaves. */
    private Location holoLocation(DeployedGate gate, BlockFace face) {
        Location at = portalCenter(gate);
        BlockFace look = face == null || face == BlockFace.SELF ? gate.outward : face;
        // Keep label inside the clear opening (not up near the lintel).
        Location loc = at.clone().add(look.getDirection().normalize().multiply(0.35));
        applyFaceYaw(loc, look);
        return loc;
    }

    /**
     * Scale so glyph width stays within ~70% of the gate opening.
     * TextDisplay glyphs are ~0.125 blocks wide at scale 1.
     */
    private static float holoScale(DeployedGate gate, int charCount) {
        int chars = Math.max(4, charCount);
        float maxWidth = Math.max(1.5f, gate.width * 0.7f);
        float scale = maxWidth / (chars * 0.125f);
        // Also keep height under ~35% of the opening so it doesn't fill the door.
        float maxByHeight = (float) (Math.max(0.45, gate.height * 0.35) / 0.9);
        scale = Math.min(scale, maxByHeight);
        return Math.max(0.45f, Math.min(scale, 1.35f));
    }

    private static void applyHoloTransform(TextDisplay display, float scale) {
        display.setLineWidth(200);
        display.setTransformation(new Transformation(
                new Vector3f(0, 0, 0),
                new Quaternionf(),
                new Vector3f(scale, scale, scale),
                new Quaternionf()));
    }

    // --- clear / fluid helpers ---

    private static boolean isClearCell(Block block) {
        Material t = block.getType();
        return t.isAir() || t == Material.LIGHT || t == Material.CAVE_AIR || t == Material.VOID_AIR;
    }

    private static boolean isForbiddenInClear(Block block) {
        Material t = block.getType();
        if (isFluid(t)) {
            return true;
        }
        return Tag.DOORS.isTagged(t) || Tag.TRAPDOORS.isTagged(t) || Tag.FENCE_GATES.isTagged(t);
    }

    private static boolean isFluid(Material t) {
        return t == Material.WATER || t == Material.LAVA
                || t == Material.BUBBLE_COLUMN;
    }

    // --- geometry helpers ---

    private Location portalCenter(Portal portal) {
        if (portal.axisEastWest) {
            return new Location(portal.world,
                    portal.minX + portal.width * 0.5,
                    portal.minY + portal.height * 0.5,
                    portal.minZ + 0.5);
        }
        return new Location(portal.world,
                portal.minX + 0.5,
                portal.minY + portal.height * 0.5,
                portal.minZ + portal.width * 0.5);
    }

    private Location portalCenter(DeployedGate gate) {
        World world = Bukkit.getWorld(gate.worldId);
        if (world == null) {
            return new Location(Bukkit.getWorlds().get(0), gate.minX, gate.minY, gate.minZ);
        }
        if (gate.axisEastWest) {
            return new Location(world, gate.minX + gate.width * 0.5,
                    gate.minY + gate.height * 0.5, gate.minZ + 0.5);
        }
        return new Location(world, gate.minX + 0.5,
                gate.minY + gate.height * 0.5, gate.minZ + gate.width * 0.5);
    }

    /**
     * Hinge point on the jamb. "Left" / "right" are from outside looking in
     * (standing in the outward direction, facing the gate).
     */
    private Location hingeLocation(Portal portal, boolean left) {
        return hingeLocation(portal.world, portal.minX, portal.minY, portal.minZ,
                portal.width, portal.height, portal.axisEastWest, portal.outward, left);
    }

    private Location hingeLocation(DeployedGate gate, boolean left) {
        World world = Bukkit.getWorld(gate.worldId);
        if (world == null) {
            return portalCenter(gate);
        }
        return hingeLocation(world, gate.minX, gate.minY, gate.minZ,
                gate.width, gate.height, gate.axisEastWest, gate.outward, left);
    }

    private static Location hingeLocation(
            World world, int minX, int minY, int minZ, int width, double height,
            boolean axisEastWest, BlockFace outward, boolean left
    ) {
        double y = minY + height * 0.5;
        // From outside looking in: left jamb is east (maxX) for SOUTH, west (minX) for NORTH,
        // south (maxZ) for WEST, north (minZ) for EAST — pairs with swapped leaf meshes
        // (leafCmd) and hingeFix so straps sit on the jamb and fill toward center.
        boolean leftIsMin = outward == BlockFace.NORTH || outward == BlockFace.EAST;
        boolean atMin = left == leftIsMin;
        if (axisEastWest) {
            double x = atMin ? minX : (minX + width);
            return new Location(world, x, y, minZ + 0.5);
        }
        double z = atMin ? minZ : (minZ + width);
        return new Location(world, minX + 0.5, y, z);
    }

    private ItemDisplay spawnLeaf(World world, Location hinge, Portal portal, boolean left) {
        float leafW = leafWidth(portal.width);
        Transformation closed = leafTransform(left, 0f, 1f, leafW, (float) portal.height, portal.outward, 0f);
        Location at = hinge.clone();
        at.setYaw(0f);
        at.setPitch(0f);
        return world.spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(paperCmd(leafCmd(portal.width, modelHeight(portal), left, isArched(portal))));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTeleportDuration(0);
            d.setInterpolationDuration(0);
            d.setTransformation(closed);
            d.getPersistentDataContainer().set(gateKeyPdc, PersistentDataType.STRING, portal.key());
        });
    }

    private void applyLeafPose(DeployedGate gate, float angle, int interp) {
        applyLeafPose(gate, angle, interp, 0f);
    }

    private void applyLeafPose(DeployedGate gate, float angle, int interp, float shake) {
        float leafW = leafWidth(gate.width);
        float h = (float) gate.height;
        float openSign = gate.openSign == 0f ? 1f : gate.openSign;
        ensureLeafAtHinge(gate.left, gate, true);
        ensureLeafAtHinge(gate.right, gate, false);
        applyOneLeaf(gate.left, true, angle, openSign, leafW, h, gate.outward, interp, shake);
        applyOneLeaf(gate.right, false, angle, openSign, leafW, h, gate.outward, interp, shake);
    }

    private void ensureLeafAtHinge(ItemDisplay leaf, DeployedGate gate, boolean left) {
        if (leaf == null || !leaf.isValid()) {
            return;
        }
        Location hinge = hingeLocation(gate, left);
        hinge.setYaw(0f);
        hinge.setPitch(0f);
        Location cur = leaf.getLocation();
        if (cur.getWorld() == null || hinge.getWorld() == null
                || !cur.getWorld().equals(hinge.getWorld())
                || cur.distanceSquared(hinge) > 0.0001) {
            leaf.teleport(hinge);
        }
    }

    private void applyOneLeaf(
            ItemDisplay leaf, boolean left, float angle, float openSign, float leafW, float h,
            BlockFace outward, int interp, float shake
    ) {
        if (leaf == null || !leaf.isValid()) {
            return;
        }
        leaf.setInterpolationDelay(0);
        leaf.setInterpolationDuration(Math.max(0, interp));
        leaf.setTransformation(leafTransform(left, angle, openSign, leafW, h, outward, shake));
    }

    private static float leafWidth(int portalWidth) {
        return Math.max(0.05f, portalWidth * 0.5f - LEAF_CLEARANCE);
    }

    /**
     * Side-hinged leaf on the jamb. Yaw maps model +Z to outside and +X along the
     * wall. Scale X must stay positive — negative scale back-face-culls the thick edges.
     */
    private static Transformation leafTransform(
            boolean left, float angle, float openSign, float leafW, float h,
            BlockFace outward, float shake
    ) {
        float w = Math.max(0.05f, leafW);
        float hh = Math.max(0.05f, h);
        Vector3f scale = new Vector3f(w, hh, 1f);
        float signed = (left ? -1f : 1f) * openSign * angle;
        Quaternionf rot = leafFacing(outward).rotateY(signed);

        // leafCmd swaps L/R meshes: left jamb uses right mesh (hinge at +0.5).
        // Offset so that hinge sits on the entity and the leaf fills toward center
        // with the flipped leftIsMin jambs.
        Vector3f hingeFix = new Vector3f(left ? -0.5f * w : 0.5f * w, 0f, 0f);
        Vector3f translation = rot.transform(hingeFix, new Vector3f());
        if (shake > 0f) {
            translation.add(
                    shake * (float) (Math.random() - 0.5),
                    shake * (float) (Math.random() - 0.5),
                    shake * (float) (Math.random() - 0.5));
        }
        return new Transformation(translation, rot, scale, new Quaternionf());
    }

    /**
     * Model +Z faces outside; +X runs left-to-right across the opening (from outside).
     */
    private static Quaternionf leafFacing(BlockFace outward) {
        float yaw = switch (outward) {
            case NORTH -> (float) Math.PI;
            case SOUTH -> 0f;
            case WEST -> (float) (-Math.PI / 2.0);
            case EAST -> (float) (Math.PI / 2.0);
            default -> 0f;
        };
        return new Quaternionf().rotationY(yaw);
    }

    private static float hitboxHeight(double gateHeight) {
        return Math.min(0.85f, (float) Math.max(0.55, gateHeight * 0.22));
    }

    /**
     * Closed: mid portal face. Open: on the left swung leaf (along open swing).
     */
    private Location hitboxLocation(DeployedGate gate, boolean open) {
        Location mid = portalCenter(gate).subtract(0, Math.min(0.6, gate.height * 0.15), 0);
        if (!open) {
            mid.setYaw(0f);
            mid.setPitch(0f);
            return mid;
        }
        float openSign = gate.openSign == 0f ? 1f : Math.signum(gate.openSign);
        // Match leafTransform: openSign +1 swings toward −outward (into bailey).
        Vector swing = gate.outward.getDirection().multiply(-openSign);
        Location leftHinge = hingeLocation(gate, true);
        double leafHalf = leafWidth(gate.width) * 0.45;
        Location at = leftHinge.clone().add(swing.multiply(leafHalf));
        at.setY(mid.getY());
        // Nudge off the jamb toward the portal center so the click target sits on the leaf.
        Vector toCenter = portalCenter(gate).toVector().subtract(leftHinge.toVector());
        toCenter.setY(0);
        if (toCenter.lengthSquared() > 1e-6) {
            at.add(toCenter.normalize().multiply(0.28));
        }
        at.setYaw(0f);
        at.setPitch(0f);
        return at;
    }

    private void setHitboxBlocking(DeployedGate gate, boolean blocking) {
        if (gate.hitbox == null || !gate.hitbox.isValid()) {
            return;
        }
        // Tiny Interaction — full-face open/close uses look + F.
        gate.hitbox.setInteractionWidth(HITBOX_WIDTH);
        gate.hitbox.setInteractionHeight(hitboxHeight(gate.height));
        gate.hitbox.setResponsive(true);
        Location at = hitboxLocation(gate, !blocking);
        gate.hitbox.teleport(at);
    }

    private boolean containsPlane(DeployedGate gate, Location loc) {
        double eps = DOOR_HALF_THICK + 0.05;
        if (gate.axisEastWest) {
            return loc.getX() >= gate.minX - 0.05 && loc.getX() <= gate.minX + gate.width + 0.05
                    && loc.getY() >= gate.minY - 0.05 && loc.getY() <= gate.minY + gate.height + 0.05
                    && Math.abs(loc.getZ() - (gate.minZ + 0.5)) <= eps;
        }
        return loc.getZ() >= gate.minZ - 0.05 && loc.getZ() <= gate.minZ + gate.width + 0.05
                && loc.getY() >= gate.minY - 0.05 && loc.getY() <= gate.minY + gate.height + 0.05
                && Math.abs(loc.getX() - (gate.minX + 0.5)) <= eps;
    }

    private boolean segmentCrossesPlane(DeployedGate gate, Location a, Location b) {
        double plane = doorPlane(gate);
        double aN = normalCoord(gate, a);
        double bN = normalCoord(gate, b);
        if ((aN - plane) * (bN - plane) > 0) {
            return false;
        }
        double t = Math.abs(bN - aN) < 1e-6 ? 0.5 : (plane - aN) / (bN - aN);
        double x = a.getX() + (b.getX() - a.getX()) * t;
        double y = a.getY() + (b.getY() - a.getY()) * t;
        double z = a.getZ() + (b.getZ() - a.getZ()) * t;
        return containsPlane(gate, new Location(a.getWorld(), x, y, z));
    }

    /** Feet↔door contact distance along the outward axis (flush, not sticky). */
    private static double contactDistance(double playerWidth) {
        return DOOR_HALF_THICK + playerWidth * 0.5;
    }

    private static double doorPlane(DeployedGate gate) {
        return gate.axisEastWest ? gate.minZ + 0.5 : gate.minX + 0.5;
    }

    private static double normalCoord(DeployedGate gate, Location loc) {
        return gate.axisEastWest ? loc.getZ() : loc.getX();
    }

    private static void setNormalCoord(DeployedGate gate, Location loc, double value) {
        if (gate.axisEastWest) {
            loc.setZ(value);
        } else {
            loc.setX(value);
        }
    }

    private static double outwardSign(DeployedGate gate) {
        if (gate.axisEastWest) {
            return gate.outward.getModZ() >= 0 ? 1.0 : -1.0;
        }
        return gate.outward.getModX() >= 0 ? 1.0 : -1.0;
    }

    /** True when the player body overlaps the door portal rectangle (ignoring depth). */
    private boolean inPortalFace(DeployedGate gate, Location feet, double height, double width) {
        double cx = feet.getX();
        double cy = feet.getY() + height * 0.5;
        double cz = feet.getZ();
        double along = width * 0.5 + 0.02;
        if (gate.axisEastWest) {
            return cx + along >= gate.minX && cx - along <= gate.minX + gate.width
                    && cy + height * 0.5 >= gate.minY && cy - height * 0.5 <= gate.minY + gate.height;
        }
        return cz + along >= gate.minZ && cz - along <= gate.minZ + gate.width
                && cy + height * 0.5 >= gate.minY && cy - height * 0.5 <= gate.minY + gate.height;
    }

    private boolean intersectsPlayer(DeployedGate gate, Location feet, double height, double width) {
        if (!inPortalFace(gate, feet, height, width)) {
            return false;
        }
        double contact = contactDistance(width);
        return Math.abs(normalCoord(gate, feet) - doorPlane(gate)) < contact;
    }

    /**
     * Slide along the door: keep lateral/vertical motion, only stop the inward normal.
     * Places the player flush on their side so the next tick is not re-stuck.
     *
     * @return true if {@code to} was modified
     */
    private boolean resolveSlide(
            DeployedGate gate, Location from, Location to, double height, double width
    ) {
        boolean toHit = intersectsPlayer(gate, to, height, width);
        boolean fromHit = intersectsPlayer(gate, from, height, width);
        boolean crosses = !fromHit && segmentCrossesPlane(gate, from, to)
                && inPortalFace(gate, to, height, width);
        if (!toHit && !fromHit && !crosses) {
            return false;
        }
        if (!inPortalFace(gate, to, height, width) && !inPortalFace(gate, from, height, width)) {
            return false;
        }

        double plane = doorPlane(gate);
        double contact = contactDistance(width);
        double fromN = normalCoord(gate, from);
        double toN = normalCoord(gate, to);

        // Stable side from where the player was — lets you slide without flipping.
        double side = Math.signum(fromN - plane);
        if (side == 0.0) {
            side = Math.signum(toN - plane);
        }
        if (side == 0.0) {
            side = outwardSign(gate);
        }

        double surface = plane + side * contact;
        // Moving away from the door on this side — allow fully.
        if (side > 0.0 && toN >= surface) {
            return false;
        }
        if (side < 0.0 && toN <= surface) {
            return false;
        }
        // Park flush on the contact plane; X/Y (or Z/Y) from {@code to} keep sliding.
        setNormalCoord(gate, to, surface);
        return true;
    }

    private void dampInwardVelocity(Player player, DeployedGate gate, Location from) {
        Vector vel = player.getVelocity();
        double plane = doorPlane(gate);
        double side = Math.signum(normalCoord(gate, from) - plane);
        if (side == 0.0) {
            side = outwardSign(gate);
        }
        if (gate.axisEastWest) {
            if (side > 0.0 && vel.getZ() < 0.0) {
                vel.setZ(0.0);
            } else if (side < 0.0 && vel.getZ() > 0.0) {
                vel.setZ(0.0);
            }
        } else if (side > 0.0 && vel.getX() < 0.0) {
            vel.setX(0.0);
        } else if (side < 0.0 && vel.getX() > 0.0) {
            vel.setX(0.0);
        }
        player.setVelocity(vel);
    }

    private void clampPlayer(DeployedGate gate, Location to, double playerWidth) {
        double plane = doorPlane(gate);
        double contact = contactDistance(playerWidth);
        double side = Math.signum(normalCoord(gate, to) - plane);
        if (side == 0.0) {
            side = outwardSign(gate);
        }
        setNormalCoord(gate, to, plane + side * contact);
    }

    private void pushPlayersOut(DeployedGate gate) {
        Location center = portalCenter(gate);
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        double radius = Math.max(gate.width, gate.height) + 2.0;
        for (Entity entity : world.getNearbyEntities(center, radius, radius, radius)) {
            if (!(entity instanceof Player player) || player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
                continue;
            }
            Location loc = player.getLocation();
            if (!intersectsPlayer(gate, loc, player.getHeight(), player.getWidth())) {
                continue;
            }
            Location dest = loc.clone();
            clampPlayer(gate, dest, player.getWidth());
            player.teleport(dest);
            // Soft shove so closing on someone does not feel like a hard snap.
            Vector push = gate.outward.getDirection().multiply(0.18);
            double side = Math.signum(normalCoord(gate, dest) - doorPlane(gate));
            if (side == 0.0) {
                side = outwardSign(gate);
            }
            if (side < 0.0) {
                push.multiply(-1);
            }
            Vector vel = player.getVelocity();
            vel.setX(vel.getX() * 0.4 + push.getX());
            vel.setZ(vel.getZ() * 0.4 + push.getZ());
            player.setVelocity(vel);
        }
    }

    private boolean isPortalPowered(DeployedGate gate) {
        World world = Bukkit.getWorld(gate.worldId);
        if (world == null) {
            return false;
        }
        for (int i = 0; i < gate.width; i++) {
            Block base = gate.axisEastWest
                    ? world.getBlockAt(gate.minX + i, gate.minY, gate.minZ)
                    : world.getBlockAt(gate.minX, gate.minY, gate.minZ + i);
            for (BlockFace face : new BlockFace[]{
                    BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST,
                    BlockFace.UP, BlockFace.DOWN}) {
                if (base.getRelative(face).getBlockPower() > 0
                        || base.getRelative(BlockFace.UP, gate.clearHeight).getRelative(face).getBlockPower() > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private long computeMaxHp(Portal portal, SiegeCore claim, boolean offline) {
        return computeMaxHp(portal.width, portal.clearHeight, portal.sizeScale,
                portal.world, portal.minX, portal.minY, portal.minZ, portal.axisEastWest, claim, offline);
    }

    private long computeMaxHp(DeployedGate gate, SiegeCore claim, boolean offline) {
        return computeMaxHp(gate.width, gate.clearHeight, gate.sizeScale,
                Bukkit.getWorld(gate.worldId), gate.minX, gate.minY, gate.minZ,
                gate.axisEastWest, claim, offline);
    }

    private long computeMaxHp(
            int width, int clearHeight, double sizeScale, World world,
            int minX, int minY, int minZ, boolean ew, SiegeCore claim, boolean offline
    ) {
        if (world == null) {
            return offline ? siegeService.getConfig().getCastleGateFallbackOfflineHp()
                    : siegeService.getConfig().getCastleGateFallbackHp();
        }
        Set<String> seen = new HashSet<>();
        long sum = 0;
        int count = 0;
        BlockFace along = ew ? BlockFace.EAST : BlockFace.SOUTH;
        BlockFace left = along.getOppositeFace();
        Block origin = world.getBlockAt(minX, minY, minZ);
        for (int i = 0; i < width; i++) {
            Block col = origin.getRelative(along, i);
            for (int y = 0; y < clearHeight; y++) {
                Block cell = col.getRelative(BlockFace.UP, y);
                for (BlockFace face : new BlockFace[]{left, along, BlockFace.UP, BlockFace.DOWN}) {
                    Block n = cell.getRelative(face);
                    if (!n.getType().isSolid() || isClearCell(n)) {
                        continue;
                    }
                    String k = n.getX() + "," + n.getY() + "," + n.getZ();
                    if (!seen.add(k)) {
                        continue;
                    }
                    Optional<DefenseRule> rule = siegeService.defenseRule(n);
                    if (rule.isEmpty() || !"protection".equalsIgnoreCase(rule.get().category())) {
                        continue;
                    }
                    sum += rule.get().hitsFor(offline);
                    count++;
                }
            }
        }
        long avg;
        if (count <= 0) {
            avg = offline ? siegeService.getConfig().getCastleGateFallbackOfflineHp()
                    : siegeService.getConfig().getCastleGateFallbackHp();
        } else {
            avg = sum / count;
        }
        return Math.max(1L, Math.round(avg * sizeScale));
    }

    private void removeVisuals(DeployedGate gate, boolean clearHitboxMap) {
        if (gate.left != null && gate.left.isValid()) {
            gate.left.remove();
        }
        if (gate.right != null && gate.right.isValid()) {
            gate.right.remove();
        }
        removeBraceDisplay(gate);
        if (gate.holo != null && gate.holo.isValid()) {
            gate.holo.remove();
        }
        gate.holo = null;
        if (gate.holoInside != null && gate.holoInside.isValid()) {
            gate.holoInside.remove();
        }
        gate.holoInside = null;
        if (gate.hitbox != null && gate.hitbox.isValid()) {
            if (clearHitboxMap) {
                byHitbox.remove(gate.hitbox.getUniqueId());
            }
            gate.hitbox.remove();
        }
    }

    private void tryRestoreBreachedNear(Block block) {
        String key = nearestBreachKey(block);
        if (key == null) {
            return;
        }
        PersistedGate pg = persisted.get(key);
        if (pg == null) {
            breached.remove(key);
            return;
        }
        World world = Bukkit.getWorld(pg.worldId);
        if (world == null || !world.equals(block.getWorld())) {
            return;
        }
        Portal portal = portalFromPersisted(pg, world);
        if (portal == null) {
            return;
        }
        DeployedGate probe = new DeployedGate(pg.key, pg.worldId, portal.minX, portal.minY, portal.minZ,
                portal.width, portal.clearHeight, portal.height, portal.axisEastWest, portal.outward,
                portal.sizeScale, null, null, null, pg.maxHp, pg.maxHp, false);
        if (plantedClearState(probe) != WorldClearState.CLEAR) {
            return;
        }
        breached.remove(key);
        pg.breached = false;
        pg.hp = Math.max(1L, pg.maxHp);
        restoreFromPersisted(pg);
        markPersistDirty();
    }

    private String nearestBreachKey(Block center) {
        String best = null;
        int bestDist = Integer.MAX_VALUE;
        for (String key : breached) {
            String[] p = key.split(":");
            if (p.length < 5 || !center.getWorld().getUID().toString().equals(p[0])) {
                continue;
            }
            try {
                int d = Math.abs(Integer.parseInt(p[1]) - center.getX())
                        + Math.abs(Integer.parseInt(p[2]) - center.getY())
                        + Math.abs(Integer.parseInt(p[3]) - center.getZ());
                if (d < bestDist && d <= 10) {
                    bestDist = d;
                    best = key;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return best;
    }

    private void restorePersistedGates() {
        for (PersistedGate p : List.copyOf(persisted.values())) {
            if (p.breached) {
                breached.add(p.key);
                // Broken-open gates still have leaves in the world — restore them open.
                if (p.width > 0 && p.outward != null) {
                    restoreFromPersisted(p);
                }
                continue;
            }
            restoreFromPersisted(p);
        }
    }

    private void restorePersistedInChunk(Chunk chunk) {
        if (chunk == null || chunk.getWorld() == null) {
            return;
        }
        UUID worldId = chunk.getWorld().getUID();
        int cx = chunk.getX();
        int cz = chunk.getZ();
        for (PersistedGate p : List.copyOf(persisted.values())) {
            if (!p.worldId.equals(worldId)) {
                continue;
            }
            if (p.breached && (p.width <= 0 || p.outward == null)) {
                breached.add(p.key);
                continue;
            }
            if ((p.minX >> 4) != cx || (p.minZ >> 4) != cz) {
                continue;
            }
            restoreFromPersisted(p);
        }
    }

    private void restoreFromPersisted(PersistedGate p) {
        if (p == null) {
            return;
        }
        // Legacy breaches with no portal size were despawned entirely — skip those.
        if (p.breached && (p.width <= 0 || p.outward == null)) {
            breached.add(p.key);
            return;
        }
        World world = Bukkit.getWorld(p.worldId);
        if (world == null) {
            return;
        }
        Block anchor = world.getBlockAt(p.minX, p.minY, p.minZ);
        if (!anchor.getChunk().isLoaded()) {
            return;
        }
        Portal portal = portalFromPersisted(p, world);
        if (portal == null) {
            return;
        }
        DeployedGate existing = byKey.get(p.key);
        if (existing != null) {
            // Already tracked — if visuals died across unload, rebuild them.
            if (gateVisualsAlive(existing)) {
                // Still strip leftover pre-restart entities that steal clicks.
                despawnOrphans(portal, existing);
                return;
            }
            removeVisuals(existing, true);
            byKey.remove(p.key);
        }
        // Persist even if claim cores are still loading — membership is checked on use.
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(anchor);
        spawnGate(portal, claimOpt.orElse(null), p.ownerId);
    }

    private static boolean gateVisualsAlive(DeployedGate gate) {
        return gate != null
                && gate.left != null && gate.left.isValid()
                && gate.right != null && gate.right.isValid()
                && gate.hitbox != null && gate.hitbox.isValid();
    }

    /**
     * Remove leftover gate ItemDisplays / Interactions from a previous session so
     * restore does not stack dead visuals that ignore open/close.
     *
     * @param keep when non-null, leave this gate's live entities alone
     */
    private void despawnOrphans(Portal portal, DeployedGate keep) {
        if (portal == null || portal.world == null) {
            return;
        }
        Location center = portalCenter(portal);
        double r = Math.max(portal.width, portal.height) + 3.0;
        for (Entity entity : portal.world.getNearbyEntities(center, r, r, r)) {
            if (keep != null && isKeptGateEntity(entity, keep)) {
                continue;
            }
            if (entity instanceof Interaction interaction) {
                String key = interaction.getPersistentDataContainer()
                        .get(gateKeyPdc, PersistentDataType.STRING);
                if (portal.key().equals(key)) {
                    byHitbox.remove(interaction.getUniqueId());
                    interaction.remove();
                    continue;
                }
                // Untagged hitbox sitting on the portal floor (legacy).
                if (key == null && isNearPortalHitbox(interaction.getLocation(), portal)) {
                    interaction.remove();
                }
                continue;
            }
            if (entity instanceof ItemDisplay display) {
                String key = display.getPersistentDataContainer()
                        .get(gateKeyPdc, PersistentDataType.STRING);
                if (portal.key().equals(key)) {
                    display.remove();
                    continue;
                }
                if (isCastleGateLeafDisplay(display)
                        && isNearPortalVolume(display.getLocation(), portal)) {
                    display.remove();
                }
                continue;
            }
            if (entity instanceof TextDisplay text) {
                Component label = text.text();
                if (label == null) {
                    continue;
                }
                String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                        .plainText().serialize(label);
                if (plain != null && plain.toUpperCase(java.util.Locale.ROOT).contains("BREACHED")) {
                    text.remove();
                }
            }
        }
    }

    private static boolean isKeptGateEntity(Entity entity, DeployedGate keep) {
        if (keep == null || entity == null) {
            return false;
        }
        UUID id = entity.getUniqueId();
        return (keep.hitbox != null && id.equals(keep.hitbox.getUniqueId()))
                || (keep.left != null && id.equals(keep.left.getUniqueId()))
                || (keep.right != null && id.equals(keep.right.getUniqueId()));
    }

    private static boolean isCastleGateLeafDisplay(ItemDisplay display) {
        ItemStack stack = display.getItemStack();
        if (stack == null || !stack.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null || !meta.hasCustomModelData()) {
            return false;
        }
        return isCastleGateLeafCmd(meta.getCustomModelData());
    }

    /** True for hand CMDs or any sized (flat/arch) leaf CMD. */
    public static boolean isCastleGateLeafCmd(int cmd) {
        if (cmd == CMD_LEFT || cmd == CMD_RIGHT) {
            return true;
        }
        int span = (MODEL_MAX_WIDTH - MODEL_MIN_WIDTH + 1) * MODEL_HEIGHT_STEPS * 2;
        if (cmd >= CMD_SIZE_BASE && cmd < CMD_SIZE_BASE + span) {
            return true;
        }
        return cmd >= CMD_ARCH_BASE && cmd < CMD_ARCH_BASE + span;
    }

    private static boolean isArched(Portal portal) {
        return portal != null && portal.height > portal.clearHeight + 0.51;
    }

    private static boolean isArched(DeployedGate gate) {
        return gate != null && gate.height > gate.clearHeight + 0.51;
    }

    private static int modelHeight(Portal portal) {
        return Math.max(MODEL_MIN_HEIGHT, (int) Math.round(portal.height));
    }

    /**
     * Custom model data for a leaf that matches opening size. Arched openings use
     * a top-curved mesh so the door fills under the lintel.
     */
    public static int leafCmd(int portalWidth, int portalHeight, boolean left) {
        return leafCmd(portalWidth, portalHeight, left, false);
    }

    public static int leafCmd(int portalWidth, int portalHeight, boolean left, boolean arched) {
        int w = Math.max(MODEL_MIN_WIDTH, Math.min(MODEL_MAX_WIDTH, portalWidth));
        int h = Math.max(MODEL_MIN_HEIGHT, Math.min(MODEL_MAX_HEIGHT, portalHeight));
        int idx = (w - MODEL_MIN_WIDTH) * MODEL_HEIGHT_STEPS + (h - MODEL_MIN_HEIGHT);
        int base = (arched ? CMD_ARCH_BASE : CMD_SIZE_BASE) + idx * 2;
        // Swap L/R door meshes only — do not change hinge jambs / hingeFix.
        return left ? base : base + 1;
    }

    private boolean isNearPortalHitbox(Location loc, Portal portal) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().equals(portal.world)) {
            return false;
        }
        Location expected = portalCenter(portal).subtract(0, portal.height * 0.5, 0);
        return expected.distanceSquared(loc) <= 2.25;
    }

    private boolean isNearPortalVolume(Location loc, Portal portal) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().equals(portal.world)) {
            return false;
        }
        Location center = portalCenter(portal);
        double dx = Math.abs(loc.getX() - center.getX());
        double dy = Math.abs(loc.getY() - center.getY());
        double dz = Math.abs(loc.getZ() - center.getZ());
        return dx <= portal.width + 1.5
                && dy <= portal.height + 1.5
                && dz <= portal.width + 1.5;
    }

    private Portal portalFromPersisted(PersistedGate p, World world) {
        int width = p.width > 0 ? p.width : siegeService.getConfig().getCastleGatePlantedWidth();
        int clearHeight = p.clearHeight > 0 ? p.clearHeight
                : siegeService.getConfig().getCastleGatePlantedHeight();
        double height = p.height > 0 ? p.height : clearHeight;
        boolean axisEastWest = p.axisEastWest;
        if (p.key != null && p.key.endsWith(":Z")) {
            axisEastWest = false;
        } else if (p.key != null && p.key.endsWith(":X")) {
            axisEastWest = true;
        }
        BlockFace outward = p.outward != null ? p.outward
                : (axisEastWest ? BlockFace.SOUTH : BlockFace.EAST);
        double sizeScale = p.sizeScale > 0 ? p.sizeScale
                : (width * (double) clearHeight)
                / (double) (siegeService.getConfig().getCastleGateMinWidth()
                * siegeService.getConfig().getCastleGateMinHeight());
        return new Portal(world, p.minX, p.minY, p.minZ, width, clearHeight, height,
                axisEastWest, outward, sizeScale, p.key);
    }

    /** Left-click / tool smash against gate Interaction. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onHitboxAttack(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Interaction interaction)) {
            return;
        }
        DeployedGate gate = byHitbox.get(interaction.getUniqueId());
        if (gate == null) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getDamager() instanceof Player player)) {
            return;
        }
        if (player.isSneaking()) {
            tryRetrieve(player, gate);
            return;
        }
        if (gate.open) {
            return;
        }
        ItemStack tool = player.getInventory().getItemInMainHand();
        Optional<SiegeToolType> type = siegeService.getItems().readToolType(tool);
        if (type.isEmpty()) {
            return;
        }
        int damage = switch (type.get()) {
            case SLEDGE -> 15;
            case FLAME_DRILL -> siegeService.getConfig().getFlameDrillDamage();
            case BATTERING_RAM -> ramDamageFor(gate, siegeService.getConfig().getBatteringRamDamage());
            case LARGE_BATTERING_RAM -> ramDamageFor(gate, siegeService.getConfig().getLargeRamDamage());
            case BOOMSTICK -> siegeService.getConfig().getBoomstickDamagePerBlast();
            case SAPPER_CHARGE -> siegeService.getConfig().getSapperDamagePerBlast() / 4;
            default -> 5;
        };
        BlockFace face = player.getFacing().getOppositeFace();
        damageGate(gate, Math.max(1, damage), face, player.getUniqueId());
    }

    private void playCreak(DeployedGate gate) {
        Location at = portalCenter(gate);
        World world = at.getWorld();
        if (world != null) {
            world.playSound(at, Sound.BLOCK_WOODEN_DOOR_OPEN, SoundCategory.BLOCKS, 0.9f, 0.55f);
        }
    }

    private void playSlam(DeployedGate gate) {
        Location at = portalCenter(gate);
        World world = at.getWorld();
        if (world != null) {
            world.playSound(at, Sound.BLOCK_IRON_DOOR_CLOSE, SoundCategory.BLOCKS, 1.0f, 0.65f);
            world.playSound(at, Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 0.7f, 0.5f);
        }
    }

    private static ItemStack paperCmd(int cmd) {
        ItemStack stack = new ItemStack(Material.PAPER);
        ItemMeta meta = stack.getItemMeta();
        meta.setCustomModelData(cmd);
        stack.setItemMeta(meta);
        return stack;
    }

    private static void applyFaceYaw(Location loc, BlockFace face) {
        switch (face) {
            case NORTH -> loc.setYaw(180f);
            case SOUTH -> loc.setYaw(0f);
            case WEST -> loc.setYaw(90f);
            case EAST -> loc.setYaw(-90f);
            default -> loc.setYaw(0f);
        }
        loc.setPitch(0f);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float easeOutCubic(float t) {
        float u = 1f - t;
        return 1f - u * u * u;
    }

    // --- persistence ---

    private void markPersistDirty() {
        persistDirty = true;
    }

    private void flushPersist() {
        persistDirty = false;
        persistCooldownTicks = 0;
        savePersisted();
    }

    private void persistGate(DeployedGate gate) {
        PersistedGate p = new PersistedGate();
        p.key = gate.key;
        p.worldId = gate.worldId;
        p.minX = gate.minX;
        p.minY = gate.minY;
        p.minZ = gate.minZ;
        p.width = gate.width;
        p.clearHeight = gate.clearHeight;
        p.height = gate.height;
        p.axisEastWest = gate.axisEastWest;
        p.outward = gate.outward;
        p.sizeScale = gate.sizeScale;
        p.ownerId = gate.ownerId;
        p.hp = gate.hp;
        p.maxHp = gate.maxHp;
        p.braceHp = gate.braceHp;
        p.braceBrokenUntilMs = gate.braceBrokenUntilMs;
        p.open = gate.open;
        p.breached = gate.breached;
        persisted.put(gate.key, p);
        if (gate.breached) {
            breached.add(gate.key);
        } else {
            breached.remove(gate.key);
        }
    }

    private void persistBreach(String key) {
        PersistedGate p = persisted.getOrDefault(key, new PersistedGate());
        p.key = key;
        p.breached = true;
        p.hp = 0;
        String[] parts = key.split(":");
        if (parts.length >= 5) {
            try {
                p.worldId = UUID.fromString(parts[0]);
                p.minX = Integer.parseInt(parts[1]);
                p.minY = Integer.parseInt(parts[2]);
                p.minZ = Integer.parseInt(parts[3]);
            } catch (Exception ignored) {
            }
        }
        persisted.put(key, p);
        breached.add(key);
    }

    private void loadPersisted() {
        if (!storageFile.exists()) {
            return;
        }
        FileConfiguration yaml = YamlConfiguration.loadConfiguration(storageFile);
        List<Map<?, ?>> list = yaml.getMapList("gates");
        for (Map<?, ?> map : list) {
            try {
                PersistedGate p = new PersistedGate();
                p.key = String.valueOf(map.get("key"));
                p.worldId = UUID.fromString(String.valueOf(map.get("world")));
                p.minX = ((Number) map.get("x")).intValue();
                p.minY = ((Number) map.get("y")).intValue();
                p.minZ = ((Number) map.get("z")).intValue();
                Object wObj = map.get("width");
                Object chObj = map.get("clearHeight");
                Object hObj = map.get("height");
                p.width = wObj instanceof Number n ? n.intValue() : 0;
                p.clearHeight = chObj instanceof Number n ? n.intValue() : 0;
                p.height = hObj instanceof Number n ? n.doubleValue() : 0;
                p.axisEastWest = map.get("axisEW") == null || Boolean.TRUE.equals(map.get("axisEW"));
                if (map.get("axisEW") == null && p.key != null) {
                    if (p.key.endsWith(":Z")) {
                        p.axisEastWest = false;
                    } else if (p.key.endsWith(":X")) {
                        p.axisEastWest = true;
                    }
                }
                Object outObj = map.get("outward");
                if (outObj != null) {
                    try {
                        p.outward = BlockFace.valueOf(String.valueOf(outObj));
                    } catch (IllegalArgumentException ignored) {
                        p.outward = null;
                    }
                }
                Object scaleObj = map.get("scale");
                p.sizeScale = scaleObj instanceof Number n ? n.doubleValue() : 0;
                Object ownerObj = map.get("owner");
                if (ownerObj != null) {
                    try {
                        p.ownerId = UUID.fromString(String.valueOf(ownerObj));
                    } catch (IllegalArgumentException ignored) {
                        p.ownerId = null;
                    }
                }
                Object hpObj = map.get("hp");
                Object maxObj = map.get("max");
                p.hp = hpObj instanceof Number n ? n.longValue() : 1L;
                p.maxHp = maxObj instanceof Number n ? n.longValue() : p.hp;
                Object braceObj = map.get("brace");
                p.braceHp = braceObj instanceof Number n ? Math.max(0L, n.longValue()) : 0L;
                Object braceCdObj = map.get("braceBrokenUntil");
                p.braceBrokenUntilMs = braceCdObj instanceof Number n ? Math.max(0L, n.longValue()) : 0L;
                p.open = Boolean.TRUE.equals(map.get("open"));
                p.breached = Boolean.TRUE.equals(map.get("breached"));
                if (p.breached) {
                    p.braceHp = 0L;
                }
                persisted.put(p.key, p);
                if (p.breached) {
                    breached.add(p.key);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void savePersisted() {
        FileConfiguration yaml = new YamlConfiguration();
        List<Map<String, Object>> list = new ArrayList<>();
        for (PersistedGate p : persisted.values()) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("key", p.key);
            m.put("world", p.worldId.toString());
            m.put("x", p.minX);
            m.put("y", p.minY);
            m.put("z", p.minZ);
            m.put("width", p.width);
            m.put("clearHeight", p.clearHeight);
            m.put("height", p.height);
            m.put("axisEW", p.axisEastWest);
            if (p.outward != null) {
                m.put("outward", p.outward.name());
            }
            m.put("scale", p.sizeScale);
            if (p.ownerId != null) {
                m.put("owner", p.ownerId.toString());
            }
            m.put("hp", p.hp);
            m.put("max", p.maxHp);
            m.put("brace", p.braceHp);
            m.put("braceBrokenUntil", p.braceBrokenUntilMs);
            m.put("open", p.open);
            m.put("breached", p.breached);
            list.add(m);
        }
        yaml.set("gates", list);
        try {
            if (!plugin.getDataFolder().exists()) {
                plugin.getDataFolder().mkdirs();
            }
            yaml.save(storageFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to save castle_gates.yml: " + e.getMessage());
        }
    }

    // --- types ---

    public record GatePlantPreview(
            boolean valid,
            String denyReason,
            Location leftLoc,
            Location rightLoc,
            Transformation leftTransform,
            Transformation rightTransform,
            ItemStack leftItem,
            ItemStack rightItem,
            int minX,
            int minY,
            int minZ,
            int width,
            int height,
            boolean axisEastWest
    ) {
        static GatePlantPreview invalid(String reason) {
            return new GatePlantPreview(false, reason, null, null, null, null, null, null,
                    0, 0, 0, 0, 0, true);
        }

        boolean isUsable() {
            return leftLoc != null && rightLoc != null && leftTransform != null && rightTransform != null
                    && leftItem != null && rightItem != null;
        }
    }

    public record BracePlantPreview(
            boolean valid,
            String denyReason,
            Location loc,
            Transformation transform,
            ItemStack item,
            String gateKey,
            int minX,
            int minY,
            int minZ,
            int width
    ) {
        static BracePlantPreview none() {
            return new BracePlantPreview(false, null, null, null, null, null, 0, 0, 0, 0);
        }

        boolean isUsable() {
            return loc != null && transform != null && item != null;
        }
    }

    public static final class DeployedGate {
        final String key;
        final UUID worldId;
        int minX;
        int minY;
        int minZ;
        int width;
        int clearHeight;
        double height;
        boolean axisEastWest;
        BlockFace outward;
        double sizeScale;
        ItemDisplay left;
        ItemDisplay right;
        ItemDisplay braceDisplay;
        Interaction hitbox;
        TextDisplay holo;
        /** Bailey-side companion (brace CD / mirrored labels). */
        TextDisplay holoInside;
        long holoUntilMs;
        long maxHp;
        long hp;
        long braceHp;
        long braceBrokenUntilMs;
        boolean open;
        boolean breached;
        boolean animating;
        boolean opening;
        boolean settlePhase;
        int animTick;
        float animFrom;
        float animTo;
        float angle;
        /** +1 open into bailey (−outward), −1 open outward. */
        float openSign = 1f;
        int shakeTicks;
        UUID ownerId;

        DeployedGate(
                String key, UUID worldId, int minX, int minY, int minZ, int width, int clearHeight,
                double height, boolean axisEastWest, BlockFace outward, double sizeScale,
                ItemDisplay left, ItemDisplay right, Interaction hitbox, long maxHp, long hp, boolean open
        ) {
            this.key = key;
            this.worldId = worldId;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.width = width;
            this.clearHeight = clearHeight;
            this.height = height;
            this.axisEastWest = axisEastWest;
            this.outward = outward;
            this.sizeScale = sizeScale;
            this.left = left;
            this.right = right;
            this.hitbox = hitbox;
            this.maxHp = maxHp;
            this.hp = hp;
            this.braceHp = 0L;
            this.braceBrokenUntilMs = 0L;
            this.open = open;
            this.angle = open ? OPEN_ANGLE_RAD : 0f;
            this.openSign = 1f;
        }

        Block anchorBlock() {
            World world = Bukkit.getWorld(worldId);
            if (world == null) {
                return null;
            }
            return world.getBlockAt(minX, minY, minZ);
        }

        /** Mid-column door-plane cell used as the logical "wall" for ram planting. */
        Block ramPlantWall() {
            World world = Bukkit.getWorld(worldId);
            if (world == null) {
                return null;
            }
            if (axisEastWest) {
                return world.getBlockAt(minX + width / 2, minY, minZ);
            }
            return world.getBlockAt(minX, minY, minZ + width / 2);
        }
    }

    private static final class Portal {
        final World world;
        final int minX;
        final int minY;
        final int minZ;
        final int width;
        final int clearHeight;
        final double height;
        final boolean axisEastWest;
        final BlockFace outward;
        final double sizeScale;
        final String key;
        final float depthAlong = 1f;

        Portal(
                World world, int minX, int minY, int minZ, int width, int clearHeight, double height,
                boolean axisEastWest, BlockFace outward, double sizeScale, String key
        ) {
            this.world = world;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.width = width;
            this.clearHeight = clearHeight;
            this.height = height;
            this.axisEastWest = axisEastWest;
            this.outward = outward;
            this.sizeScale = sizeScale;
            this.key = key;
        }

        String key() {
            return key;
        }
    }

    private static final class PersistedGate {
        String key;
        UUID worldId;
        int minX;
        int minY;
        int minZ;
        int width;
        int clearHeight;
        double height;
        boolean axisEastWest = true;
        BlockFace outward;
        double sizeScale;
        UUID ownerId;
        long hp;
        long maxHp;
        long braceHp;
        long braceBrokenUntilMs;
        boolean open;
        boolean breached;
    }

    private static final class BraceChannel {
        final String gateKey;
        final boolean retrieve;
        final long startedMs;
        long lastPulseMs;
        long lastLookOkMs;

        BraceChannel(String gateKey, boolean retrieve, long startedMs, long lastPulseMs, long lastLookOkMs) {
            this.gateKey = gateKey;
            this.retrieve = retrieve;
            this.startedMs = startedMs;
            this.lastPulseMs = lastPulseMs;
            this.lastLookOkMs = lastLookOkMs;
        }
    }
}
