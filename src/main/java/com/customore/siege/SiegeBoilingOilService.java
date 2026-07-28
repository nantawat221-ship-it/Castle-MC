package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Placeable boiling-oil cauldron: plant on claim floor, hold RMB to tip → pour → return.
 */
public final class SiegeBoilingOilService implements Listener {

    public enum AnimPhase {
        IDLE,
        CHANNEL,
        TIPPING,
        POURING,
        RETURNING
    }

    public static final class DeployedCauldron {
        final UUID ownerId;
        final UUID claimId;
        final Location baseLoc;
        final float facingYaw;
        UUID displayId;
        UUID hitboxId;
        AnimPhase phase = AnimPhase.IDLE;
        float tipRadians;
        long channelStartedMs;
        long channelLastPulseMs;
        long cooldownUntilMs;
        int animTick;
        int pourPulse;
        long lastIdleFxSlot = -1L;
        long lastChargeFxSlot = -1L;
        BukkitTask task;
        UUID channelPlayerId;

        DeployedCauldron(UUID ownerId, UUID claimId, Location baseLoc, float facingYaw) {
            this.ownerId = ownerId;
            this.claimId = claimId;
            this.baseLoc = baseLoc;
            this.facingYaw = facingYaw;
        }
    }

    private static final class Channel {
        final DeployedCauldron cauldron;
        long startedAtMs;
        long lastPulseMs;

        Channel(DeployedCauldron cauldron, long now) {
            this.cauldron = cauldron;
            this.startedAtMs = now;
            this.lastPulseMs = now;
        }
    }

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<UUID, DeployedCauldron> byDisplay = new ConcurrentHashMap<>();
    private final Map<UUID, DeployedCauldron> byHitbox = new ConcurrentHashMap<>();
    private final List<DeployedCauldron> deployed = new ArrayList<>();
    private final Map<UUID, Channel> channels = new ConcurrentHashMap<>();
    private final Map<UUID, Long> plantCooldown = new ConcurrentHashMap<>();
    private BukkitTask tickTask;

    public SiegeBoilingOilService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
    }

    public void start() {
        stop();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    public void stop() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        channels.clear();
    }

    public void shutdown() {
        stop();
        clearAll(false);
        plantCooldown.clear();
    }

    public void clearAll(boolean returnItem) {
        for (DeployedCauldron c : List.copyOf(deployed)) {
            removeCauldron(c, returnItem ? Bukkit.getPlayer(c.ownerId) : null);
        }
        deployed.clear();
        byDisplay.clear();
        byHitbox.clear();
    }

    public Optional<String> plantDenyReason(Player player, Block floor) {
        if (player == null || floor == null) {
            return Optional.of("Invalid plant.");
        }
        long now = System.currentTimeMillis();
        Long cd = plantCooldown.get(player.getUniqueId());
        if (cd != null && cd > now) {
            return Optional.of("Cauldron plant cooldown · " + ((cd - now + 999) / 1000) + "s");
        }
        Optional<SiegeCore> claimOpt = siegeService.findClaimAt(floor);
        if (claimOpt.isEmpty()) {
            return Optional.of("Plant boiling oil only inside your claim.");
        }
        SiegeCore core = claimOpt.get();
        if (!siegeService.isMember(core, player.getUniqueId())) {
            return Optional.of("Only claim members can plant boiling oil.");
        }
        if (core.getState() == CoreState.DECAYED) {
            return Optional.of("This claim has decayed.");
        }
        if (siegeService.findCoreBlock(floor).isPresent()) {
            return Optional.of("Cannot plant on the Castle Core.");
        }
        if (!floor.getType().isSolid() || floor.getRelative(0, 1, 0).getType().isSolid()) {
            return Optional.of("Plant on open floor.");
        }
        int max = siegeService.getConfig().getBoilingOilMaxPerPlayer();
        int count = 0;
        for (DeployedCauldron c : deployed) {
            if (c.ownerId.equals(player.getUniqueId())) {
                count++;
            }
        }
        if (count >= max) {
            return Optional.of("Max " + max + " boiling oil cauldrons.");
        }
        Location at = floor.getLocation().add(0.5, 1.0, 0.5);
        for (DeployedCauldron c : deployed) {
            if (c.baseLoc.getWorld() != null
                    && c.baseLoc.getWorld().equals(at.getWorld())
                    && c.baseLoc.distanceSquared(at) < 1.1) {
                return Optional.of("A cauldron is already here.");
            }
        }
        return Optional.empty();
    }

    public boolean tryPlant(Player player, Block floor, ItemStack item, EquipmentSlot hand) {
        Optional<String> deny = plantDenyReason(player, floor);
        if (deny.isPresent()) {
            SiegeFeedback.deny(player, floor.getLocation(), deny.get());
            return false;
        }
        if (!siegeService.consumeSupplyForPlant(player, "boiling_oil")) {
            return false;
        }
        SiegeCore core = siegeService.findClaimAt(floor).orElseThrow();
        World world = floor.getWorld();
        // Sit 9/16 above floor top (was 7/16 + 2/16), then 3/16 forward along pour facing
        double yOff = 1.0 + (9.0 / 16.0);
        float facing = snapCardinalYaw(player.getLocation().getYaw());
        Location base = floor.getLocation().add(0.5, yOff, 0.5);
        Vector front = yawDirection(facing).multiply(3.0 / 16.0);
        base.add(front);
        base.setYaw(0f);
        base.setPitch(0f);

        ItemStack visual = plantedVisual();
        ItemDisplay display = world.spawn(base, ItemDisplay.class, d -> {
            d.setItemStack(visual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setPersistent(false);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(2);
            d.setTeleportDuration(2);
            d.setBrightness(new Display.Brightness(12, 12));
            d.setGlowColorOverride(Color.fromRGB(255, 120, 40));
            d.setTransformation(idleTransform(facing, 0f));
        });

        Interaction hitbox = world.spawn(base.clone().add(0, -0.2, 0), Interaction.class, i -> {
            i.setPersistent(false);
            i.setInteractionWidth(1.2f);
            i.setInteractionHeight(1.35f);
            i.setResponsive(true);
        });

        DeployedCauldron pot = new DeployedCauldron(
                player.getUniqueId(), core.getId(), base.clone(), facing);
        pot.displayId = display.getUniqueId();
        pot.hitboxId = hitbox.getUniqueId();
        deployed.add(pot);
        byDisplay.put(display.getUniqueId(), pot);
        byHitbox.put(hitbox.getUniqueId(), pot);

        if (siegeService.getConfig().isBoilingOilConsumeOnPlace()) {
            consumeOne(player, item, hand);
        }
        int plantCd = siegeService.getConfig().getBoilingOilPlantCooldownMillis();
        if (plantCd > 0) {
            plantCooldown.put(player.getUniqueId(), System.currentTimeMillis() + plantCd);
        }

        world.playSound(base, Sound.BLOCK_ANVIL_PLACE, SoundCategory.BLOCKS, 0.55f, 0.75f);
        world.playSound(base, Sound.BLOCK_LAVA_AMBIENT, SoundCategory.BLOCKS, 0.35f, 1.2f);
        world.spawnParticle(Particle.LAVA, base.clone().add(0, 0.55, 0), 6, 0.2, 0.1, 0.2, 0.01);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.label("Boiling Oil"),
                SiegeFeedback.plain(" cauldron planted", SiegeFeedback.SUCCESS),
                SiegeFeedback.dash(),
                SiegeFeedback.plain("hold RMB to pour", SiegeFeedback.HINT)));
        return true;
    }

    private ItemStack plantedVisual() {
        ItemStack stack = new ItemStack(Material.PAPER);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setCustomModelData(siegeService.getConfig().getBoilingOilPlantedCmd());
            meta.setDisplayName("§6Boiling Oil Cauldron");
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private void consumeOne(Player player, ItemStack item, EquipmentSlot hand) {
        if (item == null) {
            return;
        }
        int amt = item.getAmount();
        if (amt <= 1) {
            if (hand == EquipmentSlot.OFF_HAND) {
                player.getInventory().setItemInOffHand(null);
            } else {
                player.getInventory().setItemInMainHand(null);
            }
        } else {
            item.setAmount(amt - 1);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onHitboxInteract(PlayerInteractAtEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Entity clicked = event.getRightClicked();
        DeployedCauldron pot = byHitbox.get(clicked.getUniqueId());
        if (pot == null) {
            pot = byDisplay.get(clicked.getUniqueId());
        }
        if (pot == null) {
            return;
        }
        event.setCancelled(true);
        pulseOperate(event.getPlayer(), pot);
    }

    /** Left-click / attack the interaction hitbox while sneaking → retrieve. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onHitboxAttack(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player)) {
            return;
        }
        DeployedCauldron pot = byHitbox.get(event.getEntity().getUniqueId());
        if (pot == null) {
            pot = byDisplay.get(event.getEntity().getUniqueId());
        }
        if (pot == null) {
            return;
        }
        event.setCancelled(true);
        if (player.isSneaking()) {
            tryRetrieve(player, pot);
        } else {
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.action("Sneak + left-click"),
                    SiegeFeedback.plain(" to retrieve the cauldron.")));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onInteractPulse(PlayerInteractEvent event) {
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        Player player = event.getPlayer();

        // Sneak + left-click retrieve (air/block look-at fallback)
        if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
            if (!player.isSneaking()) {
                return;
            }
            Optional<DeployedCauldron> looked = findLookedCauldron(player, 5.5);
            if (looked.isEmpty()) {
                return;
            }
            event.setCancelled(true);
            event.setUseItemInHand(Event.Result.DENY);
            event.setUseInteractedBlock(Event.Result.DENY);
            tryRetrieve(player, looked.get());
            return;
        }

        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        // Holding the item = plant on block, not pour
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (siegeService.getItems().readToolType(hand).filter(t -> t == SiegeToolType.BOILING_OIL).isPresent()) {
            if (action == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                Block floor = event.getClickedBlock();
                if (event.getBlockFace() != null && event.getBlockFace().getModY() < 0) {
                    floor = floor.getRelative(0, -1, 0);
                }
                tryPlant(player, floor, hand, EquipmentSlot.HAND);
                return;
            }
            if (action == Action.RIGHT_CLICK_AIR) {
                event.setCancelled(true);
                SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                        SiegeFeedback.action("Right-click"),
                        SiegeFeedback.plain(" floor in your claim to plant the cauldron.")));
                return;
            }
        }

        // Empty hand / other: look for nearby cauldron to pour (never retrieve on RMB)
        Optional<DeployedCauldron> looked = findLookedCauldron(player, 5.5);
        if (looked.isEmpty()) {
            return;
        }
        event.setCancelled(true);
        event.setUseItemInHand(Event.Result.DENY);
        event.setUseInteractedBlock(Event.Result.DENY);
        pulseOperate(player, looked.get());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        channels.remove(event.getPlayer().getUniqueId());
    }

    /** Snap yaw to N/E/S/W (0 / 90 / 180 / 270). */
    private static float snapCardinalYaw(float yaw) {
        float y = yaw % 360f;
        if (y < 0f) {
            y += 360f;
        }
        int sector = Math.round(y / 90f) % 4;
        if (sector < 0) {
            sector += 4;
        }
        return sector * 90f;
    }

    private void pulseOperate(Player player, DeployedCauldron pot) {
        if (pot.phase != AnimPhase.IDLE && pot.phase != AnimPhase.CHANNEL) {
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.plain("Cauldron is pouring…")));
            return;
        }
        long now = System.currentTimeMillis();
        if (pot.cooldownUntilMs > now) {
            long left = (pot.cooldownUntilMs - now + 999) / 1000;
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.DENY,
                    SiegeFeedback.plain("Wait for heating up · " + left + "s")));
            return;
        }
        Optional<SiegeCore> claim = siegeService.getCore(pot.claimId);
        if (claim.isEmpty() || !siegeService.isMember(claim.get(), player.getUniqueId())) {
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.DENY,
                    SiegeFeedback.plain("Only claim members can pour.")));
            return;
        }

        Channel ch = channels.get(player.getUniqueId());
        if (ch == null || ch.cauldron != pot) {
            ch = new Channel(pot, now);
            channels.put(player.getUniqueId(), ch);
            pot.phase = AnimPhase.CHANNEL;
            pot.channelPlayerId = player.getUniqueId();
            pot.channelStartedMs = now;
            player.getWorld().playSound(pot.baseLoc, Sound.BLOCK_BREWING_STAND_BREW,
                    SoundCategory.BLOCKS, 0.5f, 0.7f);
            SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                    SiegeFeedback.plain("Tilting… keep holding")));
        }
        ch.lastPulseMs = now;
        pot.channelLastPulseMs = now;
    }

    private void tryRetrieve(Player player, DeployedCauldron pot) {
        Optional<SiegeCore> claim = siegeService.getCore(pot.claimId);
        if (claim.isEmpty() || !siegeService.isMember(claim.get(), player.getUniqueId())) {
            SiegeFeedback.deny(player, pot.baseLoc, "Only claim members can retrieve.");
            return;
        }
        if (pot.phase != AnimPhase.IDLE) {
            SiegeFeedback.deny(player, pot.baseLoc, "Wait until the cauldron finishes pouring.");
            return;
        }
        removeCauldron(pot, player);
        SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                SiegeFeedback.label("Boiling Oil"),
                SiegeFeedback.plain(" retrieved.")));
    }

    private void removeCauldron(DeployedCauldron pot, Player returnTo) {
        if (pot == null) {
            return;
        }
        channels.entrySet().removeIf(e -> e.getValue().cauldron == pot);
        deployed.remove(pot);
        if (pot.displayId != null) {
            byDisplay.remove(pot.displayId);
            Entity e = Bukkit.getEntity(pot.displayId);
            if (e != null) {
                e.remove();
            }
        }
        if (pot.hitboxId != null) {
            byHitbox.remove(pot.hitboxId);
            Entity e = Bukkit.getEntity(pot.hitboxId);
            if (e != null) {
                e.remove();
            }
        }
        if (pot.task != null) {
            pot.task.cancel();
            pot.task = null;
        }
        if (returnTo != null && returnTo.isOnline()) {
            ItemStack give = siegeService.getItems().createToolItem(SiegeToolType.BOILING_OIL);
            Map<Integer, ItemStack> overflow = returnTo.getInventory().addItem(give);
            for (ItemStack left : overflow.values()) {
                returnTo.getWorld().dropItemNaturally(returnTo.getLocation(), left);
            }
            siegeService.refundSupplyForPickup(returnTo, "boiling_oil");
        }
    }

    private Optional<DeployedCauldron> findLookedCauldron(Player player, double range) {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        DeployedCauldron best = null;
        double bestDot = 0.82;
        double rangeSq = range * range;
        for (DeployedCauldron pot : deployed) {
            if (pot.baseLoc.getWorld() == null || !pot.baseLoc.getWorld().equals(player.getWorld())) {
                continue;
            }
            if (pot.baseLoc.distanceSquared(eye) > rangeSq) {
                continue;
            }
            Vector to = pot.baseLoc.clone().add(0, 0.4, 0).toVector().subtract(eye.toVector());
            double dist = to.length();
            if (dist < 0.01) {
                continue;
            }
            double dot = to.normalize().dot(dir);
            if (dot > bestDot) {
                bestDot = dot;
                best = pot;
            }
        }
        return Optional.ofNullable(best);
    }

    private void tickAll() {
        long now = System.currentTimeMillis();
        int holdMs = siegeService.getConfig().getBoilingOilHoldMillis();
        int timeoutMs = Math.max(200, siegeService.getConfig().getBoilingOilHoldTimeoutMillis());

        // Channel progress
        for (Iterator<Map.Entry<UUID, Channel>> it = channels.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Channel> entry = it.next();
            Channel ch = entry.getValue();
            DeployedCauldron pot = ch.cauldron;
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline() || pot.phase != AnimPhase.CHANNEL) {
                if (pot.phase == AnimPhase.CHANNEL) {
                    pot.phase = AnimPhase.IDLE;
                    pot.channelPlayerId = null;
                }
                it.remove();
                continue;
            }
            if (now - ch.lastPulseMs > timeoutMs) {
                pot.phase = AnimPhase.IDLE;
                pot.channelPlayerId = null;
                it.remove();
                SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.DENY,
                        SiegeFeedback.plain("Pour cancelled.")));
                continue;
            }
            spawnChargeFx(pot);
            if (now - ch.startedAtMs >= holdMs) {
                it.remove();
                beginTip(pot, player);
            }
        }

        // Animation + idle lit FX
        for (DeployedCauldron pot : List.copyOf(deployed)) {
            if (pot.phase == AnimPhase.IDLE || pot.phase == AnimPhase.CHANNEL) {
                idleLitFx(pot);
            }
            tickAnim(pot);
        }
    }

    /** Fire under the cauldron fire-bed (bottom). */
    private void idleLitFx(DeployedCauldron pot) {
        World w = pot.baseLoc.getWorld();
        if (w == null) {
            return;
        }
        // ~2.5 times per second at the pot bottom
        long slot = System.currentTimeMillis() / 400L;
        if (slot == pot.lastIdleFxSlot) {
            return;
        }
        pot.lastIdleFxSlot = slot;
        // Model fire_bed sits near display origin + small Y
        Location under = pot.baseLoc.clone().add(0, 0.05, 0);
        w.spawnParticle(Particle.FLAME, under, 2, 0.12, 0.02, 0.12, 0.003);
        w.spawnParticle(Particle.SMALL_FLAME, under, 1, 0.1, 0.02, 0.1, 0.002);
        if (Math.random() < 0.35) {
            w.spawnParticle(Particle.SMOKE, under, 1, 0.08, 0.04, 0.08, 0.005);
        }
    }

    private void spawnChargeFx(DeployedCauldron pot) {
        World w = pot.baseLoc.getWorld();
        if (w == null) {
            return;
        }
        // Once every 8 ticks while heating — not a per-tick firestorm
        long slot = System.currentTimeMillis() / 400L;
        if (slot == pot.lastChargeFxSlot) {
            return;
        }
        pot.lastChargeFxSlot = slot;
        Location lip = pourLip(pot, pot.tipRadians);
        w.spawnParticle(Particle.DRIPPING_LAVA, lip, 1, 0.06, 0.02, 0.06, 0);
        w.spawnParticle(Particle.FLAME, pot.baseLoc.clone().add(0, 0.15, 0), 1, 0.06, 0.03, 0.06, 0.002);
    }

    private void beginTip(DeployedCauldron pot, Player player) {
        pot.phase = AnimPhase.TIPPING;
        pot.animTick = 0;
        pot.tipRadians = 0f;
        pot.pourPulse = 0;
        pot.channelPlayerId = null;
        World w = pot.baseLoc.getWorld();
        if (w != null) {
            w.playSound(pot.baseLoc, Sound.BLOCK_IRON_TRAPDOOR_OPEN, SoundCategory.BLOCKS, 0.7f, 0.55f);
            w.playSound(pot.baseLoc, Sound.ITEM_BUCKET_FILL_LAVA, SoundCategory.BLOCKS, 0.45f, 0.8f);
        }
        if (player != null) {
            SiegeFeedback.success(player, SiegeFeedback.line(SiegeFeedback.SUCCESS,
                    SiegeFeedback.bold("Pour!", SiegeFeedback.SUCCESS)));
        }
    }

    private void tickAnim(DeployedCauldron pot) {
        if (pot.phase == AnimPhase.IDLE || pot.phase == AnimPhase.CHANNEL) {
            return;
        }
        int tipTicks = Math.max(1, siegeService.getConfig().getBoilingOilTipTicks());
        int pourTicks = Math.max(1, siegeService.getConfig().getBoilingOilPourTicks());
        int returnTicks = Math.max(1, siegeService.getConfig().getBoilingOilReturnTicks());
        float tipAngle = (float) Math.toRadians(siegeService.getConfig().getBoilingOilTipAngleDegrees());

        pot.animTick++;
        ItemDisplay display = findDisplay(pot);
        if (display == null || !display.isValid()) {
            removeCauldron(pot, null);
            return;
        }

        if (pot.phase == AnimPhase.TIPPING) {
            float t = Math.min(1f, pot.animTick / (float) tipTicks);
            pot.tipRadians = tipAngle * smooth(t);
            applyTransform(display, pot);
            if (pot.animTick % 2 == 0) {
                dripWhileTip(pot);
            }
            if (t >= 1f) {
                pot.phase = AnimPhase.POURING;
                pot.animTick = 0;
                pot.pourPulse = 0;
                World w = pot.baseLoc.getWorld();
                if (w != null) {
                    w.playSound(pot.baseLoc, Sound.ITEM_BUCKET_EMPTY_LAVA, SoundCategory.BLOCKS, 1.0f, 0.55f);
                    w.playSound(pot.baseLoc, Sound.BLOCK_LAVA_POP, SoundCategory.BLOCKS, 0.8f, 0.9f);
                }
            }
            return;
        }

        if (pot.phase == AnimPhase.POURING) {
            pot.tipRadians = tipAngle;
            applyTransform(display, pot);
            int interval = Math.max(1, siegeService.getConfig().getBoilingOilPulseIntervalTicks());
            if (pot.animTick % interval == 0) {
                pourPulse(pot, pot.pourPulse++);
            }
            if (pot.animTick >= pourTicks) {
                pot.phase = AnimPhase.RETURNING;
                pot.animTick = 0;
                World w = pot.baseLoc.getWorld();
                if (w != null) {
                    w.playSound(pot.baseLoc, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.BLOCKS, 0.65f, 0.7f);
                }
            }
            return;
        }

        if (pot.phase == AnimPhase.RETURNING) {
            float t = Math.min(1f, pot.animTick / (float) returnTicks);
            pot.tipRadians = tipAngle * (1f - smooth(t));
            applyTransform(display, pot);
            if (t >= 1f) {
                pot.tipRadians = 0f;
                pot.phase = AnimPhase.IDLE;
                pot.animTick = 0;
                applyTransform(display, pot);
                long cd = siegeService.getConfig().getBoilingOilCooldownMillis();
                pot.cooldownUntilMs = System.currentTimeMillis() + cd;
                World w = pot.baseLoc.getWorld();
                if (w != null) {
                    w.playSound(pot.baseLoc, Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.BLOCKS, 0.35f, 0.6f);
                    w.spawnParticle(Particle.SMOKE, pot.baseLoc.clone().add(0, 0.7, 0), 8, 0.2, 0.15, 0.2, 0.01);
                }
            }
        }
    }

    private void dripWhileTip(DeployedCauldron pot) {
        World w = pot.baseLoc.getWorld();
        if (w == null) {
            return;
        }
        Location lip = pourLip(pot, pot.tipRadians);
        Vector forward = yawDirection(pot.facingYaw);
        w.spawnParticle(Particle.DRIPPING_LAVA, lip, 6, 0.05, 0.02, 0.05, 0);
        w.spawnParticle(Particle.FALLING_LAVA, lip, 8, 0.08, 0.05, 0.08, 0.02);
        w.spawnParticle(Particle.FLAME, lip.clone().add(forward.clone().multiply(0.2)), 4, 0.08, 0.1, 0.08, 0.01);
        // Continuous stream line down from spout
        for (int i = 0; i < 4; i++) {
            Location drop = lip.clone().add(forward.clone().multiply(0.15 * i)).add(0, -0.25 * i, 0);
            w.spawnParticle(Particle.LAVA, drop, 1, 0.02, 0.02, 0.02, 0);
        }
    }

    private void pourPulse(DeployedCauldron pot, int pulseIndex) {
        World w = pot.baseLoc.getWorld();
        if (w == null) {
            return;
        }
        Location lip = pourLip(pot, pot.tipRadians);
        double radius = siegeService.getConfig().getBoilingOilRadius();
        double rangeDown = siegeService.getConfig().getBoilingOilRangeDown();
        double dmg = siegeService.getConfig().getBoilingOilDamagePerPulse();
        int fireTicks = siegeService.getConfig().getBoilingOilFireTicks();
        int slowAmp = siegeService.getConfig().getBoilingOilSlowAmplifier();
        int slowTicks = siegeService.getConfig().getBoilingOilSlowTicks();
        Optional<SiegeCore> claim = siegeService.getCore(pot.claimId);
        Player owner = Bukkit.getPlayer(pot.ownerId);

        Vector forward = yawDirection(pot.facingYaw);
        // Thick pour stream from spout
        for (int i = 0; i < 6; i++) {
            Location drop = lip.clone()
                    .add(forward.clone().multiply(0.12 + i * 0.18))
                    .add(0, -0.35 * i, 0);
            w.spawnParticle(Particle.FALLING_LAVA, drop, 3, 0.05, 0.05, 0.05, 0);
            w.spawnParticle(Particle.FLAME, drop, 2, 0.04, 0.04, 0.04, 0.01);
        }

        Location splash = lip.clone().add(forward.clone().multiply(0.45 + pulseIndex * 0.12));
        splash.add(0, -Math.min(rangeDown, 0.6 + pulseIndex * 0.65), 0);

        w.spawnParticle(Particle.LAVA, splash, 22, radius * 0.45, 0.4, radius * 0.45, 0.02);
        w.spawnParticle(Particle.FLAME, splash, 28, radius * 0.55, 0.45, radius * 0.55, 0.02);
        w.spawnParticle(Particle.SMOKE, splash, 12, radius * 0.4, 0.3, radius * 0.4, 0.01);
        w.spawnParticle(Particle.FALLING_LAVA, lip, 14, 0.12, 0.08, 0.12, 0.03);
        if (pulseIndex % 2 == 0) {
            w.playSound(splash, Sound.BLOCK_LAVA_POP, SoundCategory.BLOCKS, 0.85f, 0.85f);
            w.playSound(splash, Sound.BLOCK_FIRE_AMBIENT, SoundCategory.BLOCKS, 0.5f, 1.05f);
            w.playSound(lip, Sound.ITEM_BUCKET_EMPTY_LAVA, SoundCategory.BLOCKS, 0.35f, 1.2f);
        }

        for (Entity entity : w.getNearbyEntities(splash, radius, Math.max(1.2, rangeDown * 0.4), radius)) {
            if (!(entity instanceof LivingEntity living) || living.isDead()) {
                continue;
            }
            if (living instanceof Player target) {
                if (claim.isPresent() && siegeService.isMember(claim.get(), target.getUniqueId())) {
                    continue;
                }
                if (target.getUniqueId().equals(pot.ownerId)) {
                    continue;
                }
            }
            if (living.getLocation().getY() > pot.baseLoc.getY() + 1.2) {
                continue;
            }
            if (owner != null) {
                living.damage(dmg, owner);
            } else {
                living.damage(dmg);
            }
            if (fireTicks > 0) {
                living.setFireTicks(Math.max(living.getFireTicks(), fireTicks));
            }
            if (slowTicks > 0) {
                living.addPotionEffect(new PotionEffect(
                        PotionEffectType.SLOWNESS, slowTicks, slowAmp, false, true, true));
            }
        }
    }

    /** Lip of the cauldron in world space given tip angle around local +X (tip forward). */
    private Location pourLip(DeployedCauldron pot, float tipRadians) {
        // Model lip roughly at local (0, 0.55, 0.35) before tip; tip rotates around X toward +Z local
        Quaternionf yawQ = yawRotation(pot.facingYaw);
        Vector3f local = new Vector3f(0f, 0.55f, 0.38f);
        new Quaternionf().rotateX(tipRadians).transform(local);
        yawQ.transform(local);
        return pot.baseLoc.clone().add(local.x, local.y, local.z);
    }

    private static float smooth(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    private void applyTransform(ItemDisplay display, DeployedCauldron pot) {
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(2);
        display.setTransformation(idleTransform(pot.facingYaw, pot.tipRadians));
    }

    /**
     * Yaw to face pour direction, then tip around local X (forward pour over the rim).
     */
    private static Transformation idleTransform(float facingYaw, float tipRadians) {
        Quaternionf yawQ = yawRotation(facingYaw);
        Quaternionf tipQ = new Quaternionf().rotateX(tipRadians);
        Quaternionf left = yawQ.mul(tipQ, new Quaternionf());
        float scale = 1.15f;
        return new Transformation(
                new Vector3f(0f, 0f, 0f),
                left,
                new Vector3f(scale, scale, scale),
                new Quaternionf()
        );
    }

    private static Quaternionf yawRotation(float yawDegrees) {
        // Match catapult-style: Minecraft yaw → JOML Y rotation
        float rad = (float) Math.toRadians(-yawDegrees);
        return new Quaternionf().rotateY(rad);
    }

    private static Vector yawDirection(float yawDegrees) {
        double rad = Math.toRadians(yawDegrees);
        return new Vector(-Math.sin(rad), 0, Math.cos(rad));
    }

    private ItemDisplay findDisplay(DeployedCauldron pot) {
        if (pot.displayId == null) {
            return null;
        }
        Entity e = Bukkit.getEntity(pot.displayId);
        return e instanceof ItemDisplay d ? d : null;
    }
}
