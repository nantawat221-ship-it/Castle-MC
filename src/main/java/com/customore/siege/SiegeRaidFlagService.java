package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Declared raid lifecycle. Sessions intentionally do not survive a restart; core cooldowns do. */
public final class SiegeRaidFlagService implements Listener {
    public enum State { WARMUP, ACTIVE }

    public record RaidSession(UUID coreId, UUID planterId, int tier, Location flagLocation,
                              long maxHp, long hp, long startedAt, long activeUntil, State state,
                              UUID displayId, UUID hitboxId) {
        RaidSession withHp(long value) {
            return new RaidSession(coreId, planterId, tier, flagLocation, maxHp, value, startedAt, activeUntil, state,
                    displayId, hitboxId);
        }

        RaidSession activate(long until) {
            return new RaidSession(coreId, planterId, tier, flagLocation, maxHp, hp, startedAt, until, State.ACTIVE,
                    displayId, hitboxId);
        }
    }

    /** Decorative plant — wilderness / own claim. No raid effect. */
    private record DecorFlag(UUID ownerId, int tier, Location flagLocation, UUID displayId, UUID hitboxId) {
    }

    private final CustomOrePlugin plugin;
    private final SiegeService siege;
    private final SiegeConfig config;
    private final Map<UUID, RaidSession> sessions = new HashMap<>();
    private final List<DecorFlag> decorFlags = new ArrayList<>();
    private BukkitTask ticker;

    public SiegeRaidFlagService(CustomOrePlugin plugin, SiegeService siege) {
        this.plugin = plugin;
        this.siege = siege;
        this.config = siege.getConfig();
    }

    public void start() {
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    public void stop() {
        if (ticker != null) ticker.cancel();
        for (RaidSession session : sessions.values()) {
            removeFlag(session.flagLocation, session.displayId, session.hitboxId);
        }
        sessions.clear();
        for (DecorFlag decor : List.copyOf(decorFlags)) {
            removeFlag(decor.flagLocation, decor.displayId, decor.hitboxId);
        }
        decorFlags.clear();
    }

    public boolean isAssaultAllowed(Player player, SiegeCore core) {
        return player != null && isAssaultAllowed(player.getUniqueId(), core);
    }

    public boolean isAssaultAllowed(UUID playerId, SiegeCore core) {
        if (!config.isProgressionEnabled()) return true;
        RaidSession session = core == null ? null : sessions.get(core.getId());
        return session != null && session.state == State.ACTIVE && isDeclaringTeam(playerId, session);
    }

    public boolean isDeclaringTeam(Player player, RaidSession session) {
        return player != null && isDeclaringTeam(player.getUniqueId(), session);
    }

    public boolean isDeclaringTeam(UUID playerId, RaidSession session) {
        if (playerId == null || session == null) return false;
        if (playerId.equals(session.planterId)) return true;
        for (SiegeCore owned : siege.getCores().values()) {
            if (owned.getState() != CoreState.DECAYED && owned.isAttuned(session.planterId)
                    && owned.isAttuned(playerId)) return true;
        }
        return false;
    }

    public boolean hasSession(SiegeCore core) {
        return core != null && sessions.containsKey(core.getId());
    }

    public Optional<RaidSession> sessionFor(SiegeCore core) {
        return core == null ? Optional.empty() : Optional.ofNullable(sessions.get(core.getId()));
    }

    public void onRaidEnded(SiegeCore core) {
        RaidSession session = core == null ? null : sessions.remove(core.getId());
        if (session == null) return;
        removeFlag(session.flagLocation, session.displayId, session.hitboxId);
        if (session.state == State.ACTIVE) {
            core.setRebuildCooldownUntil(System.currentTimeMillis() + config.getRaidRebuildCooldownMillis());
            siege.save();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlace(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        Action action = event.getAction();

        // Sneak + left-click look-at retrieve (LIGHT blocks are not punchable).
        if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
            if (!player.isSneaking()) return;
            Optional<DecorFlag> decor = findLookedDecor(player, 5.5);
            if (decor.isPresent()) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                tryRetrieveDecor(player, decor.get());
                return;
            }
            Optional<RaidSession> raid = findLookedRaid(player, 5.5);
            if (raid.isPresent()) {
                event.setCancelled(true);
                event.setUseItemInHand(Event.Result.DENY);
                event.setUseInteractedBlock(Event.Result.DENY);
                tryRetrieveRaid(player, raid.get());
            }
            return;
        }

        if (action != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = event.getItem();
        Optional<Integer> tier = siege.getItems().readRaidFlagTier(item);
        if (tier.isEmpty()) return;
        event.setCancelled(true);
        Block target = event.getClickedBlock().getRelative(event.getBlockFace());
        placeFlag(player, target, tier.get());
    }

    private void placeFlag(Player player, Block target, int tier) {
        if (!target.getType().isAir() && !target.isPassable()) {
            SiegeFeedback.denyMessage(player, "Place the Raid Flag in open space.");
            return;
        }
        if (occupiedByFlag(target)) {
            SiegeFeedback.denyMessage(player, "A Raid Flag is already here.");
            return;
        }

        Optional<SiegeCore> coreOpt = siege.findClaimAt(target);
        boolean foreignClaim = coreOpt.isPresent()
                && !siege.isMember(coreOpt.get(), player.getUniqueId());

        if (!foreignClaim) {
            plantDecor(player, target, tier);
            return;
        }

        SiegeCore core = coreOpt.get();
        if (core.getState() == CoreState.DECAYED) {
            SiegeFeedback.denyMessage(player, "This claim has decayed.");
            return;
        }
        if (sessions.containsKey(core.getId())) {
            SiegeFeedback.denyMessage(player, "This claim already has a declared raid.");
            return;
        }
        if (core.getRebuildCooldownUntil() > System.currentTimeMillis()) {
            long left = Math.max(1L, (core.getRebuildCooldownUntil() - System.currentTimeMillis()) / 1000L);
            SiegeFeedback.denyMessage(player, "This claim is rebuilding for " + left + "s.");
            return;
        }
        SiegeConfig.RaidFlagTier definition = config.raidFlagTier(tier).orElseThrow();
        if (config.isProgressionEnabled() && !SiegeProgression.meetsGate(siege, player,
                new SiegeProgression.Gate(definition.minRune(), definition.minCoreTier()))) {
            SiegeFeedback.denyMessage(player, "You do not meet this Raid Flag's progression gate.");
            return;
        }
        if (!siege.consumeSupplyForPlant(player, "raid_flag_" + tier)) return;

        int defenders = Math.min(config.getRaidFlagMaxDefenders(), siege.onlineMembers(core));
        long hp = Math.max(1L, Math.round(definition.hp() * (1.0 + config.getRaidFlagHpPerOnlineDefender() * defenders)));
        SpawnedFlag spawned = spawnPlantedVisual(player, target, tier);
        consumeOne(player, player.getInventory().getItemInMainHand());

        RaidSession session = new RaidSession(core.getId(), player.getUniqueId(), tier, target.getLocation(),
                hp, hp, System.currentTimeMillis(), 0L, State.WARMUP, spawned.displayId, spawned.hitboxId);
        sessions.put(core.getId(), session);
        alertMembers(core, ChatColor.GOLD + "⚑ Raid Flag planted! " + ChatColor.RED
                + "Defend it for " + config.getRaidDeclareWarmupMillis() / 1000L + "s.");
        player.sendMessage(ChatColor.GOLD + "Raid declared. Keep your flag alive through the warmup. "
                + ChatColor.DARK_GRAY + "Sneak + left-click to cancel & retrieve.");
    }

    private void plantDecor(Player player, Block target, int tier) {
        SpawnedFlag spawned = spawnPlantedVisual(player, target, tier);
        consumeOne(player, player.getInventory().getItemInMainHand());
        decorFlags.add(new DecorFlag(player.getUniqueId(), tier, target.getLocation().clone(),
                spawned.displayId, spawned.hitboxId));
        player.sendMessage(ChatColor.GRAY + "Raid Flag planted (decorative — no raid declared). "
                + ChatColor.DARK_GRAY + "Sneak + left-click to retrieve.");
    }

    private record SpawnedFlag(UUID displayId, UUID hitboxId) {
    }

    private SpawnedFlag spawnPlantedVisual(Player player, Block target, int tier) {
        target.setType(Material.LIGHT, false);
        World world = target.getWorld();
        Location base = target.getLocation().add(0.5, 0.0, 0.5);
        float yaw = snapYaw(player.getLocation().getYaw());
        base.setYaw(yaw);
        base.setPitch(0f);
        ItemStack visual = siege.getItems().createPlantedRaidFlagVisual(tier);
        ItemDisplay display = world.spawn(base, ItemDisplay.class, d -> {
            d.setItemStack(visual);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setPersistent(false);
            d.setBrightness(new Display.Brightness(12, 12));
            d.setTransformation(plantedTransform(yaw));
        });
        // Tall Interaction — LIGHT blocks are not punchable, so this is the retrieve target.
        Interaction hitbox = world.spawn(base.clone().add(0, 0.05, 0), Interaction.class, i -> {
            i.setPersistent(false);
            // Wide enough for T4/T5 streamers; tall enough for crown finials.
            i.setInteractionWidth(1.7f);
            i.setInteractionHeight(3.6f);
            i.setResponsive(true);
        });
        return new SpawnedFlag(display.getUniqueId(), hitbox.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHitboxAttack(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player)) return;
        DecorFlag decor = decorByEntity(event.getEntity());
        if (decor != null) {
            event.setCancelled(true);
            if (player.isSneaking()) {
                tryRetrieveDecor(player, decor);
            } else {
                SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                        SiegeFeedback.action("Sneak + left-click"),
                        SiegeFeedback.plain(" to retrieve this decorative flag.")));
            }
            return;
        }
        RaidSession session = raidByEntity(event.getEntity());
        if (session == null) return;
        event.setCancelled(true);
        if (player.isSneaking()) {
            tryRetrieveRaid(player, session);
        } else {
            damageFlag(player, session);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHitboxInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        handleHitboxClick(event.getPlayer(), event.getRightClicked(), true, () -> event.setCancelled(true));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHitboxInteractAt(PlayerInteractAtEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        handleHitboxClick(event.getPlayer(), event.getRightClicked(), true, () -> event.setCancelled(true));
    }

    private void handleHitboxClick(Player player, Entity clicked, boolean rightClick, Runnable cancel) {
        DecorFlag decor = decorByEntity(clicked);
        if (decor != null) {
            cancel.run();
            if (player.isSneaking()) {
                tryRetrieveDecor(player, decor);
            } else if (!rightClick) {
                SiegeFeedback.softHint(player, SiegeFeedback.line(SiegeFeedback.HINT,
                        SiegeFeedback.action("Sneak + left-click"),
                        SiegeFeedback.plain(" to retrieve.")));
            }
            return;
        }
        RaidSession session = raidByEntity(clicked);
        if (session == null) return;
        cancel.run();
        if (player.isSneaking()) {
            tryRetrieveRaid(player, session);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onFlagDamage(BlockDamageEvent event) {
        DecorFlag decor = decorAt(event.getBlock());
        if (decor != null) {
            event.setCancelled(true);
            if (event.getPlayer().isSneaking()) {
                tryRetrieveDecor(event.getPlayer(), decor);
            } else {
                SiegeFeedback.softHint(event.getPlayer(), SiegeFeedback.line(SiegeFeedback.HINT,
                        SiegeFeedback.action("Sneak + left-click"),
                        SiegeFeedback.plain(" to retrieve this decorative flag.")));
            }
            return;
        }
        RaidSession session = sessionAt(event.getBlock());
        if (session == null) return;
        event.setCancelled(true);
        if (event.getPlayer().isSneaking()) {
            tryRetrieveRaid(event.getPlayer(), session);
        } else {
            damageFlag(event.getPlayer(), session);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onFlagBreak(BlockBreakEvent event) {
        DecorFlag decor = decorAt(event.getBlock());
        if (decor != null) {
            event.setCancelled(true);
            if (event.getPlayer().isSneaking()) {
                tryRetrieveDecor(event.getPlayer(), decor);
            }
            return;
        }
        RaidSession session = sessionAt(event.getBlock());
        if (session == null) return;
        event.setCancelled(true);
        if (event.getPlayer().isSneaking()) {
            tryRetrieveRaid(event.getPlayer(), session);
        } else {
            damageFlag(event.getPlayer(), session);
        }
    }

    private void tryRetrieveDecor(Player player, DecorFlag decor) {
        if (!player.getUniqueId().equals(decor.ownerId) && !player.hasPermission("customore.admin")) {
            SiegeFeedback.denyMessage(player, "Only the planter can retrieve this decorative flag.");
            return;
        }
        decorFlags.remove(decor);
        removeFlag(decor.flagLocation, decor.displayId, decor.hitboxId);
        giveFlagItem(player, decor.tier);
        player.sendMessage(ChatColor.YELLOW + "Decorative Raid Flag retrieved.");
    }

    private void tryRetrieveRaid(Player player, RaidSession session) {
        boolean planter = player.getUniqueId().equals(session.planterId) || player.hasPermission("customore.admin");
        if (!planter) {
            // Defenders damage instead of retrieve.
            damageFlag(player, session);
            return;
        }
        SiegeCore core = siege.getCore(session.coreId).orElse(null);
        sessions.remove(session.coreId);
        removeFlag(session.flagLocation, session.displayId, session.hitboxId);
        if (core != null && session.state == State.ACTIVE) {
            siege.clearRaid(core);
            alertMembers(core, ChatColor.YELLOW + "Raid Flag retrieved — assault cancelled.");
        } else if (core != null) {
            alertMembers(core, ChatColor.YELLOW + "Raid Flag retrieved — declaration cancelled.");
        }
        giveFlagItem(player, session.tier);
        siege.refundSupplyForPickup(player, "raid_flag_" + session.tier);
        player.sendMessage(ChatColor.YELLOW + "Raid Flag retrieved.");
    }

    private void giveFlagItem(Player player, int tier) {
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(siege.getItems().createRaidFlag(tier));
        overflow.values().forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
    }

    private void damageFlag(Player player, RaidSession session) {
        damageFlag(player, session, config.getRaidFlagVanillaDamage(SiegeProgression.playerBand(siege, player)));
    }

    /** @return true when the target was a tracked flag (including a denied hit). */
    public boolean damageFlagWithSiegeWeapon(Block block, UUID attackerId, int damage) {
        RaidSession session = sessionAt(block);
        if (session == null) return false;
        Player attacker = attackerId == null ? null : Bukkit.getPlayer(attackerId);
        if (attacker != null) damageFlag(attacker, session, Math.max(1, damage));
        return true;
    }

    private void damageFlag(Player player, RaidSession session, int damage) {
        SiegeCore core = siege.getCore(session.coreId).orElse(null);
        if (core == null || !player.getWorld().equals(session.flagLocation.getWorld())
                || player.getLocation().distanceSquared(session.flagLocation) > square(config.getRaidFlagOperateRange())) {
            return;
        }
        if (!siege.isMember(core, player.getUniqueId()) || isDeclaringTeam(player, session)) {
            SiegeFeedback.denyMessage(player, "Only claim defenders may damage this Raid Flag.");
            return;
        }
        RaidSession next = session.withHp(Math.max(0L, session.hp - damage));
        if (next.hp <= 0L) {
            sessions.remove(core.getId());
            removeFlag(session.flagLocation, session.displayId, session.hitboxId);
            if (session.state == State.ACTIVE) {
                core.setRebuildCooldownUntil(System.currentTimeMillis() + config.getRaidRebuildCooldownMillis());
                siege.clearRaid(core);
                siege.save();
            }
            alertMembers(core, ChatColor.GREEN + "Raid Flag destroyed. The assault has ended.");
            return;
        }
        sessions.put(core.getId(), next);
        player.sendActionBar(net.kyori.adventure.text.Component.text("Raid Flag HP: " + next.hp + "/" + next.maxHp));
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (RaidSession session : new HashMap<>(sessions).values()) {
            SiegeCore core = siege.getCore(session.coreId).orElse(null);
            if (core == null || core.getState() == CoreState.DECAYED) {
                sessions.remove(session.coreId);
                removeFlag(session.flagLocation, session.displayId, session.hitboxId);
                continue;
            }
            if (session.state == State.WARMUP && now - session.startedAt >= config.getRaidDeclareWarmupMillis()) {
                long max = siege.onlineMembers(core) > 0 ? config.getRaidMaxOnlineMillis() : config.getRaidMaxOfflineMillis();
                RaidSession active = session.activate(now + max);
                sessions.put(core.getId(), active);
                siege.startRaidIfNeeded(core, session.planterId);
                alertMembers(core, ChatColor.DARK_RED + "⚔ Raid is now ACTIVE!");
            } else if (session.state == State.ACTIVE) {
                if (siege.onlineMembers(core) <= 0 && session.activeUntil - now > config.getRaidMaxOfflineMillis()) {
                    sessions.put(core.getId(), session.activate(now + config.getRaidMaxOfflineMillis()));
                } else if (now >= session.activeUntil) {
                    siege.clearRaid(core);
                }
            }
        }
    }

    private boolean occupiedByFlag(Block block) {
        return sessionAt(block) != null || decorAt(block) != null;
    }

    private DecorFlag decorAt(Block block) {
        for (DecorFlag decor : decorFlags) {
            if (sameBlock(decor.flagLocation, block)) return decor;
        }
        return null;
    }

    private RaidSession sessionAt(Block block) {
        for (RaidSession session : sessions.values()) {
            if (sameBlock(session.flagLocation, block)) return session;
        }
        return null;
    }

    private DecorFlag decorByEntity(Entity entity) {
        if (entity == null) return null;
        UUID id = entity.getUniqueId();
        for (DecorFlag decor : decorFlags) {
            if (id.equals(decor.hitboxId) || id.equals(decor.displayId)) return decor;
        }
        return null;
    }

    private RaidSession raidByEntity(Entity entity) {
        if (entity == null) return null;
        UUID id = entity.getUniqueId();
        for (RaidSession session : sessions.values()) {
            if (id.equals(session.hitboxId) || id.equals(session.displayId)) return session;
        }
        return null;
    }

    private Optional<DecorFlag> findLookedDecor(Player player, double range) {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        DecorFlag best = null;
        double bestDot = 0.82;
        double rangeSq = range * range;
        for (DecorFlag decor : decorFlags) {
            if (decor.flagLocation.getWorld() == null
                    || !decor.flagLocation.getWorld().equals(player.getWorld())) continue;
            Location mid = decor.flagLocation.clone().add(0.5, 1.2, 0.5);
            if (mid.distanceSquared(eye) > rangeSq) continue;
            Vector to = mid.toVector().subtract(eye.toVector());
            double dist = to.length();
            if (dist < 0.01) continue;
            double dot = to.normalize().dot(dir);
            if (dot > bestDot) {
                bestDot = dot;
                best = decor;
            }
        }
        return Optional.ofNullable(best);
    }

    private Optional<RaidSession> findLookedRaid(Player player, double range) {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        RaidSession best = null;
        double bestDot = 0.82;
        double rangeSq = range * range;
        for (RaidSession session : sessions.values()) {
            if (session.flagLocation.getWorld() == null
                    || !session.flagLocation.getWorld().equals(player.getWorld())) continue;
            Location mid = session.flagLocation.clone().add(0.5, 1.2, 0.5);
            if (mid.distanceSquared(eye) > rangeSq) continue;
            Vector to = mid.toVector().subtract(eye.toVector());
            double dist = to.length();
            if (dist < 0.01) continue;
            double dot = to.normalize().dot(dir);
            if (dot > bestDot) {
                bestDot = dot;
                best = session;
            }
        }
        return Optional.ofNullable(best);
    }

    private static boolean sameBlock(Location loc, Block block) {
        return loc.getWorld() != null
                && loc.getWorld().equals(block.getWorld())
                && loc.getBlockX() == block.getX()
                && loc.getBlockY() == block.getY()
                && loc.getBlockZ() == block.getZ();
    }

    private void removeFlag(Location flagLocation, UUID displayId, UUID hitboxId) {
        if (displayId != null) {
            Entity display = Bukkit.getEntity(displayId);
            if (display != null) display.remove();
        }
        if (hitboxId != null) {
            Entity hitbox = Bukkit.getEntity(hitboxId);
            if (hitbox != null) hitbox.remove();
        }
        if (flagLocation == null || flagLocation.getWorld() == null) return;
        Block block = flagLocation.getBlock();
        Material type = block.getType();
        if (type == Material.LIGHT || type == Material.RED_BANNER) {
            block.setType(Material.AIR, false);
        }
    }

    private static float snapYaw(float yaw) {
        float y = yaw % 360f;
        if (y < 0) y += 360f;
        int cardinal = Math.round(y / 90f) % 4;
        return cardinal * 90f;
    }

    private static Transformation plantedTransform(float yawDeg) {
        float yaw = (float) Math.toRadians(-yawDeg);
        Quaternionf rot = new Quaternionf().rotateY(yaw);
        return new Transformation(
                new Vector3f(0f, 10f / 16f, 0f),
                rot,
                new Vector3f(1.15f, 1.85f, 1.15f),
                new Quaternionf());
    }

    private void alertMembers(SiegeCore core, String message) {
        for (UUID id : core.getAllAttuned()) {
            Player member = Bukkit.getPlayer(id);
            if (member != null && member.isOnline()) member.sendMessage(message);
        }
    }

    private static void consumeOne(Player player, ItemStack item) {
        item.setAmount(item.getAmount() - 1);
        if (item.getAmount() <= 0) player.getInventory().setItemInMainHand(null);
    }

    private static double square(double value) {
        return value * value;
    }
}
