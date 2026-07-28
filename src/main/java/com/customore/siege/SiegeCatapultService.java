package com.customore.siege;

import com.customore.CustomOrePlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import com.destroystokyo.paper.SkinParts;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.Bukkit;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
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
 * Placeable Siege Catapult: load T1–T5 explosives, Angry Birds hold-aim with arc preview, lob onto claims.
 */
public final class SiegeCatapultService implements Listener {

    private static final String PROJECTILE_TAG = "catapult_shot";
    private static final double GRAVITY = 0.03;
    private static final long HINT_PERIOD_TICKS = 20L;
    /** World display size: catapult fills a 3×3 footprint; loaded explosive is 1×1. */
    private static final float FRAME_SCALE = 3.0f;
    private static final float CUP_SCALE = 0.85f;
    /** Feet flush with floor top (entity still centered in air for lighting). */
    private static final float FLOOR_CLEARANCE = 0f;
    /** Entity Y above floor top = visual center (so lighting samples air, not inside the block). */
    private static final float FRAME_CENTER_Y = FLOOR_CLEARANCE + FRAME_SCALE * 0.5f;
    /** Axle above model center (model y11 vs center y8) × scale — arm entity pivots here. */
    private static final float AXLE_LOCAL_Y = (11f - 8f) / 16f * FRAME_SCALE;
    /**
     * Basket seat relative to axle (same yaw transform as the arm).
     * Seat height above axle (+0.25 so the load clears the cup floor).
     */
    private static final float CUP_LOCAL_Y = 0.85f / 16f * FRAME_SCALE + 0.25f;
    private static final float CUP_LOCAL_Z = 5.9f / 16f * FRAME_SCALE;
    /**
     * Model −Z is the basket / +Z is the handle. Offset 180° so the basket faces
     * plant yaw (Minecraft: yaw 0 = +Z south). Orientation lives only in the
     * ItemDisplay transformation — entity location yaw must stay 0.
     */
    private static final float MODEL_YAW_OFFSET = 180f;
    /** Handle/aim yaw limited to this many degrees either side of plant facing (120° total). */
    private static final float AIM_YAW_HALF_ARC = 60f;
    /** Max |arm| pitch from look (radians). Look up → handle down, look down → handle up. */
    private static final float MAX_ARM_PITCH = 0.95f;
    /** Forward fling snap on release (radians) — opposite of a charged (down) pull. */
    private static final float THROW_ARM_FLING = -0.65f;
    private static final int CMD_BASE = 5020;
    private static final int CMD_ARM = 5021;
    private static final float HITBOX_WIDTH = 3.0f;
    private static final float HITBOX_HEIGHT = FLOOR_CLEARANCE + FRAME_SCALE;
    /** Hologram above floor top (hitbox height + padding). */
    private static final double HOLO_ABOVE = HITBOX_HEIGHT + 0.95;
    private static final float HOLO_SCALE = 0.78f;
    /** Light-green glow for the horizontal operate-range pad. */
    private static final Color RANGE_GLOW = Color.fromRGB(160, 255, 170);
    /** Spectator charge cam: pull back along plant facing and raise. */
    private static final double ZOOM_BACK_BLOCKS = 6.0;
    private static final double ZOOM_UP_BLOCKS = 2.5;
    /** Slowness amplifier for FOV zoom (camera seat stays fixed). */
    private static final int ZOOM_SLOWNESS_AMPLIFIER = 6;
    private static final org.bukkit.NamespacedKey ZOOM_SHIELD_KEY =
            new org.bukkit.NamespacedKey("customore", "catapult_zoom_shield");
    private static final org.bukkit.NamespacedKey AIM_BODY_KEY =
            new org.bukkit.NamespacedKey("customore", "catapult_aim_body");
    private static final int FOOTPRINT_RADIUS = 1;
    private static final int CLEARANCE_HEIGHT = 4;

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final SiegeCatapultExplosiveService explosives;
    private final Map<UUID, DeployedCatapult> byOwner = new ConcurrentHashMap<>();
    private final Map<UUID, DeployedCatapult> byHitbox = new ConcurrentHashMap<>();
    private final Map<UUID, Long> plantCooldown = new ConcurrentHashMap<>();
    private BukkitTask tickTask;
    private BukkitTask hintTask;

    public SiegeCatapultService(CustomOrePlugin plugin, SiegeService siegeService,
                                SiegeCatapultExplosiveService explosives) {
        this.plugin = plugin;
        this.siegeService = siegeService;
        this.explosives = explosives;
        startTicks();
    }

    private void startTicks() {
        if (tickTask != null) {
            tickTask.cancel();
        }
        if (hintTask != null) {
            hintTask.cancel();
        }
        tickTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
        hintTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickHints, HINT_PERIOD_TICKS, HINT_PERIOD_TICKS);
    }

    public boolean hasActive(UUID ownerId) {
        return ownerId != null && byOwner.containsKey(ownerId);
    }

    public Optional<DeployedCatapult> getOwned(UUID ownerId) {
        return Optional.ofNullable(byOwner.get(ownerId));
    }

    public Optional<String> denyPlantReason(Player player, Block floor) {
        if (player == null || floor == null) {
            return Optional.of("Invalid plant.");
        }
        if (hasActive(player.getUniqueId())) {
            return Optional.of("Only one Siege Catapult at a time — pick it up first.");
        }
        // 3×3 footprint: solid floor under every cell, clearance above
        for (int dx = -FOOTPRINT_RADIUS; dx <= FOOTPRINT_RADIUS; dx++) {
            for (int dz = -FOOTPRINT_RADIUS; dz <= FOOTPRINT_RADIUS; dz++) {
                Block cell = floor.getRelative(dx, 0, dz);
                Optional<String> cellDeny = denyFootprintCell(cell);
                if (cellDeny.isPresent()) {
                    return cellDeny;
                }
                for (int dy = 1; dy <= CLEARANCE_HEIGHT; dy++) {
                    Block air = cell.getRelative(0, dy, 0);
                    if (!air.getType().isAir() && !air.isReplaceable()) {
                        return Optional.of("Need a clear 3×3×" + CLEARANCE_HEIGHT + " space for the catapult.");
                    }
                }
            }
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(floor);
        if (claimOpt.isPresent()) {
            SiegeCore core = claimOpt.get();
            if (core.getState() == CoreState.DECAYED) {
                return Optional.of("This claim has decayed.");
            }
            if (siegeService.isRaidLootChest(core, floor)) {
                return Optional.of("Cannot plant on claim chests.");
            }
        }
        return Optional.empty();
    }

    /** Ghost preview pose for placement UI (does not spawn entities). */
    public CatapultPlantPreview buildPlantPreview(Player player, Block floor) {
        if (player == null || floor == null || floor.getWorld() == null) {
            return CatapultPlantPreview.invalid();
        }
        boolean valid = denyPlantReason(player, floor).isEmpty();
        float yaw = snapCardinalYaw(player.getLocation().getYaw());
        org.bukkit.Location floorTop = floor.getLocation().add(0.5, 1.0, 0.5);
        org.bukkit.Location frameLoc = floorTop.clone().add(0, FRAME_CENTER_Y, 0);
        frameLoc.setYaw(0f);
        frameLoc.setPitch(0f);
        org.bukkit.Location armLoc = axleLocation(frameLoc, yaw);
        return new CatapultPlantPreview(
                valid,
                floor,
                frameLoc,
                armLoc,
                baseTransform(yaw),
                armTransform(yaw, 0f),
                yaw
        );
    }

    public ItemStack previewBaseItem() {
        return visualPaper(CMD_BASE);
    }

    public ItemStack previewArmItem() {
        return visualPaper(CMD_ARM);
    }

    public record CatapultPlantPreview(
            boolean valid,
            Block floor,
            Location frameLoc,
            Location armLoc,
            Transformation baseTransform,
            Transformation armTransform,
            float facingYaw
    ) {
        static CatapultPlantPreview invalid() {
            return new CatapultPlantPreview(false, null, null, null, null, null, 0f);
        }

        boolean isUsable() {
            return floor != null && frameLoc != null && armLoc != null;
        }
    }

    private Optional<String> denyFootprintCell(Block cell) {
        if (cell.getType().isAir() || !cell.getType().isSolid()) {
            return Optional.of("Need solid 3×3 ground under the catapult.");
        }
        if (siegeService.findCoreBlock(cell).isPresent()) {
            return Optional.of("Cannot plant on the Castle Core.");
        }
        if (siegeService.getConfig().isMemberOnlyUnbreakable(cell.getType())) {
            return Optional.of("Cannot plant on beds.");
        }
        if (isProtectionWall(cell)) {
            return Optional.of("Cannot plant on walls — use the floor.");
        }
        return Optional.empty();
    }

    public boolean deploy(Player player, Block floor) {
        if (denyPlantReason(player, floor).isPresent()) {
            return false;
        }
        World world = floor.getWorld();
        if (world == null) {
            return false;
        }
        float yaw = snapCardinalYaw(player.getLocation().getYaw());
        // Floor top (not inside the block — that made the display sample dark lighting)
        Location floorTop = floor.getLocation().add(0.5, 1.0, 0.5);
        // Entity at visual center in open air; model translation stays 0 so height is unchanged.
        // Keep entity yaw/pitch at 0 — facing is applied only via transformation.
        Location frameLoc = floorTop.clone().add(0, FRAME_CENTER_Y, 0);
        frameLoc.setYaw(0f);
        frameLoc.setPitch(0f);

        ItemStack baseVisual = visualPaper(CMD_BASE);
        ItemStack armVisual = visualPaper(CMD_ARM);

        ItemDisplay frame = world.spawn(frameLoc, ItemDisplay.class, d -> {
            d.setItemStack(baseVisual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(3);
            d.setTeleportDuration(2);
            d.setTransformation(baseTransform(yaw));
            d.setPersistent(false);
        });

        Location axleLoc = axleLocation(frameLoc, yaw);
        ItemDisplay arm = world.spawn(axleLoc, ItemDisplay.class, d -> {
            d.setItemStack(armVisual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(3);
            d.setTeleportDuration(2);
            d.setTransformation(armTransform(yaw, 0f));
            d.setPersistent(false);
        });

        // Clickable volume from floor surface up through the visual
        Interaction hitbox = world.spawn(floorTop, Interaction.class, i -> {
            i.setInteractionWidth(HITBOX_WIDTH);
            i.setInteractionHeight(HITBOX_HEIGHT);
            i.setResponsive(true);
            i.setPersistent(false);
        });

        Location holoLoc = floorTop.clone().add(0, HOLO_ABOVE, 0);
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
                    new Vector3f(HOLO_SCALE, HOLO_SCALE, HOLO_SCALE),
                    new AxisAngle4f()
            ));
            d.setLineWidth(140);
            d.text(Component.empty());
        });

        DeployedCatapult cat = new DeployedCatapult(player.getUniqueId(), floor, frame, arm, hitbox, hologram, yaw);
        cat.lastNearbyAt = System.currentTimeMillis();
        byOwner.put(player.getUniqueId(), cat);
        byHitbox.put(hitbox.getUniqueId(), cat);
        playConstructSounds(floorTop);
        updateHologram(cat, null);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS, SiegeFeedback.label("Catapult"), SiegeFeedback.plain(" planted", SiegeFeedback.SUCCESS), SiegeFeedback.dash(), SiegeFeedback.plain("load a ", SiegeFeedback.SUCCESS), SiegeFeedback.label("Catapult Explosive")));
        return true;
    }

    /** Heavy wooden siege engine assembling into place. */
    private void playConstructSounds(Location at) {
        if (at == null || at.getWorld() == null) {
            return;
        }
        World world = at.getWorld();
        world.playSound(at, Sound.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 1.0f, 0.55f);
        world.playSound(at, Sound.BLOCK_SCAFFOLDING_PLACE, SoundCategory.BLOCKS, 0.9f, 0.7f);
        world.playSound(at, Sound.ITEM_ARMOR_EQUIP_IRON, SoundCategory.PLAYERS, 0.85f, 0.55f);
        world.playSound(at, Sound.BLOCK_CHAIN_PLACE, SoundCategory.BLOCKS, 0.7f, 0.65f);
        world.playSound(at, Sound.BLOCK_ANVIL_PLACE, SoundCategory.BLOCKS, 0.35f, 0.85f);
        world.playSound(at, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.BLOCKS, 0.55f, 0.5f);
        world.spawnParticle(Particle.CLOUD, at.clone().add(0, 0.4, 0), 14, 0.55, 0.25, 0.55, 0.02);
        runLaterIfEnabled(() -> {
            if (at.getWorld() == null) {
                return;
            }
            world.playSound(at, Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE, SoundCategory.BLOCKS, 0.8f, 0.6f);
            world.playSound(at, Sound.ENTITY_IRON_GOLEM_REPAIR, SoundCategory.BLOCKS, 0.55f, 0.85f);
            world.playSound(at, Sound.BLOCK_SMITHING_TABLE_USE, SoundCategory.BLOCKS, 0.45f, 0.7f);
            world.spawnParticle(Particle.CRIT, at.clone().add(0, 0.8, 0), 8, 0.4, 0.35, 0.4, 0.05);
        }, 4L);
        runLaterIfEnabled(() -> {
            if (at.getWorld() == null) {
                return;
            }
            world.playSound(at, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.4f, 0.55f);
            world.playSound(at, Sound.BLOCK_PISTON_CONTRACT, SoundCategory.BLOCKS, 0.5f, 0.75f);
        }, 8L);
    }

    /** Siege engine packing up / coming apart. */
    private void playDeconstructSounds(Location at) {
        if (at == null || at.getWorld() == null) {
            return;
        }
        World world = at.getWorld();
        world.playSound(at, Sound.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 1.0f, 0.6f);
        world.playSound(at, Sound.BLOCK_SCAFFOLDING_BREAK, SoundCategory.BLOCKS, 0.95f, 0.75f);
        world.playSound(at, Sound.BLOCK_CHAIN_BREAK, SoundCategory.BLOCKS, 0.75f, 0.7f);
        world.playSound(at, Sound.ITEM_ARMOR_EQUIP_GENERIC, SoundCategory.PLAYERS, 0.7f, 0.5f);
        world.playSound(at, Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.85f, 0.75f);
        world.playSound(at, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.BLOCKS, 0.5f, 0.4f);
        world.spawnParticle(Particle.CLOUD, at.clone().add(0, 0.5, 0), 18, 0.6, 0.35, 0.6, 0.03);
        world.spawnParticle(Particle.BLOCK, at.clone().add(0, 0.3, 0), 22, 0.5, 0.3, 0.5, 0.05,
                Material.OAK_PLANKS.createBlockData());
        runLaterIfEnabled(() -> {
            if (at.getWorld() == null) {
                return;
            }
            world.playSound(at, Sound.BLOCK_WOODEN_DOOR_CLOSE, SoundCategory.BLOCKS, 0.7f, 0.55f);
            world.playSound(at, Sound.ENTITY_ITEM_FRAME_REMOVE_ITEM, SoundCategory.BLOCKS, 0.6f, 0.8f);
            world.playSound(at, Sound.BLOCK_BARREL_CLOSE, SoundCategory.BLOCKS, 0.55f, 0.65f);
        }, 3L);
    }

    /** Skip delayed FX when the plugin is shutting down (clearAll / onDisable). */
    private void runLaterIfEnabled(Runnable task, long delayTicks) {
        if (!plugin.isEnabled()) {
            return;
        }
        plugin.getServer().getScheduler().runTaskLater(plugin, task, delayTicks);
    }

    private static ItemStack visualPaper(int customModelData) {
        ItemStack stack = new ItemStack(Material.PAPER);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setCustomModelData(customModelData);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public boolean isAiming(UUID ownerId) {
        DeployedCatapult cat = byOwner.get(ownerId);
        return cat != null && cat.state == State.AIMING;
    }

    /** True when owner is in range and looking at their catapult (or currently aiming). */
    public boolean isOperatingFocus(Player player) {
        if (player == null) {
            return false;
        }
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null) {
            return false;
        }
        if (!inOperateRange(player, cat)) {
            return false;
        }
        return cat.state == State.AIMING || isLookingNearCatapult(player, cat);
    }

    public boolean tryLoad(Player player, ItemStack explosiveItem) {
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null) {
            return false;
        }
        if (!inOperateRange(player, cat)) {
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Too far", SiegeFeedback.DENY), SiegeFeedback.plain(" from your catapult.", SiegeFeedback.DENY)));
            return true;
        }
        if (cat.state != State.IDLE_EMPTY && cat.state != State.RELOADING) {
            if (cat.state == State.IDLE_LOADED) {
                SiegeFeedback.denyMessage(player, "Already loaded — unload or fire first.");
            } else if (cat.state == State.RELOADING) {
                SiegeFeedback.warn(player, SiegeFeedback.bold("Reloading…", SiegeFeedback.WARN));
            } else {
                SiegeFeedback.denyMessage(player, "Cannot load right now.");
            }
            return true;
        }
        if (cat.state == State.RELOADING && System.currentTimeMillis() < cat.reloadUntil) {
            SiegeFeedback.warn(player, SiegeFeedback.bold("Reloading…", SiegeFeedback.WARN));
            return true;
        }
        if (cat.state == State.RELOADING && System.currentTimeMillis() >= cat.reloadUntil) {
            cat.state = State.IDLE_EMPTY;
        }
        Optional<Integer> tierOpt = siegeService.getItems().readCatapultExplosiveTier(explosiveItem);
        if (tierOpt.isEmpty()) {
            return false;
        }
        int tier = tierOpt.get();
        cat.loadedTier = tier;
        cat.state = State.IDLE_LOADED;
        spawnCupExplosive(cat, tier);
        if (player.getGameMode() != GameMode.CREATIVE) {
            explosiveItem.setAmount(explosiveItem.getAmount() - 1);
        }
        World world = cat.frame.getWorld();
        world.playSound(cat.frame.getLocation(), Sound.ITEM_ARMOR_EQUIP_GENERIC, SoundCategory.BLOCKS, 0.8f, 0.9f);
        updateHologram(cat, null);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.plain("Loaded ", SiegeFeedback.SUCCESS),
                SiegeFeedback.label("Explosive " + roman(tier)),
                SiegeFeedback.dash(),
                SiegeFeedback.action("hold right-click"),
                SiegeFeedback.plain(" to aim", SiegeFeedback.SUCCESS)));
        return true;
    }

    public boolean tryUnload(Player player) {
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null) {
            return false;
        }
        if (!inOperateRange(player, cat)) {
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Too far", SiegeFeedback.DENY), SiegeFeedback.plain(" from your catapult.", SiegeFeedback.DENY)));
            return true;
        }
        if (cat.state != State.IDLE_LOADED || cat.loadedTier < 1) {
            SiegeFeedback.denyMessage(player, "Nothing loaded.");
            return true;
        }
        int tier = cat.loadedTier;
        cat.loadedTier = 0;
        cat.state = State.IDLE_EMPTY;
        removeCup(cat);
        giveOrDrop(player, siegeService.getItems().createCatapultExplosive(tier));
        cat.frame.getWorld().playSound(cat.frame.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.7f, 1.1f);
        updateHologram(cat, null);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.plain("Unloaded ", SiegeFeedback.SUCCESS),
                SiegeFeedback.label("Explosive " + roman(tier)),
                SiegeFeedback.plain(".", SiegeFeedback.SUCCESS)));
        return true;
    }

    public boolean tryPickup(Player player) {
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null) {
            return false;
        }
        if (!inOperateRange(player, cat)) {
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Too far", SiegeFeedback.DENY), SiegeFeedback.plain(" from your catapult.", SiegeFeedback.DENY)));
            return true;
        }
        if (cat.state == State.AIMING || cat.state == State.THROWING) {
            SiegeFeedback.denyMessage(player, "Cannot pick up while aiming/firing.");
            return true;
        }
        refundAndRemove(player, cat, true);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS, SiegeFeedback.label("Catapult"), SiegeFeedback.plain(" picked up.", SiegeFeedback.SUCCESS)));
        return true;
    }

    /** Begin or continue Angry Birds aim (hold RMB). */
    /** Begin charge on F, or fire on second F / click while aiming. Requires operate range. */
    public boolean tryToggleCharge(Player player) {
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null) {
            return false;
        }
        long nowTick = plugin.getServer().getCurrentTick();
        // Packet + Bukkit can double-fire — only suppress true duplicates
        if (nowTick - cat.lastToggleTick < 2) {
            return true;
        }
        cat.lastToggleTick = nowTick;

        if (cat.state == State.AIMING) {
            releaseAim(cat);
            return true;
        }
        if (!inOperateRange(player, cat)) {
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Too far", SiegeFeedback.DENY), SiegeFeedback.plain(" from your catapult.", SiegeFeedback.DENY)));
            return true;
        }
        return tryBeginCharge(player);
    }

    /** Fire while aiming (left-click / F). */
    public boolean tryFireIfCharging(Player player) {
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null || cat.state != State.AIMING) {
            return false;
        }
        long nowTick = plugin.getServer().getCurrentTick();
        if (nowTick - cat.lastToggleTick < 2) {
            return true;
        }
        cat.lastToggleTick = nowTick;
        releaseAim(cat);
        return true;
    }

    /**
     * Right-click while aiming: hold RMB to FOV-zoom (Slowness).
     * A temp offhand shield is equipped for hold detection; original offhand is restored after fire/cancel.
     */
    public boolean tryHoldAimZoom(Player player) {
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null || cat.state != State.AIMING) {
            return false;
        }
        cat.zoomModeHold = true;
        cat.zoomHoldUntilTick = plugin.getServer().getCurrentTick() + 10;
        syncAimZoomFov(player, cat);
        return true;
    }

    /** @deprecated use {@link #tryHoldAimZoom(Player)} */
    public boolean tryToggleAimZoom(Player player) {
        return tryHoldAimZoom(player);
    }

    /** Stop hold-zoom (RMB released / aim ended). */
    public void releaseAimZoom(Player player) {
        DeployedCatapult cat = player == null ? null : byOwner.get(player.getUniqueId());
        clearAimZoom(player, cat);
    }

    /** Slowness narrows FOV (vanilla zoom trick). Hidden icon/particles. */
    private void applyAimZoomFov(Player player, boolean zoomedIn) {
        if (player == null) {
            return;
        }
        if (zoomedIn) {
            player.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOWNESS,
                    20 * 60 * 10,
                    ZOOM_SLOWNESS_AMPLIFIER,
                    false,
                    false,
                    false
            ));
            return;
        }
        PotionEffect cur = player.getPotionEffect(PotionEffectType.SLOWNESS);
        if (cur != null && cur.getAmplifier() == ZOOM_SLOWNESS_AMPLIFIER) {
            player.removePotionEffect(PotionEffectType.SLOWNESS);
        }
    }

    private void syncAimZoomFov(Player player, DeployedCatapult cat) {
        if (player == null || cat == null) {
            return;
        }
        boolean hold = player.isBlocking()
                || plugin.getServer().getCurrentTick() <= cat.zoomHoldUntilTick;
        if (hold != cat.aimZoomedIn) {
            cat.aimZoomedIn = hold;
            applyAimZoomFov(player, hold);
        } else if (hold) {
            applyAimZoomFov(player, true);
        }
    }

    private void clearAimZoom(Player player, DeployedCatapult cat) {
        if (cat != null) {
            cat.aimZoomedIn = false;
            cat.zoomHoldUntilTick = 0;
            cat.zoomModeHold = false;
        }
        applyAimZoomFov(player, false);
    }

    /** Start charging (F). Press F again or click to fire. */
    public boolean tryBeginCharge(Player player) {
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null) {
            return false;
        }
        if (!inOperateRange(player, cat)) {
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.bold("Too far", SiegeFeedback.DENY), SiegeFeedback.plain(" from your catapult.", SiegeFeedback.DENY)));
            return true;
        }
        if (cat.state == State.RELOADING) {
            if (System.currentTimeMillis() < cat.reloadUntil) {
                SiegeFeedback.warn(player, SiegeFeedback.bold("Reloading…", SiegeFeedback.WARN));
                return true;
            }
            cat.state = State.IDLE_EMPTY;
        }
        if (cat.state == State.IDLE_EMPTY || cat.loadedTier < 1) {
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Load a ", SiegeFeedback.DENY), SiegeFeedback.label("Catapult Explosive"), SiegeFeedback.plain(" first.", SiegeFeedback.DENY)));
            return true;
        }
        if (cat.state == State.THROWING || cat.state == State.AIMING) {
            return true;
        }
        if (cat.state == State.IDLE_LOADED) {
            cat.state = State.AIMING;
            cat.aimHoldTicks = 0;
            cat.aimZoomedIn = false;
            cat.zoomHoldUntilTick = 0;
            cat.aimYaw = clampAimYaw(cat.facingYaw, player.getLocation().getYaw(), cat.facingYaw);
            cat.aimPitch = player.getLocation().getPitch();
            prepareAimZoomHold(player, cat);
            applyAimCamera(player, cat, true);
            applyAimZoomFov(player, false);
            updateHologram(cat, 0.0);
            cat.frame.getWorld().playSound(cat.frame.getLocation(), Sound.BLOCK_WOODEN_DOOR_CLOSE,
                    SoundCategory.BLOCKS, 0.5f, 0.6f);
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.bold("Aiming", SiegeFeedback.LABEL), SiegeFeedback.dash(), SiegeFeedback.action("hold right-click"), SiegeFeedback.plain(" to zoom"), SiegeFeedback.sep(), SiegeFeedback.action("F/left-click"), SiegeFeedback.plain(" fire"), SiegeFeedback.sep(), SiegeFeedback.action("Shift"), SiegeFeedback.plain(" cancel")));
        }
        return true;
    }

    /** @deprecated use {@link #tryToggleCharge(Player)} (F key). */
    public boolean tryBeginOrContinueAim(Player player) {
        return tryToggleCharge(player);
    }

    public void clearAll() {
        for (UUID id : byOwner.keySet().toArray(new UUID[0])) {
            DeployedCatapult cat = byOwner.remove(id);
            if (cat == null) {
                continue;
            }
            Player owner = plugin.getServer().getPlayer(id);
            refundAndRemove(owner, cat, owner != null && owner.isOnline());
        }
        plantCooldown.clear();
    }

    public Map<UUID, Long> plantCooldownMap() {
        return plantCooldown;
    }

    private void tickAll() {
        int tick = plugin.getServer().getCurrentTick();
        long now = System.currentTimeMillis();
        for (DeployedCatapult cat : byOwner.values().toArray(new DeployedCatapult[0])) {
            // Particle ring every 5 ticks — visual only, no entities
            if (tick % 5 == 0) {
                drawRangeGlow(cat);
            }
            if (tickAbandon(cat, now)) {
                continue;
            }
            if (cat.state == State.RELOADING && System.currentTimeMillis() >= cat.reloadUntil) {
                cat.state = State.IDLE_EMPTY;
                cat.loadedTier = 0;
                updateHologram(cat, null);
            }
            if (cat.state == State.AIMING) {
                cat.aimHoldTicks++;
                Player owner = plugin.getServer().getPlayer(cat.ownerId);
                if (owner == null || !owner.isOnline() || !inOperateRange(owner, cat)) {
                    cancelAim(cat, false);
                    continue;
                }
                // Teleport / shield raise can clear invis — keep camera player hidden every tick
                setAimPlayerHidden(owner, true);
                // Held items still render on invisible players — keep main hand empty
                hideAimMainHand(owner, cat);
                float prevAim = cat.aimYaw;
                cat.aimYaw = clampAimYaw(cat.facingYaw, owner.getLocation().getYaw(), prevAim);
                cat.aimPitch = owner.getLocation().getPitch();
                cat.aimAnchor = zoomCameraFromCatapult(cat);
                lockAimCameraPose(owner, cat);
                syncAimZoomFov(owner, cat);
                // Base stays planted; only the handle/arm yaws within ±60° (120° front)
                double power = computePower(cat, owner);
                applyArmFromLook(cat, owner, prevAim);
                spawnPreview(cat, owner, power);
                updateHologram(cat, power);
                if (cat.aimZoomedIn) {
                    SiegeFeedback.softHint(owner, SiegeFeedback.line(SiegeFeedback.HINT,
                            SiegeFeedback.bold("Zoomed", SiegeFeedback.LABEL), SiegeFeedback.dash(),
                            SiegeFeedback.action("release RMB"), SiegeFeedback.sep(),
                            SiegeFeedback.action("F/left-click"), SiegeFeedback.plain(" fire"),
                            SiegeFeedback.sep(), SiegeFeedback.action("Shift"),
                            SiegeFeedback.plain(" cancel")));
                } else {
                    SiegeFeedback.softHint(owner, SiegeFeedback.line(SiegeFeedback.HINT,
                            SiegeFeedback.bold("Aiming", SiegeFeedback.LABEL), SiegeFeedback.dash(),
                            SiegeFeedback.action("hold right-click"), SiegeFeedback.plain(" to zoom"),
                            SiegeFeedback.sep(), SiegeFeedback.action("F/left-click"),
                            SiegeFeedback.plain(" fire"), SiegeFeedback.sep(),
                            SiegeFeedback.action("Shift"), SiegeFeedback.plain(" cancel")));
                }
            } else {
                // Safety: never leave a stand-body around after aim ends
                if (cat.aimBody != null || cat.aimBodyId != null) {
                    clearAimBody(cat);
                }
                if (cat.state == State.RELOADING) {
                    updateHologram(cat, null);
                } else if (cat.state == State.THROWING) {
                    updateHologram(cat, null);
                } else {
                    updateHologram(cat, null);
                }
            }
        }
    }

    /**
     * @return true if the catapult was despawned
     */
    private boolean tickAbandon(DeployedCatapult cat, long nowMs) {
        int abandonMs = siegeService.getConfig().getCatapultAbandonDespawnMillis();
        if (abandonMs <= 0) {
            return false;
        }
        Player owner = plugin.getServer().getPlayer(cat.ownerId);
        boolean nearby = owner != null
                && owner.isOnline()
                && cat.floor != null
                && owner.getWorld().equals(cat.floor.getWorld())
                && inOperateRange(owner, cat);
        if (nearby) {
            cat.lastNearbyAt = nowMs;
            return false;
        }
        if (cat.lastNearbyAt <= 0L) {
            cat.lastNearbyAt = nowMs;
            return false;
        }
        long away = nowMs - cat.lastNearbyAt;
        if (away < abandonMs) {
            return false;
        }
        // Abandoned — despawn with no refund
        if (cat.state == State.AIMING || cat.state == State.THROWING) {
            cancelAim(cat, false);
        }
        refundAndRemove(owner, cat, false);
        return true;
    }

    private void tickHints() {
        for (DeployedCatapult cat : byOwner.values()) {
            Player owner = plugin.getServer().getPlayer(cat.ownerId);
            if (owner == null || !owner.isOnline() || !inOperateRange(owner, cat)) {
                continue;
            }
            if (!isLookingNearCatapult(owner, cat)) {
                continue;
            }
            if (cat.state == State.AIMING || cat.state == State.THROWING) {
                continue;
            }
            if (cat.state == State.RELOADING && System.currentTimeMillis() < cat.reloadUntil) {
                SiegeFeedback.softHint(owner, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.bold("Reloading…", SiegeFeedback.WARN), SiegeFeedback.sep(), SiegeFeedback.action("Sneak+left-click"), SiegeFeedback.plain(" to pick up")));
            } else if (cat.state == State.IDLE_LOADED) {
                SiegeFeedback.softHint(owner, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.plain("Press "), SiegeFeedback.action("F"), SiegeFeedback.plain(" to charge"), SiegeFeedback.sep(), SiegeFeedback.action("Sneak+right-click"), SiegeFeedback.plain(" to unload"), SiegeFeedback.sep(), SiegeFeedback.action("Sneak+left-click"), SiegeFeedback.plain(" to pick up")));
            } else {
                SiegeFeedback.softHint(owner, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.action("Right-click"), SiegeFeedback.plain(" with "), SiegeFeedback.label("Catapult Explosive"), SiegeFeedback.plain(" to load"), SiegeFeedback.sep(), SiegeFeedback.action("Sneak+left-click"), SiegeFeedback.plain(" to pick up")));
            }
        }
    }

    private void releaseAim(DeployedCatapult cat) {
        Player owner = plugin.getServer().getPlayer(cat.ownerId);
        // Leave camera + stand-body immediately so the player never gets stuck
        endAimCamera(owner, cat);
        if (owner == null || !owner.isOnline()) {
            if (cat.state == State.AIMING) {
                cat.state = cat.loadedTier > 0 ? State.IDLE_LOADED : State.IDLE_EMPTY;
            }
            cat.aimHoldTicks = 0;
            cat.armPull = 0f;
            resetArm(cat);
            updateHologram(cat, null);
            return;
        }
        int min = Math.min(2, siegeService.getConfig().getCatapultAimMinTicks());
        if (cat.aimHoldTicks < min) {
            if (cat.state == State.AIMING) {
                cat.state = cat.loadedTier > 0 ? State.IDLE_LOADED : State.IDLE_EMPTY;
            }
            cat.aimHoldTicks = 0;
            cat.armPull = 0f;
            resetArm(cat);
            updateHologram(cat, null);
            SiegeFeedback.warn(owner, "Aim cancelled.");
            return;
        }
        double power = computePower(cat, owner);
        Location predictedImpact = predictTrajectoryImpact(
                aimArcOrigin(cat),
                velocityFromAim(cat.aimYaw, cat.aimPitch, power)
        );
        if (isWithinOperateRange(cat, predictedImpact)) {
            cancelAim(cat, true);
            SiegeFeedback.denyMessage(owner, SiegeFeedback.line(
                    SiegeFeedback.DENY,
                    SiegeFeedback.bold("Target too close", SiegeFeedback.DENY),
                    SiegeFeedback.dash(),
                    SiegeFeedback.plain("aim beyond the operation ring.", SiegeFeedback.DENY)
            ));
            return;
        }
        cat.state = State.THROWING;
        updateHologram(cat, null);
        int throwTicks = siegeService.getConfig().getCatapultThrowTicks();
        cat.armPull = THROW_ARM_FLING;
        syncArmPose(cat, Math.max(2, throwTicks));
        playLaunchSounds(cat.frame.getLocation(), power);

        final int tier = cat.loadedTier;
        final float yaw = cat.aimYaw;
        final float pitch = cat.aimPitch;
        final double powerFinal = power;
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!byOwner.containsKey(cat.ownerId) || cat.frame == null || !cat.frame.isValid()) {
                return;
            }
            removeCup(cat);
            cat.loadedTier = 0;
            Location launchAt = aimArcOrigin(cat);
            playProjectileReleaseSounds(launchAt, powerFinal);
            launchProjectile(cat, owner, tier, yaw, pitch, powerFinal);
            cat.state = State.RELOADING;
            cat.reloadUntil = System.currentTimeMillis() + siegeService.getConfig().getCatapultReloadMillis();
            cat.aimHoldTicks = 0;
            resetArm(cat);
            updateHologram(cat, null);
            // Ensure stand-body is gone even if something re-spawned mid-throw
            clearAimBody(cat);
            SiegeFeedback.success(owner, SiegeFeedback.line(SiegeFeedback.SUCCESS, SiegeFeedback.bold("Fired!", SiegeFeedback.SUCCESS), SiegeFeedback.plain(" Reloading…", SiegeFeedback.SUCCESS)));
        }, Math.max(1L, throwTicks));
    }

    private void cancelAim(DeployedCatapult cat, boolean keepLoaded) {
        Player owner = plugin.getServer().getPlayer(cat.ownerId);
        endAimCamera(owner, cat);
        if (cat.state == State.AIMING) {
            cat.state = cat.loadedTier > 0 ? State.IDLE_LOADED : State.IDLE_EMPTY;
        }
        cat.aimHoldTicks = 0;
        cat.armPull = 0f;
        resetArm(cat);
        updateHologram(cat, null);
    }

    /** Always tear down camera seat + Mannequin body (fire, cancel, quit, abandon). */
    private void endAimCamera(Player player, DeployedCatapult cat) {
        if (cat == null) {
            return;
        }
        clearAimBody(cat);
        if (player != null) {
            applyAimCamera(player, cat, false);
        } else {
            cat.aimAnchor = null;
            cat.aimStandLoc = null;
            cat.aimZoomedIn = false;
            cat.savedGameMode = null;
            restoreAimMainHand(null, cat);
            restoreAimZoomHold(null, cat);
            clearAimZoom(null, cat);
        }
        // applyAimCamera(false) also clears body; call again in case teleport raced a spawn
        clearAimBody(cat);
    }

    /** Arm snap + siege whoosh on fire. */
    private void playLaunchSounds(Location at, double power) {
        if (at == null || at.getWorld() == null) {
            return;
        }
        World world = at.getWorld();
        float p = (float) clamp01(power);
        world.playSound(at, Sound.ENTITY_IRON_GOLEM_ATTACK, SoundCategory.BLOCKS, 1.15f, 0.45f + p * 0.15f);
        world.playSound(at, Sound.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 0.85f, 0.55f);
        world.playSound(at, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.35f, 0.4f);
        world.playSound(at, Sound.ENTITY_FISHING_BOBBER_THROW, SoundCategory.PLAYERS, 0.9f, 0.5f);
        world.playSound(at, Sound.ITEM_CROSSBOW_SHOOT, SoundCategory.PLAYERS, 1.0f, 0.55f + p * 0.2f);
        world.playSound(at, Sound.ENTITY_WIND_CHARGE_THROW, SoundCategory.PLAYERS, 1.05f, 0.65f + p * 0.25f);
        world.playSound(at, Sound.ENTITY_BREEZE_SHOOT, SoundCategory.PLAYERS, 0.7f, 0.7f);
        world.playSound(at, Sound.ITEM_TRIDENT_THROW, SoundCategory.PLAYERS, 0.55f, 0.75f);
    }

    /** Projectile leaving the cup. */
    private void playProjectileReleaseSounds(Location at, double power) {
        if (at == null || at.getWorld() == null) {
            return;
        }
        World world = at.getWorld();
        float p = (float) clamp01(power);
        world.playSound(at, Sound.ENTITY_WIND_CHARGE_THROW, SoundCategory.PLAYERS, 0.85f, 0.9f + p * 0.2f);
        world.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, SoundCategory.PLAYERS, 0.45f, 0.7f);
        world.playSound(at, Sound.ENTITY_ARROW_SHOOT, SoundCategory.PLAYERS, 0.6f, 0.45f);
        world.spawnParticle(Particle.CLOUD, at, 10, 0.15, 0.1, 0.15, 0.02);
        world.spawnParticle(Particle.CRIT, at, 8, 0.1, 0.1, 0.1, 0.05);
    }

    private void launchProjectile(DeployedCatapult cat, Player owner, int tier, float yaw, float pitch, double power) {
        World world = cat.frame.getWorld();
        Location spawn = aimArcOrigin(cat);
        Vector velocity = velocityFromAim(yaw, pitch, power);

        ItemStack visual = siegeService.getItems().createCatapultExplosive(tier);
        visual.setAmount(1);

        Snowball ball = world.spawn(spawn, Snowball.class, s -> {
            s.setGravity(true);
            s.setShooter(owner);
            s.setItem(visual);
            s.setVelocity(velocity);
            s.getPersistentDataContainer().set(
                    SiegeItems.Keys.SIEGE_ITEM_KIND, PersistentDataType.STRING, PROJECTILE_TAG);
            s.getPersistentDataContainer().set(
                    SiegeItems.Keys.SIEGE_ITEM_ID, PersistentDataType.STRING, owner.getUniqueId().toString());
            s.getPersistentDataContainer().set(
                    SiegeItems.Keys.CATAPULT_EXPLOSIVE_TIER, PersistentDataType.INTEGER, tier);
        });

        startProjectileTrail(ball, spawn, tier);
    }

    /** Burning powder-keg ribbon that follows the shot until impact / max range. */
    private void startProjectileTrail(Snowball ball, Location origin, int tier) {
        if (ball == null || origin == null || !plugin.isEnabled()) {
            return;
        }
        int maxRange = siegeService.getConfig().getCatapultMaxRangeBlocks();
        double maxRangeSq = (double) maxRange * maxRange;
        Color glow = SiegeCatapultExplosiveService.trailColorForTier(tier);
        Particle.DustOptions core = new Particle.DustOptions(glow, 1.45f);
        Particle.DustOptions rim = new Particle.DustOptions(Color.fromRGB(255, 230, 160), 0.95f);
        final int[] tick = {0};

        plugin.getServer().getScheduler().runTaskTimer(plugin, task -> {
            if (!plugin.isEnabled() || !ball.isValid() || ball.isDead()) {
                task.cancel();
                return;
            }
            Location at = ball.getLocation();
            World w = at.getWorld();
            if (w == null) {
                task.cancel();
                return;
            }
            tick[0]++;
            Vector vel = ball.getVelocity();
            Location behind = at.clone().subtract(vel.clone().normalize().multiply(0.35));

            // Dense colored core + hot rim
            w.spawnParticle(Particle.DUST, at, 5, 0.07, 0.07, 0.07, 0.0, core);
            w.spawnParticle(Particle.DUST, behind, 3, 0.12, 0.12, 0.12, 0.0, rim);
            // Ember / smoke wake
            w.spawnParticle(Particle.FLAME, at, 3, 0.05, 0.05, 0.05, 0.008);
            w.spawnParticle(Particle.SMALL_FLAME, behind, 2, 0.08, 0.08, 0.08, 0.01);
            w.spawnParticle(Particle.SMOKE, behind, 2, 0.1, 0.1, 0.1, 0.01);
            w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, behind, 1, 0.06, 0.06, 0.06, 0.0);

            if (tick[0] % 2 == 0) {
                w.spawnParticle(Particle.LAVA, at, 1, 0.02, 0.02, 0.02, 0);
                w.spawnParticle(Particle.CRIT, at, 4, 0.12, 0.12, 0.12, 0.03);
            }
            if (tick[0] % 3 == 0) {
                w.spawnParticle(Particle.END_ROD, at, 1, 0.04, 0.04, 0.04, 0.0);
                w.playSound(at, Sound.BLOCK_FIRE_AMBIENT, SoundCategory.PLAYERS, 0.2f, 1.55f);
            }

            if (at.distanceSquared(origin) > maxRangeSq) {
                ball.remove();
                task.cancel();
            }
        }, 0L, 1L);
    }

    private Vector velocityFromAim(float yaw, float pitch, double power) {
        double speedMin = siegeService.getConfig().getCatapultThrowSpeedMin();
        double speedMax = siegeService.getConfig().getCatapultThrowSpeedMax();
        double speed = speedMin + (speedMax - speedMin) * clamp01(power);
        double arc = siegeService.getConfig().getCatapultArcBoost();
        Location dirLoc = new Location(null, 0, 0, 0, yaw, pitch);
        Vector dir = dirLoc.getDirection().normalize();
        return dir.multiply(speed).add(new Vector(0, arc * (0.35 + 0.65 * clamp01(power)), 0));
    }

    private double computePower(DeployedCatapult cat, Player owner) {
        int max = siegeService.getConfig().getCatapultAimMaxTicks();
        double hold = clamp01((double) cat.aimHoldTicks / (double) max);
        float pitch = owner.getLocation().getPitch();
        // Looking up (negative pitch) = stronger pull, like Angry Birds draw-back
        double pitchFactor = clamp01((-pitch) / 60.0);
        double weight = siegeService.getConfig().getCatapultPitchPowerWeight();
        return clamp01(hold * (1.0 - weight) + pitchFactor * weight);
    }

    private void spawnPreview(DeployedCatapult cat, Player owner, double power) {
        World world = cat.frame.getWorld();
        // Start at the actual animated basket, not the frame/entity center.
        Location start = aimArcOrigin(cat);
        Vector vel = velocityFromAim(cat.aimYaw, owner.getLocation().getPitch(), power);
        Location predictedImpact = predictTrajectoryImpact(start, vel);
        boolean tooClose = isWithinOperateRange(cat, predictedImpact);
        Particle.DustOptions deniedDust = new Particle.DustOptions(Color.fromRGB(255, 70, 70), 1.05f);
        int dots = siegeService.getConfig().getCatapultPreviewDots();
        Location pos = start.clone();
        Vector v = vel.clone();
        for (int i = 0; i < dots; i++) {
            if (tooClose) {
                world.spawnParticle(Particle.DUST, pos, 1, 0, 0, 0, 0, deniedDust);
            } else {
                world.spawnParticle(Particle.CRIT, pos, 1, 0, 0, 0, 0);
            }
            pos.add(v);
            v.setY(v.getY() - GRAVITY);
            if (pos.getBlock().getType().isSolid()) {
                if (tooClose) {
                    world.spawnParticle(Particle.DUST, pos, 8, 0.12, 0.12, 0.12, 0, deniedDust);
                } else {
                    world.spawnParticle(Particle.END_ROD, pos, 2, 0.05, 0.05, 0.05, 0);
                }
                break;
            }
        }
    }

    /** Actual animated basket seat — shared by preview, release effects and projectile spawn. */
    private Location aimArcOrigin(DeployedCatapult cat) {
        return cupWorldLocation(cat);
    }

    /** Simulate the same per-tick gravity used by the preview to find the intended impact. */
    private Location predictTrajectoryImpact(Location start, Vector initialVelocity) {
        if (start == null || start.getWorld() == null) {
            return start;
        }
        Location pos = start.clone();
        Vector velocity = initialVelocity.clone();
        int maxRange = siegeService.getConfig().getCatapultMaxRangeBlocks();
        double maxRangeSq = (double) maxRange * maxRange;
        int maxTicks = Math.max(80, maxRange * 4);
        for (int tick = 0; tick < maxTicks; tick++) {
            pos.add(velocity);
            velocity.setY(velocity.getY() - GRAVITY);
            if (pos.getBlock().getType().isSolid()) {
                return pos;
            }
            if (pos.distanceSquared(start) > maxRangeSq) {
                return pos;
            }
        }
        return pos;
    }

    /** Minimum firing radius uses the same horizontal circle shown by the operation ring. */
    private boolean isWithinOperateRange(DeployedCatapult cat, Location target) {
        if (cat == null || target == null || cat.floor == null
                || target.getWorld() == null || !target.getWorld().equals(cat.floor.getWorld())) {
            return false;
        }
        Location center = cat.floor.getLocation().add(0.5, 1.0, 0.5);
        double dx = target.getX() - center.getX();
        double dz = target.getZ() - center.getZ();
        double range = siegeService.getConfig().getCatapultOperateRange();
        return dx * dx + dz * dz <= range * range;
    }

    private void applyArmFromLook(DeployedCatapult cat, Player owner, float prevAimYaw) {
        if (cat.frame == null || !cat.frame.isValid() || owner == null) {
            return;
        }
        // Minecraft: look up = negative pitch. Map so look up → handle down (+), look down → handle up (−).
        float pitch = owner.getLocation().getPitch();
        float clamped = Math.max(-60f, Math.min(60f, pitch));
        float newPull = (-clamped / 60f) * MAX_ARM_PITCH;
        boolean yawChanged = Math.abs(wrapDegrees(cat.aimYaw - prevAimYaw)) > 0.2f;
        boolean pullChanged = Math.abs(newPull - cat.armPull) > 0.008f;
        cat.armPull = newPull;
        if (!yawChanged && !pullChanged) {
            return;
        }
        syncArmPose(cat, 2);
    }

    private void resetArm(DeployedCatapult cat) {
        if (cat.frame == null || !cat.frame.isValid()) {
            return;
        }
        cat.armPull = 0f;
        cat.aimYaw = cat.facingYaw;
        syncArmPose(cat, 4);
    }

    private static Transformation baseTransform(float facingYaw) {
        return new Transformation(
                new Vector3f(0f, 0f, 0f),
                yawRotation(facingYaw + MODEL_YAW_OFFSET),
                new Vector3f(FRAME_SCALE, FRAME_SCALE, FRAME_SCALE),
                new Quaternionf()
        );
    }

    private static Transformation armTransform(float handleYaw, float armPullRadians) {
        Quaternionf yawQ = yawRotation(handleYaw + MODEL_YAW_OFFSET);
        if (armPullRadians != 0f) {
            yawQ.mul(new Quaternionf().rotateX(armPullRadians));
        }
        return new Transformation(
                new Vector3f(0f, 0f, 0f),
                yawQ,
                new Vector3f(FRAME_SCALE, FRAME_SCALE, FRAME_SCALE),
                new Quaternionf()
        );
    }

    /** Axle is fixed on the planted base (does not turn with aim). */
    private Location axleLocation(Location frameLoc, float plantYaw) {
        Quaternionf yawQ = yawRotation(plantYaw + MODEL_YAW_OFFSET);
        Vector3f axle = new Vector3f(0f, AXLE_LOCAL_Y, 0f);
        yawQ.transform(axle);
        Location at = frameLoc.clone().add(axle.x, axle.y, axle.z);
        // Entity yaw must stay 0 so it does not stack with left_rotation facing
        at.setYaw(0f);
        at.setPitch(0f);
        return at;
    }

    private void syncArmPose(DeployedCatapult cat, int interpTicks) {
        if (cat.arm == null || !cat.arm.isValid() || cat.frame == null || !cat.frame.isValid()) {
            return;
        }
        float handleYaw = cat.state == State.AIMING || cat.state == State.THROWING
                ? cat.aimYaw
                : cat.facingYaw;
        Location axle = axleLocation(cat.frame.getLocation(), cat.facingYaw);
        // Avoid teleporting every tick — that jitters the handle at clamp edges
        if (cat.arm.getLocation().distanceSquared(axle) > 0.0004) {
            cat.arm.setTeleportDuration(Math.max(1, interpTicks));
            cat.arm.teleport(axle);
        }
        cat.arm.setInterpolationDuration(Math.max(1, interpTicks));
        cat.arm.setInterpolationDelay(0);
        cat.arm.setTransformation(armTransform(handleYaw, cat.armPull));
        syncCupPose(cat);
    }

    /** Basket / handle seat in world space (follows animated arm around axle). */
    private Location cupWorldLocation(DeployedCatapult cat) {
        float handleYaw = cat.state == State.AIMING || cat.state == State.THROWING
                ? cat.aimYaw
                : cat.facingYaw;
        Location axle = (cat.arm != null && cat.arm.isValid())
                ? cat.arm.getLocation()
                : axleLocation(cat.frame.getLocation(), cat.facingYaw);
        Quaternionf yawQ = yawRotation(handleYaw + MODEL_YAW_OFFSET);
        if (cat.armPull != 0f) {
            yawQ.mul(new Quaternionf().rotateX(cat.armPull));
        }
        Vector3f local = new Vector3f(0f, CUP_LOCAL_Y, CUP_LOCAL_Z);
        yawQ.transform(local);
        Location at = axle.clone().add(local.x, local.y, local.z);
        at.setYaw(0f);
        at.setPitch(0f);
        return at;
    }

    private Transformation cupTransform(DeployedCatapult cat) {
        float handleYaw = cat.state == State.AIMING || cat.state == State.THROWING
                ? cat.aimYaw
                : cat.facingYaw;
        Quaternionf yawQ = yawRotation(handleYaw + MODEL_YAW_OFFSET);
        if (cat.armPull != 0f) {
            yawQ.mul(new Quaternionf().rotateX(cat.armPull));
        }
        Vector3f local = new Vector3f(0f, CUP_LOCAL_Y, CUP_LOCAL_Z);
        Vector3f translated = yawQ.transform(new Vector3f(local));
        return new Transformation(
                translated,
                yawQ,
                new Vector3f(CUP_SCALE, CUP_SCALE, CUP_SCALE),
                new Quaternionf()
        );
    }

    private void syncCupPose(DeployedCatapult cat) {
        if (cat.cup == null || !cat.cup.isValid()) {
            return;
        }
        Location axle = (cat.arm != null && cat.arm.isValid())
                ? cat.arm.getLocation()
                : axleLocation(cat.frame.getLocation(), cat.facingYaw);
        cat.cup.setTeleportDuration(2);
        cat.cup.teleport(axle);
        cat.cup.setInterpolationDuration(2);
        cat.cup.setTransformation(cupTransform(cat));
    }

    private void spawnCupExplosive(DeployedCatapult cat, int tier) {
        removeCup(cat);
        World world = cat.frame.getWorld();
        ItemStack visual = siegeService.getItems().createCatapultExplosive(tier);
        visual.setAmount(1);
        Location axle = (cat.arm != null && cat.arm.isValid())
                ? cat.arm.getLocation()
                : axleLocation(cat.frame.getLocation(), cat.facingYaw);
        cat.cup = world.spawn(axle, ItemDisplay.class, d -> {
            d.setItemStack(visual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(2);
            d.setTeleportDuration(2);
            d.setTransformation(cupTransform(cat));
            d.setPersistent(false);
        });
    }

    private void removeCup(DeployedCatapult cat) {
        if (cat.cup != null && cat.cup.isValid()) {
            cat.cup.remove();
        }
        cat.cup = null;
    }

    private void refundAndRemove(Player owner, DeployedCatapult cat, boolean giveItems) {
        byOwner.remove(cat.ownerId);
        if (cat.hitbox != null) {
            byHitbox.remove(cat.hitbox.getUniqueId());
        }
        if (owner != null) {
            endAimCamera(owner, cat);
        } else {
            endAimCamera(null, cat);
        }
        Location dropAt = cat.frame != null && cat.frame.isValid()
                ? cat.frame.getLocation()
                : (cat.floor != null ? cat.floor.getLocation().add(0.5, 1, 0.5) : null);
        playDeconstructSounds(dropAt);
        removeCup(cat);
        if (cat.hologram != null && cat.hologram.isValid()) {
            cat.hologram.remove();
        }
        if (cat.arm != null && cat.arm.isValid()) {
            cat.arm.remove();
        }
        if (cat.hitbox != null && cat.hitbox.isValid()) {
            cat.hitbox.remove();
        }
        if (cat.frame != null && cat.frame.isValid()) {
            cat.frame.remove();
        }
        if (giveItems) {
            if (cat.loadedTier >= 1) {
                ItemStack exp = siegeService.getItems().createCatapultExplosive(cat.loadedTier);
                if (owner != null && owner.isOnline()) {
                    giveOrDrop(owner, exp);
                } else if (dropAt != null && dropAt.getWorld() != null) {
                    dropAt.getWorld().dropItemNaturally(dropAt, exp);
                }
            }
            ItemStack engine = siegeService.getItems().createToolItem(SiegeToolType.CATAPULT);
            if (owner != null && owner.isOnline()) {
                giveOrDrop(owner, engine);
            } else if (dropAt != null && dropAt.getWorld() != null) {
                dropAt.getWorld().dropItemNaturally(dropAt, engine);
            }
        }
    }

    /**
     * Light-green operate-range ring on the floor plane.
     * Particles only — no entities, so nothing to click and no interference with other tools.
     */
    private void drawRangeGlow(DeployedCatapult cat) {
        if (cat.floor == null || cat.floor.getWorld() == null) {
            return;
        }
        World world = cat.floor.getWorld();
        double range = siegeService.getConfig().getCatapultOperateRange();
        Location center = cat.floor.getLocation().add(0.5, 1.08, 0.5);
        Particle.DustOptions dust = new Particle.DustOptions(RANGE_GLOW, 1.2f);
        int points = 40;
        for (int i = 0; i < points; i++) {
            double ang = (Math.PI * 2.0 * i) / points;
            world.spawnParticle(
                    Particle.DUST,
                    center.getX() + Math.cos(ang) * range,
                    center.getY(),
                    center.getZ() + Math.sin(ang) * range,
                    1, 0, 0, 0, 0, dust
            );
        }
    }

    private void giveOrDrop(Player player, ItemStack stack) {
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(stack);
        for (ItemStack left : leftover.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), left);
        }
    }

    private boolean isLookingNearCatapult(Player player, DeployedCatapult cat) {
        if (cat.frame == null || !cat.frame.isValid()) {
            return false;
        }
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();
        double range = siegeService.getConfig().getCatapultOperateRange();
        BoundingBox box = visualBounds(cat);
        RayTraceResult hit = box.rayTrace(eye.toVector(), dir, range);
        if (hit != null) {
            return true;
        }
        // Fallback: standing close inside the footprint
        Location feet = cat.frame.getLocation();
        return eye.distanceSquared(feet.clone().add(0, HITBOX_HEIGHT * 0.5, 0)) <= 2.25;
    }

    private static BoundingBox visualBounds(DeployedCatapult cat) {
        Location base = cat.floor.getLocation().add(0.5, 1.0, 0.5);
        double hx = HITBOX_WIDTH * 0.5;
        return new BoundingBox(
                base.getX() - hx,
                base.getY(),
                base.getZ() - hx,
                base.getX() + hx,
                base.getY() + HITBOX_HEIGHT,
                base.getZ() + hx
        );
    }

    private void updateHologram(DeployedCatapult cat, Double chargePower) {
        if (cat.hologram == null || !cat.hologram.isValid()) {
            return;
        }
        Location at = cat.floor.getLocation().add(0.5, 1.0 + HOLO_ABOVE, 0.5);
        cat.hologram.teleport(at);
        cat.hologram.setTransformation(new Transformation(
                new Vector3f(0f, 0f, 0f),
                new AxisAngle4f(),
                new Vector3f(HOLO_SCALE, HOLO_SCALE, HOLO_SCALE),
                new AxisAngle4f()
        ));

        boolean loaded = cat.loadedTier > 0;
        Component loadStatus = Component.text(
                loaded ? "1/1" : "0/1",
                loaded ? NamedTextColor.GREEN : NamedTextColor.GRAY,
                TextDecoration.BOLD
        );

        int abandonMs = siegeService.getConfig().getCatapultAbandonDespawnMillis();
        if (abandonMs > 0 && cat.lastNearbyAt > 0L) {
            Player owner = plugin.getServer().getPlayer(cat.ownerId);
            boolean nearby = owner != null && owner.isOnline()
                    && cat.floor != null
                    && owner.getWorld().equals(cat.floor.getWorld())
                    && inOperateRange(owner, cat);
            if (!nearby) {
                long left = abandonMs - (System.currentTimeMillis() - cat.lastNearbyAt);
                if (left > 0L) {
                    String secs = String.format("%.0fs", left / 1000.0);
                    cat.hologram.text(Component.text()
                            .append(Component.text("ABANDON ", NamedTextColor.RED, TextDecoration.BOLD))
                            .append(Component.text(secs, NamedTextColor.WHITE))
                            .append(Component.newline())
                            .append(loadStatus)
                            .build());
                    return;
                }
            }
        }

        if (cat.state == State.AIMING) {
            cat.hologram.text(Component.text()
                    .append(Component.text("AIMING", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(loadStatus)
                    .build());
            return;
        }
        if (cat.state == State.RELOADING) {
            long leftMs = Math.max(0L, cat.reloadUntil - System.currentTimeMillis());
            double leftSec = leftMs / 1000.0;
            String secs = String.format("%.1fs", leftSec);
            cat.hologram.text(Component.text()
                    .append(Component.text("COOLDOWN ", NamedTextColor.AQUA, TextDecoration.BOLD))
                    .append(Component.text(secs, NamedTextColor.WHITE))
                    .append(Component.newline())
                    .append(loadStatus)
                    .build());
            return;
        }
        if (cat.state == State.THROWING) {
            cat.hologram.text(Component.text()
                    .append(Component.text("FIRING!", NamedTextColor.RED, TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(loadStatus)
                    .build());
            return;
        }
        if (cat.state == State.IDLE_LOADED && loaded) {
            cat.hologram.text(Component.text()
                    .append(Component.text("Press F to fire", NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(loadStatus)
                    .build());
            return;
        }
        // Idle empty — ammo slot only
        cat.hologram.text(loadStatus);
    }

    /**
     * Aim zoom: fly-lock camera behind the catapult (not from player feet).
     * Real player is invisible at the seat; a Mannequin body stays at their feet.
     */
    private void applyAimCamera(Player player, DeployedCatapult cat, boolean enable) {
        if (player == null || cat == null) {
            return;
        }
        if (enable) {
            if (cat.aimStandLoc == null) {
                if (player.getGameMode() == GameMode.SPECTATOR) {
                    player.setGameMode(GameMode.SURVIVAL);
                }
                cat.aimStandLoc = player.getLocation().clone();
                cat.aimAnchor = zoomCameraFromCatapult(cat);
                cat.savedAllowFlight = player.getAllowFlight();
                cat.savedFlying = player.isFlying();
                spawnAimBody(player, cat);
                hideAimMainHand(player, cat);
                setAimPlayerHidden(player, true);
            } else {
                // Keep camera locked to catapult even if plant facing is fixed
                cat.aimAnchor = zoomCameraFromCatapult(cat);
                if (cat.aimBody == null || !cat.aimBody.isValid()) {
                    spawnAimBody(player, cat);
                }
                hideAimMainHand(player, cat);
                setAimPlayerHidden(player, true);
            }
            player.setAllowFlight(true);
            player.setFlying(true);
            lockAimCameraPose(player, cat);
            return;
        }
        Location back = cat.aimStandLoc != null
                ? cat.aimStandLoc.clone()
                : player.getLocation().clone();
        back.setYaw(player.getLocation().getYaw());
        back.setPitch(player.getLocation().getPitch());
        boolean allowFlight = cat.savedAllowFlight;
        boolean flying = cat.savedFlying;
        clearAimBody(cat);
        setAimPlayerHidden(player, false);
        cat.aimAnchor = null;
        cat.aimStandLoc = null;
        cat.aimZoomedIn = false;
        cat.savedGameMode = null;
        restoreAimMainHand(player, cat);
        restoreAimZoomHold(player, cat);
        clearAimZoom(player, cat);
        if (player.getGameMode() == GameMode.SPECTATOR) {
            player.setGameMode(GameMode.SURVIVAL);
        }
        player.teleport(back);
        // Never strip flight from creative/spectator — restoring a survival
        // savedAllowFlight=false leaves creative unable to double-jump fly.
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            player.setAllowFlight(true);
        } else {
            player.setAllowFlight(allowFlight);
            player.setFlying(allowFlight && flying);
        }
    }

    /** Leave a player-skinned Mannequin at the stand location while the camera is elsewhere. */
    private void spawnAimBody(Player player, DeployedCatapult cat) {
        clearAimBody(cat);
        if (player == null || cat.aimStandLoc == null || cat.aimStandLoc.getWorld() == null) {
            return;
        }
        Location at = cat.aimStandLoc.clone();
        Mannequin body = at.getWorld().spawn(at, Mannequin.class, m -> {
            m.setPersistent(false);
            m.setGravity(false);
            m.setAI(false);
            m.setCollidable(false);
            m.setSilent(true);
            m.setInvulnerable(true);
            m.setImmovable(true);
            m.setCanPickupItems(false);
            m.setRemoveWhenFarAway(false);
            m.setInvisible(false);
            m.customName(null);
            m.setCustomNameVisible(false);
            m.setDescription(null);
            m.getPersistentDataContainer().set(AIM_BODY_KEY, PersistentDataType.STRING, cat.ownerId.toString());
        });
        body.setProfile(ResolvableProfile.resolvableProfile(player.getPlayerProfile()));
        body.setSkinParts(SkinParts.allParts());
        if (player.isSneaking() && Mannequin.validPoses().contains(Pose.SNEAKING)) {
            body.setPose(Pose.SNEAKING, true);
        } else if (Mannequin.validPoses().contains(Pose.STANDING)) {
            body.setPose(Pose.STANDING, true);
        }
        copyPlayerGearToBody(player, cat, body);
        cat.aimBody = body;
        cat.aimBodyId = body.getUniqueId();
    }

    private void copyPlayerGearToBody(Player player, DeployedCatapult cat, Mannequin body) {
        EntityEquipment eq = body.getEquipment();
        if (eq == null) {
            return;
        }
        PlayerInventory inv = player.getInventory();
        eq.setHelmet(cloneOrAir(inv.getHelmet()));
        eq.setChestplate(cloneOrAir(inv.getChestplate()));
        eq.setLeggings(cloneOrAir(inv.getLeggings()));
        eq.setBoots(cloneOrAir(inv.getBoots()));
        // Use real gear (may already be swapped for camera hide)
        ItemStack main = cat.aimMainHandSaved && cat.savedAimMainHand != null
                ? cat.savedAimMainHand
                : inv.getItemInMainHand();
        eq.setItemInMainHand(cloneOrAir(main));
        ItemStack off = (cat.zoomOffhandSaved && cat.savedZoomOffhand != null)
                ? cat.savedZoomOffhand
                : inv.getItemInOffHand();
        eq.setItemInOffHand(cloneOrAir(off));
    }

    private static ItemStack cloneOrAir(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return new ItemStack(Material.AIR);
        }
        return stack.clone();
    }

    private void clearAimBody(DeployedCatapult cat) {
        if (cat == null) {
            return;
        }
        Mannequin body = cat.aimBody;
        UUID bodyId = cat.aimBodyId;
        cat.aimBody = null;
        cat.aimBodyId = null;

        if (body != null) {
            forceRemoveAimBody(body);
        }
        if (bodyId != null) {
            Entity byId = Bukkit.getEntity(bodyId);
            if (byId instanceof Mannequin leftover) {
                forceRemoveAimBody(leftover);
            }
        }
        // Sweep orphans tagged for this owner (remove() can fail while immovable)
        Location sweepAt = cat.aimStandLoc != null
                ? cat.aimStandLoc
                : (cat.floor != null ? cat.floor.getLocation().add(0.5, 1, 0.5) : null);
        if (sweepAt != null && sweepAt.getWorld() != null) {
            String ownerKey = cat.ownerId.toString();
            for (Entity nearby : sweepAt.getWorld().getNearbyEntities(sweepAt, 3.0, 3.0, 3.0)) {
                if (!(nearby instanceof Mannequin m)) {
                    continue;
                }
                String tag = m.getPersistentDataContainer().get(AIM_BODY_KEY, PersistentDataType.STRING);
                if (ownerKey.equals(tag)) {
                    forceRemoveAimBody(m);
                }
            }
        }
    }

    private static void forceRemoveAimBody(Mannequin body) {
        if (body == null || !body.isValid()) {
            return;
        }
        try {
            body.setImmovable(false);
            body.setGravity(true);
            body.setAI(false);
        } catch (Exception ignored) {
        }
        body.remove();
    }

    /** Hide the real player at the camera seat; others see only the stand-body Mannequin. */
    private void setAimPlayerHidden(Player player, boolean hidden) {
        if (player == null) {
            return;
        }
        player.setInvisible(hidden);
        player.setCollidable(!hidden);
        // visibleByDefault=false hides the seat body from everyone else even if invis metadata glitches
        player.setVisibleByDefault(!hidden);
        if (hidden) {
            player.addPotionEffect(new PotionEffect(
                    PotionEffectType.INVISIBILITY,
                    PotionEffect.INFINITE_DURATION,
                    0,
                    false,
                    false,
                    false));
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (!other.getUniqueId().equals(player.getUniqueId())) {
                    other.hidePlayer(plugin, player);
                }
            }
        } else {
            player.removePotionEffect(PotionEffectType.INVISIBILITY);
            // Restore default visibility tracking, then show to everyone
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (!other.getUniqueId().equals(player.getUniqueId())) {
                    other.showEntity(plugin, player);
                    other.showPlayer(plugin, player);
                }
            }
        }
    }

    /**
     * While aiming: equip a temp invisible offhand shield for hold-RMB zoom.
     * Whatever was in offhand (including the player's own shield) is saved and swapped back after fire/cancel.
     */
    private void prepareAimZoomHold(Player player, DeployedCatapult cat) {
        if (player == null || cat == null) {
            return;
        }
        if (cat.hitbox != null && cat.hitbox.isValid()) {
            cat.hitbox.setResponsive(false);
        }
        if (cat.zoomOffhandSaved) {
            return;
        }
        ItemStack off = player.getInventory().getItemInOffHand();
        // Always swap — including the player's own shield (so zoom uses the invisible temp one)
        cat.savedZoomOffhand = (off == null || off.getType().isAir())
                ? new ItemStack(Material.AIR)
                : off.clone();
        cat.zoomOffhandSaved = true;
        cat.zoomGaveTempShield = true;
        player.getInventory().setItemInOffHand(createZoomShield());
    }

    /**
     * Invisible players still show held items — stash the selected hotbar slot as air
     * while on the camera seat. Slot is locked until aim ends; item is restored to that slot.
     */
    private void hideAimMainHand(Player player, DeployedCatapult cat) {
        if (player == null || cat == null) {
            return;
        }
        PlayerInventory inv = player.getInventory();
        if (!cat.aimMainHandSaved) {
            cat.aimHeldSlot = inv.getHeldItemSlot();
            ItemStack main = inv.getItem(cat.aimHeldSlot);
            cat.savedAimMainHand = (main == null || main.getType().isAir())
                    ? new ItemStack(Material.AIR)
                    : main.clone();
            cat.aimMainHandSaved = true;
            inv.setItem(cat.aimHeldSlot, new ItemStack(Material.AIR));
            return;
        }
        // Keep locked slot selected and empty (ignore hotbar / packet attempts)
        if (inv.getHeldItemSlot() != cat.aimHeldSlot) {
            inv.setHeldItemSlot(cat.aimHeldSlot);
        }
        ItemStack main = inv.getItem(cat.aimHeldSlot);
        if (main != null && !main.getType().isAir()) {
            inv.setItem(cat.aimHeldSlot, new ItemStack(Material.AIR));
        }
    }

    private void restoreAimMainHand(Player player, DeployedCatapult cat) {
        if (cat == null || !cat.aimMainHandSaved) {
            return;
        }
        if (player != null) {
            PlayerInventory inv = player.getInventory();
            int slot = Math.max(0, Math.min(8, cat.aimHeldSlot));
            ItemStack restore = cat.savedAimMainHand == null
                    ? new ItemStack(Material.AIR)
                    : cat.savedAimMainHand.clone();
            inv.setHeldItemSlot(slot);
            inv.setItem(slot, restore);
        }
        cat.savedAimMainHand = null;
        cat.aimMainHandSaved = false;
        cat.aimHeldSlot = 0;
    }

    private void restoreAimZoomHold(Player player, DeployedCatapult cat) {
        if (cat == null) {
            return;
        }
        if (cat.hitbox != null && cat.hitbox.isValid()) {
            cat.hitbox.setResponsive(true);
        }
        if (player != null && cat.zoomOffhandSaved) {
            ItemStack restore = cat.savedZoomOffhand == null
                    ? new ItemStack(Material.AIR)
                    : cat.savedZoomOffhand.clone();
            player.getInventory().setItemInOffHand(restore);
        }
        cat.savedZoomOffhand = null;
        cat.zoomOffhandSaved = false;
        cat.zoomGaveTempShield = false;
    }

    private static ItemStack createZoomShield() {
        ItemStack shield = new ItemStack(Material.SHIELD);
        ItemMeta meta = shield.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("Catapult Aim", NamedTextColor.DARK_GRAY));
            meta.getPersistentDataContainer().set(ZOOM_SHIELD_KEY, PersistentDataType.BYTE, (byte) 1);
            // Invisible item model (empty geometry) — still a shield so hold-zoom works
            meta.setItemModel(new org.bukkit.NamespacedKey("customore", "zoom_shield"));
            shield.setItemMeta(meta);
        }
        return shield;
    }

    private static boolean isZoomShield(ItemStack stack) {
        if (stack == null || stack.getType() != Material.SHIELD || !stack.hasItemMeta()) {
            return false;
        }
        Byte mark = stack.getItemMeta().getPersistentDataContainer()
                .get(ZOOM_SHIELD_KEY, PersistentDataType.BYTE);
        return mark != null && mark == (byte) 1;
    }

    /** Camera origin = catapult floor center, then pull back + up along plant facing. */
    private static Location zoomCameraFromCatapult(DeployedCatapult cat) {
        Location cam = cat.floor.getLocation().add(0.5, 1.0, 0.5);
        float plantYaw = cat.facingYaw;
        double rad = Math.toRadians(plantYaw);
        cam.add(Math.sin(rad) * ZOOM_BACK_BLOCKS, ZOOM_UP_BLOCKS, -Math.cos(rad) * ZOOM_BACK_BLOCKS);
        cam.setYaw(plantYaw);
        cam.setPitch(18f);
        return cam;
    }

    private void lockAimCameraPose(Player player, DeployedCatapult cat) {
        if (player == null || cat == null || cat.aimAnchor == null) {
            return;
        }
        Location at = cat.aimAnchor.clone();
        at.setYaw(player.getLocation().getYaw());
        at.setPitch(player.getLocation().getPitch());
        if (!player.getAllowFlight()) {
            player.setAllowFlight(true);
        }
        if (!player.isFlying()) {
            player.setFlying(true);
        }
        // Teleport cancels shield raise — skip while holding shield zoom
        if (player.isBlocking() || player.isHandRaised()) {
            return;
        }
        if (player.getLocation().distanceSquared(at) > 0.0001) {
            player.teleport(at);
        }
    }

    public boolean isInOperateRange(Player player) {
        if (player == null) {
            return false;
        }
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null) {
            return false;
        }
        return inOperateRange(player, cat);
    }

    private boolean inOperateRange(Player player, DeployedCatapult cat) {
        if (cat.frame == null || !cat.frame.isValid()) {
            return false;
        }
        double range = siegeService.getConfig().getCatapultOperateRange();
        // While charging in spectator, measure from the stand position (not the zoomed cam)
        Location from = (cat.state == State.AIMING && cat.aimStandLoc != null)
                ? cat.aimStandLoc
                : player.getLocation();
        return from.distanceSquared(cat.frame.getLocation()) <= range * range;
    }

    /** Right-click the Interaction hitbox (matches on-screen size). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHitboxInteract(PlayerInteractEntityEvent event) {
        Entity clicked = event.getRightClicked();
        DeployedCatapult cat = byHitbox.get(clicked.getUniqueId());
        if (cat == null) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (!player.getUniqueId().equals(cat.ownerId)) {
            SiegeFeedback.denyMessage(player, "That is not your catapult.");
            return;
        }
        // Aim cam looks at the engine — RMB hits this hitbox, not air
        if (cat.state == State.AIMING) {
            tryHoldAimZoom(player);
            return;
        }
        ItemStack item = player.getInventory().getItem(event.getHand());
        if (item != null && siegeService.getItems().isCatapultExplosive(item)) {
            tryLoad(player, item);
            return;
        }
        if (player.isSneaking()) {
            tryUnload(player);
            return;
        }
        SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT, SiegeFeedback.plain("Press "), SiegeFeedback.action("F"), SiegeFeedback.plain(" to charge (when in range).")));
    }

    /**
     * While a catapult is planted, F never swaps hands (avoids item bugs).
     * In operate range (or already charging): F charges / fires.
     * Spectator often skips this Bukkit event — DigPacketListener also handles SWAP.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onSwapHandsCharge(org.bukkit.event.player.PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null) {
            return;
        }
        event.setCancelled(true);
        if (cat.state == State.AIMING || inOperateRange(player, cat)) {
            tryToggleCharge(player);
        }
    }

    /** Left-click fires; right-click hold refreshes FOV zoom (Slowness only). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onClickWhileCharging(org.bukkit.event.player.PlayerInteractEvent event) {
        if (event.getHand() != null && event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND
                && event.getHand() != org.bukkit.inventory.EquipmentSlot.OFF_HAND) {
            return;
        }
        Player player = event.getPlayer();
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null || cat.state != State.AIMING) {
            return;
        }
        org.bukkit.event.block.Action action = event.getAction();
        boolean left = action == org.bukkit.event.block.Action.LEFT_CLICK_AIR
                || action == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK;
        boolean right = action == org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                || action == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK;
        if (!left && !right) {
            return;
        }
        if (right) {
            // Do not cancel — temp/player shield must raise for hold-zoom
            tryHoldAimZoom(player);
            return;
        }
        event.setCancelled(true);
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        tryFireIfCharging(player);
    }

    /** Lock hotbar / inventory while aiming so the stashed main-hand item cannot be changed. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAimHotbarChange(PlayerItemHeldEvent event) {
        if (!isAiming(event.getPlayer().getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        DeployedCatapult cat = byOwner.get(event.getPlayer().getUniqueId());
        if (cat != null && cat.aimMainHandSaved) {
            event.getPlayer().getInventory().setHeldItemSlot(cat.aimHeldSlot);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAimInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (!isAiming(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAimInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (!isAiming(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAimDropItem(PlayerDropItemEvent event) {
        if (!isAiming(event.getPlayer().getUniqueId())) {
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAimSwapHands(PlayerSwapHandItemsEvent event) {
        // F is charge/fire while a catapult is planted; never allow hand-swap mid-aim
        if (!isAiming(event.getPlayer().getUniqueId())) {
            return;
        }
        event.setCancelled(true);
    }

    /** Shift cancels aiming. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onSneakCancelAim(org.bukkit.event.player.PlayerToggleSneakEvent event) {
        if (!event.isSneaking()) {
            return;
        }
        Player player = event.getPlayer();
        DeployedCatapult cat = byOwner.get(player.getUniqueId());
        if (cat == null || cat.state != State.AIMING) {
            return;
        }
        cancelAim(cat, false);
        SiegeFeedback.warn(player, "Aim cancelled.");
    }

    /** Sneak + left-click hitbox to pick up. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitboxAttack(EntityDamageByEntityEvent event) {
        DeployedCatapult cat = byHitbox.get(event.getEntity().getUniqueId());
        if (cat == null) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getDamager() instanceof Player player)) {
            return;
        }
        if (!player.getUniqueId().equals(cat.ownerId)) {
            return;
        }
        if (player.isSneaking()) {
            tryPickup(player);
        }
    }

    private boolean isProtectionWall(Block block) {
        if (block == null) {
            return false;
        }
        Optional<String> oreId = com.customore.ore.OreTracker.getOreId(block);
        return oreId.isPresent() && siegeService.getConfig().isProtectionBlockId(oreId.get());
    }

    private static Quaternionf yawRotation(float yawDegrees) {
        float rad = (float) Math.toRadians(-yawDegrees);
        return new Quaternionf().rotateY(rad);
    }

    /** Clamp look yaw to plant facing ±60° (120° frontal arc). */
    /** Plant facing locked to N/E/S/W (0 / 90 / 180 / 270). */
    private static float snapCardinalYaw(float yaw) {
        float n = ((yaw % 360f) + 360f) % 360f;
        int sector = Math.round(n / 90f) % 4;
        return sector * 90f;
    }

    /**
     * Clamp look yaw to plant facing ±60°.
     * When the player looks behind the engine, keep the previous side so the handle
     * does not flip ±60° every tick (that was the shake at far left/right).
     */
    private static float clampAimYaw(float plantYaw, float lookYaw, float previousAimYaw) {
        float delta = wrapDegrees(lookYaw - plantYaw);
        if (Math.abs(delta) > 90f) {
            float prevDelta = wrapDegrees(previousAimYaw - plantYaw);
            delta = prevDelta >= 0f ? AIM_YAW_HALF_ARC : -AIM_YAW_HALF_ARC;
        } else if (delta > AIM_YAW_HALF_ARC) {
            delta = AIM_YAW_HALF_ARC;
        } else if (delta < -AIM_YAW_HALF_ARC) {
            delta = -AIM_YAW_HALF_ARC;
        }
        return plantYaw + delta;
    }

    private static float clampAimYaw(float plantYaw, float lookYaw) {
        return clampAimYaw(plantYaw, lookYaw, plantYaw);
    }

    private static float wrapDegrees(float degrees) {
        float d = degrees % 360f;
        if (d >= 180f) {
            d -= 360f;
        } else if (d < -180f) {
            d += 360f;
        }
        return d;
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static String roman(int tier) {
        return switch (tier) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> String.valueOf(tier);
        };
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Snowball ball)) {
            return;
        }
        String kind = ball.getPersistentDataContainer().get(
                SiegeItems.Keys.SIEGE_ITEM_KIND, PersistentDataType.STRING);
        if (!PROJECTILE_TAG.equals(kind)) {
            return;
        }
        explosives.handleCatapultShotHit(event, ball);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        DeployedCatapult cat = byOwner.get(id);
        if (cat != null) {
            // Keep the planted catapult; only exit aim / restore offhand
            if (cat.state == State.AIMING || cat.aimStandLoc != null || cat.zoomOffhandSaved || cat.aimBody != null) {
                endAimCamera(player, cat);
                if (cat.state == State.AIMING) {
                    cat.state = cat.loadedTier > 0 ? State.IDLE_LOADED : State.IDLE_EMPTY;
                }
                cat.aimHoldTicks = 0;
                cat.armPull = 0f;
                resetArm(cat);
                updateHologram(cat, null);
            }
        }
        plantCooldown.remove(id);
    }

    enum State {
        IDLE_EMPTY,
        IDLE_LOADED,
        AIMING,
        THROWING,
        RELOADING
    }

    static final class DeployedCatapult {
        final UUID ownerId;
        final Block floor;
        final ItemDisplay frame;
        final ItemDisplay arm;
        final Interaction hitbox;
        final TextDisplay hologram;
        /** Plant facing — base never turns after plant. */
        final float facingYaw;
        float armPull;
        ItemDisplay cup;
        State state = State.IDLE_EMPTY;
        int loadedTier;
        int aimHoldTicks;
        /** Handle aim yaw — clamped to facingYaw ±60° while aiming. */
        float aimYaw;
        float aimPitch;
        long reloadUntil;
        /** Flight flags restored after aim zoom. */
        boolean savedAllowFlight;
        boolean savedFlying;
        GameMode savedGameMode;
        /** Aim camera seat (back + up). */
        Location aimAnchor;
        /** Player feet before zoom — restored on fire/cancel. */
        Location aimStandLoc;
        /** Skin dummy left at {@link #aimStandLoc} while the real player is on the aim camera. */
        Mannequin aimBody;
        UUID aimBodyId;
        /** Right-click FOV zoom (Slowness only — camera seat fixed). */
        boolean aimZoomedIn;
        boolean zoomModeHold;
        long zoomHoldUntilTick;
        long lastZoomTick;
        /** Offhand item saved while a temp zoom shield is equipped. */
        ItemStack savedZoomOffhand;
        boolean zoomOffhandSaved;
        boolean zoomGaveTempShield;
        /** Main-hand item stashed while camera player is invisible (held items still render). */
        ItemStack savedAimMainHand;
        boolean aimMainHandSaved;
        /** Hotbar slot that was selected when aim started (restored with the item). */
        int aimHeldSlot;
        /** Last time owner was in operate range (for abandon despawn). */
        long lastNearbyAt;
        long lastToggleTick;

        DeployedCatapult(UUID ownerId, Block floor, ItemDisplay frame, ItemDisplay arm,
                         Interaction hitbox, TextDisplay hologram, float facingYaw) {
            this.ownerId = ownerId;
            this.floor = floor;
            this.frame = frame;
            this.arm = arm;
            this.hitbox = hitbox;
            this.hologram = hologram;
            this.facingYaw = facingYaw;
            this.aimYaw = facingYaw;
        }
    }
}
