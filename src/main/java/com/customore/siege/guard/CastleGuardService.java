package com.customore.siege.guard;

import com.customore.CustomOrePlugin;
import com.customore.siege.SiegeCore;
import com.customore.siege.SiegeService;
import com.customore.siege.SiegeToolType;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import net.citizensnpcs.api.trait.TraitInfo;
import net.citizensnpcs.api.trait.trait.Equipment;
import net.citizensnpcs.api.trait.trait.Owner;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.inventory.ItemStack;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lifecycle, tick, raid hooks, and persistence for claim-bound Castle Guards.
 * Soft-depend: only constructed when Citizens is present.
 */
public final class CastleGuardService {

    private static final long RECENT_DAMAGER_MS = 15_000L;
    private static final double MELEE_RANGE = 2.8;
    private static final double RANGED_RANGE = 14.0;

    private final CustomOrePlugin plugin;
    private final SiegeService siege;
    private final GuardSettingsMenu menu;
    private final Map<UUID, CastleGuard> guards = new ConcurrentHashMap<>();
    private final Map<Integer, UUID> npcToGuard = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> pendingHome = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> pendingPatrol = new ConcurrentHashMap<>();
    private final File storageFile;
    private BukkitTask ticker;
    private boolean traitRegistered;
    private boolean dirty;

    public CastleGuardService(CustomOrePlugin plugin, SiegeService siege) {
        this.plugin = plugin;
        this.siege = siege;
        this.menu = new GuardSettingsMenu(this);
        this.storageFile = new File(plugin.getDataFolder(), "guards.yml");
    }

    public void start() {
        stop();
        if (!siege.getConfig().isGuardsEnabled()) {
            plugin.getLogger().info("Castle Guards disabled in siege.yml.");
            return;
        }
        registerTrait();
        load();
        for (CastleGuard guard : guards.values()) {
            if (!guard.isDead()) {
                ensureNpc(guard);
            }
        }
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 20L, 10L);
        plugin.getLogger().info("Castle Guards ready (" + guards.size() + " loaded).");
    }

    public void stop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        save();
        for (CastleGuard guard : guards.values()) {
            despawnNpc(guard, false);
        }
        npcToGuard.clear();
    }

    public GuardSettingsMenu getMenu() {
        return menu;
    }

    public Optional<CastleGuard> getGuard(UUID id) {
        return id == null ? Optional.empty() : Optional.ofNullable(guards.get(id));
    }

    public Optional<CastleGuard> getGuardByNpcId(int npcId) {
        UUID id = npcToGuard.get(npcId);
        return id == null ? Optional.empty() : getGuard(id);
    }

    public Collection<CastleGuard> getGuards() {
        return List.copyOf(guards.values());
    }

    public List<CastleGuard> getGuardsForCore(UUID coreId) {
        List<CastleGuard> list = new ArrayList<>();
        for (CastleGuard guard : guards.values()) {
            if (guard.getCoreId().equals(coreId)) {
                list.add(guard);
            }
        }
        return list;
    }

    public int countForCore(UUID coreId) {
        int n = 0;
        for (CastleGuard guard : guards.values()) {
            if (guard.getCoreId().equals(coreId)) {
                n++;
            }
        }
        return n;
    }

    public int capForCore(SiegeCore core) {
        if (core == null) {
            return 0;
        }
        return siege.getConfig().getGuardCap(core.getTier().toNumber());
    }

    public boolean isCitizensReady() {
        return Bukkit.getPluginManager().getPlugin("Citizens") != null
                && CitizensAPI.hasImplementation();
    }

    /**
     * Place Hire Token → spawn guard bound to claim core.
     * @return null on success, otherwise a player-facing error message
     */
    public String tryHire(Player player, Location placeLoc) {
        if (!siege.getConfig().isGuardsEnabled()) {
            return ChatColor.RED + "Castle Guards are disabled.";
        }
        if (!isCitizensReady()) {
            return ChatColor.RED + "Citizens is required to hire Castle Guards.";
        }
        Optional<SiegeCore> claimOpt = siege.findClaimAt(placeLoc);
        if (claimOpt.isEmpty()) {
            return ChatColor.RED + "Hire Tokens only work inside your own claim.";
        }
        SiegeCore core = claimOpt.get();
        if (!siege.isMember(core, player.getUniqueId())) {
            return ChatColor.RED + "You can only hire guards in your own claim.";
        }
        int cap = capForCore(core);
        if (countForCore(core.getId()) >= cap) {
            return ChatColor.RED + "Guard cap reached for this core (T"
                    + core.getTier().toNumber() + " = " + cap + ").";
        }
        Location home = placeLoc.clone();
        if (home.getWorld() == null) {
            return ChatColor.RED + "Invalid hire location.";
        }
        home.setX(home.getBlockX() + 0.5);
        home.setY(home.getBlockY());
        home.setZ(home.getBlockZ() + 0.5);
        home.setYaw(player.getLocation().getYaw());

        CastleGuard guard = new CastleGuard(
                UUID.randomUUID(),
                core.getId(),
                "Castle Guard",
                GuardMode.MELEE,
                home,
                siege.getConfig().getGuardMaxHp()
        );
        if (!ensureNpc(guard)) {
            return ChatColor.RED + "Failed to spawn guard NPC.";
        }
        guards.put(guard.getId(), guard);
        markDirty();
        save();
        return null;
    }

    public boolean dismissGuard(Player player, CastleGuard guard) {
        if (guard == null) {
            return false;
        }
        if (isRaidActiveFor(guard)) {
            return false;
        }
        SiegeCore core = siege.getCore(guard.getCoreId()).orElse(null);
        if (core == null || !siege.isMember(core, player.getUniqueId())) {
            return false;
        }
        despawnNpc(guard, true);
        guards.remove(guard.getId());
        ItemStack token = plugin.getSiegeItems().createHireToken(1);
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(token);
        leftover.values().forEach(stack ->
                player.getWorld().dropItemNaturally(player.getLocation(), stack));
        markDirty();
        save();
        return true;
    }

    public void onCoreRemoved(SiegeCore core) {
        if (core == null) {
            return;
        }
        World world = Bukkit.getWorld(core.getWorldName());
        Location dropAt = world == null
                ? null
                : new Location(world, core.getX() + 0.5, core.getY() + 1.0, core.getZ() + 0.5);
        List<CastleGuard> doomed = getGuardsForCore(core.getId());
        for (CastleGuard guard : doomed) {
            despawnNpc(guard, true);
            guards.remove(guard.getId());
            if (dropAt != null && dropAt.getWorld() != null) {
                dropAt.getWorld().dropItemNaturally(dropAt, plugin.getSiegeItems().createHireToken(1));
            }
        }
        if (!doomed.isEmpty()) {
            markDirty();
            save();
        }
    }

    public void onRaidStarted(SiegeCore core) {
        // No regen while raid active — tickAll already checks isRaidActive.
        if (core == null) {
            return;
        }
        for (CastleGuard guard : getGuardsForCore(core.getId())) {
            if (!guard.isDead()) {
                ensureNpc(guard);
            }
        }
    }

    public void onRaidCleared(SiegeCore core) {
        // Regen resumes automatically outside raid.
    }

    public boolean isRaidActiveFor(CastleGuard guard) {
        if (guard == null) {
            return false;
        }
        return siege.getCore(guard.getCoreId()).map(siege::isRaidActive).orElse(false);
    }

    public void beginSetHome(UUID playerId, UUID guardId) {
        pendingPatrol.remove(playerId);
        pendingHome.put(playerId, guardId);
    }

    public void beginAddPatrol(UUID playerId, UUID guardId) {
        pendingHome.remove(playerId);
        pendingPatrol.put(playerId, guardId);
    }

    public Optional<UUID> takePendingHome(UUID playerId) {
        return Optional.ofNullable(pendingHome.remove(playerId));
    }

    public Optional<UUID> takePendingPatrol(UUID playerId) {
        return Optional.ofNullable(pendingPatrol.remove(playerId));
    }

    public boolean setHome(Player player, CastleGuard guard, Location loc) {
        SiegeCore core = siege.getCore(guard.getCoreId()).orElse(null);
        if (core == null || !siege.isMember(core, player.getUniqueId())) {
            return false;
        }
        if (siege.findClaimAt(loc).filter(c -> c.getId().equals(core.getId())).isEmpty()) {
            player.sendMessage(ChatColor.RED + "Home must be inside this claim.");
            return false;
        }
        Location home = loc.clone().add(0.5, 0, 0.5);
        home.setYaw(player.getLocation().getYaw());
        guard.setHome(home);
        applyMode(guard);
        markDirty();
        player.sendMessage(ChatColor.GREEN + "Guard home set.");
        return true;
    }

    public boolean addPatrolPoint(Player player, CastleGuard guard, Location loc) {
        SiegeCore core = siege.getCore(guard.getCoreId()).orElse(null);
        if (core == null || !siege.isMember(core, player.getUniqueId())) {
            return false;
        }
        if (siege.findClaimAt(loc).filter(c -> c.getId().equals(core.getId())).isEmpty()) {
            player.sendMessage(ChatColor.RED + "Patrol points must be inside this claim.");
            return false;
        }
        Location point = loc.clone().add(0.5, 0, 0.5);
        guard.getPatrolPoints().add(point);
        if (guard.getMode() == GuardMode.PATROL) {
            applyMode(guard);
        }
        markDirty();
        player.sendMessage(ChatColor.GREEN + "Patrol point added (" + guard.getPatrolPoints().size() + ").");
        return true;
    }

    public void openSettings(Player player, CastleGuard guard) {
        SiegeCore core = siege.getCore(guard.getCoreId()).orElse(null);
        if (core == null || !siege.isMember(core, player.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "Only claim members can manage this guard.");
            return;
        }
        menu.openMain(player, guard);
    }

    public void markDirty() {
        dirty = true;
    }

    public void applyMode(CastleGuard guard) {
        NPC npc = getNpc(guard);
        if (npc == null || !npc.isSpawned()) {
            return;
        }
        Location target = switch (guard.getMode()) {
            case HOLD, MELEE, RANGED -> guard.getHome();
            case PATROL -> {
                List<Location> pts = guard.getPatrolPoints();
                if (pts.isEmpty()) {
                    yield guard.getHome();
                }
                int idx = guard.getPatrolIndex() % pts.size();
                yield pts.get(idx);
            }
        };
        if (target != null) {
            navigate(npc, target);
        }
    }

    public void applyEquipment(CastleGuard guard) {
        NPC npc = getNpc(guard);
        if (npc == null) {
            return;
        }
        Equipment equip = npc.getOrAddTrait(Equipment.class);
        ItemStack[] snap = guard.getEquipment();
        equip.set(Equipment.EquipmentSlot.HELMET, cloneOrAir(snap, 0));
        equip.set(Equipment.EquipmentSlot.CHESTPLATE, cloneOrAir(snap, 1));
        equip.set(Equipment.EquipmentSlot.LEGGINGS, cloneOrAir(snap, 2));
        equip.set(Equipment.EquipmentSlot.BOOTS, cloneOrAir(snap, 3));
        equip.set(Equipment.EquipmentSlot.HAND, cloneOrAir(snap, 4));
        equip.set(Equipment.EquipmentSlot.OFF_HAND, cloneOrAir(snap, 5));
    }

    /** Block siege placeables / engines; allow custom CMD weapons + vanilla gear. */
    public boolean isEquippable(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }
        Optional<SiegeToolType> tool = plugin.getSiegeItems().readToolType(stack);
        if (tool.isPresent()) {
            return switch (tool.get()) {
                case SLEDGE, ACID, REPAIR_WAND, CORE_BREAKER -> true;
                default -> false; // placeables / engines / boomstick / etc.
            };
        }
        if (plugin.getSiegeItems().isHireToken(stack)
                || plugin.getSiegeItems().isCoreItem(stack)
                || plugin.getSiegeItems().isManaFuel(stack)) {
            return false;
        }
        return true;
    }

    public void tickCombat(UUID guardId, NPC npc, LivingEntity living) {
        CastleGuard guard = guards.get(guardId);
        if (guard == null || guard.isDead()) {
            return;
        }
        SiegeCore core = siege.getCore(guard.getCoreId()).orElse(null);
        if (core == null) {
            return;
        }
        // Leash: never leave claim
        Location loc = living.getLocation();
        if (!siege.isWithinClaim(core, loc.getBlockX(), loc.getBlockZ())) {
            navigate(npc, guard.getHome());
            guard.setStuckTicks(guard.getStuckTicks() + 1);
            if (guard.getStuckTicks() >= siege.getConfig().getGuardStuckTicks()) {
                teleportHome(npc, guard);
                guard.setStuckTicks(0);
            }
            return;
        }

        LivingEntity target = selectTarget(guard, core, living);
        if (target != null) {
            faceAndFight(guard, npc, living, target);
            return;
        }

        // Idle behavior by mode
        switch (guard.getMode()) {
            case HOLD -> {
                if (guard.getHome() != null && guard.getHome().distanceSquared(loc) > 2.25) {
                    navigate(npc, guard.getHome());
                }
            }
            case PATROL -> patrolTick(guard, npc, living);
            case MELEE, RANGED -> {
                if (guard.getHome() != null && guard.getHome().distanceSquared(loc) > 64) {
                    navigate(npc, guard.getHome());
                }
            }
        }
        updateStuck(guard, npc, living);
    }

    public void damageGuard(CastleGuard guard, double amount, Entity damager) {
        if (guard == null || guard.isDead() || amount <= 0) {
            return;
        }
        UUID damagerId = resolvePlayerId(damager);
        if (damagerId != null) {
            SiegeCore core = siege.getCore(guard.getCoreId()).orElse(null);
            if (core != null && siege.isMember(core, damagerId)) {
                return; // friendly fire
            }
            if (isOwnGuardDamager(damager, core)) {
                return;
            }
            guard.recordDamager(damagerId);
        }
        guard.setCurrentHp(guard.getCurrentHp() - amount);
        NPC npc = getNpc(guard);
        if (npc != null && npc.isSpawned() && npc.getEntity() instanceof LivingEntity living) {
            living.damage(0.01); // hurt animation
            living.setHealth(Math.max(1.0, Math.min(living.getMaxHealth(),
                    living.getMaxHealth() * (guard.getCurrentHp() / guard.getMaxHp()))));
        }
        if (guard.getCurrentHp() <= 0) {
            killGuard(guard);
        }
        markDirty();
    }

    public boolean isFriendly(CastleGuard guard, Entity entity) {
        if (guard == null || entity == null) {
            return false;
        }
        SiegeCore core = siege.getCore(guard.getCoreId()).orElse(null);
        if (core == null) {
            return false;
        }
        UUID playerId = resolvePlayerId(entity);
        if (playerId != null && siege.isMember(core, playerId)) {
            return true;
        }
        return isOwnGuardDamager(entity, core);
    }

    private void tickAll() {
        long now = System.currentTimeMillis();
        for (CastleGuard guard : List.copyOf(guards.values())) {
            SiegeCore core = siege.getCore(guard.getCoreId()).orElse(null);
            if (core == null) {
                despawnNpc(guard, true);
                guards.remove(guard.getId());
                dirty = true;
                continue;
            }
            if (guard.isDead()) {
                if (guard.getRespawnAt() > 0 && now >= guard.getRespawnAt()) {
                    guard.setCurrentHp(guard.getMaxHp());
                    guard.setRespawnAt(0L);
                    ensureNpc(guard);
                    dirty = true;
                }
                continue;
            }
            if (!isRaidActiveFor(guard)) {
                double regen = siege.getConfig().getGuardRegenPerSecond() * 0.5; // tick every 10 ticks
                if (regen > 0 && guard.getCurrentHp() < guard.getMaxHp()) {
                    guard.setCurrentHp(guard.getCurrentHp() + regen);
                }
            }
            NPC npc = getNpc(guard);
            if (npc == null || !npc.isSpawned()) {
                ensureNpc(guard);
            }
        }
        if (dirty) {
            save();
        }
    }

    private void killGuard(CastleGuard guard) {
        int seconds = isRaidActiveFor(guard)
                ? siege.getConfig().getGuardRaidRespawnSeconds()
                : siege.getConfig().getGuardRespawnSeconds();
        guard.setCurrentHp(0);
        guard.setRespawnAt(System.currentTimeMillis() + seconds * 1000L);
        guard.clearRecentDamager();
        despawnNpc(guard, false);
        markDirty();
    }

    private LivingEntity selectTarget(CastleGuard guard, SiegeCore core, LivingEntity self) {
        double range = siege.getConfig().getGuardAggroRange();
        double rangeSq = range * range;
        Location origin = self.getLocation();

        // 1) Recent damager
        if (guard.getRecentDamager() != null
                && System.currentTimeMillis() - guard.getRecentDamagerAt() < RECENT_DAMAGER_MS) {
            Player damager = Bukkit.getPlayer(guard.getRecentDamager());
            if (damager != null && damager.isOnline() && damager.getWorld().equals(origin.getWorld())
                    && !siege.isMember(core, damager.getUniqueId())
                    && siege.isWithinClaim(core, damager.getLocation().getBlockX(), damager.getLocation().getBlockZ())
                    && damager.getLocation().distanceSquared(origin) <= rangeSq) {
                return damager;
            }
        }

        // 2) Claim attackers — online non-members who recently damaged (raid participants)
        LivingEntity bestAttacker = null;
        double bestDist = Double.MAX_VALUE;
        if (siege.isRaidActive(core)) {
            for (Player player : origin.getWorld().getPlayers()) {
                if (siege.isMember(core, player.getUniqueId())) {
                    continue;
                }
                if (!siege.isWithinClaim(core, player.getLocation().getBlockX(), player.getLocation().getBlockZ())) {
                    continue;
                }
                double d = player.getLocation().distanceSquared(origin);
                if (d <= rangeSq && d < bestDist) {
                    bestDist = d;
                    bestAttacker = player;
                }
            }
            if (bestAttacker != null) {
                return bestAttacker;
            }
        }

        // 3) Nearest hostile non-member in claim
        LivingEntity nearest = null;
        double nearestDist = Double.MAX_VALUE;
        for (Entity entity : self.getNearbyEntities(range, range, range)) {
            if (!(entity instanceof LivingEntity living) || living.equals(self) || living.isDead()) {
                continue;
            }
            if (!siege.isWithinClaim(core, living.getLocation().getBlockX(), living.getLocation().getBlockZ())) {
                continue;
            }
            if (isFriendly(guard, living)) {
                continue;
            }
            boolean hostile = living instanceof Player || living instanceof Monster;
            if (!hostile) {
                continue;
            }
            if (living instanceof Player p && siege.isMember(core, p.getUniqueId())) {
                continue;
            }
            double d = living.getLocation().distanceSquared(origin);
            if (d < nearestDist) {
                nearestDist = d;
                nearest = living;
            }
        }
        return nearest;
    }

    private void faceAndFight(CastleGuard guard, NPC npc, LivingEntity self, LivingEntity target) {
        Location dest = target.getLocation();
        navigate(npc, dest);
        long now = System.currentTimeMillis();
        long cd = siege.getConfig().getGuardAttackCooldownTicks() * 50L;
        if (now - guard.getLastAttackAt() < cd) {
            return;
        }
        double distSq = self.getLocation().distanceSquared(target.getLocation());
        GuardMode mode = guard.getMode();
        boolean preferRanged = mode == GuardMode.RANGED || (mode != GuardMode.MELEE && hasRangedWeapon(guard));
        if (preferRanged && distSq <= RANGED_RANGE * RANGED_RANGE && distSq > 4.0) {
            fireArrow(self, target);
            target.damage(siege.getConfig().getGuardRangedDamage(), self);
            guard.setLastAttackAt(now);
        } else if (distSq <= MELEE_RANGE * MELEE_RANGE) {
            target.damage(siege.getConfig().getGuardMeleeDamage(), self);
            guard.setLastAttackAt(now);
        }
    }

    private void fireArrow(LivingEntity from, LivingEntity target) {
        Vector dir = target.getEyeLocation().toVector().subtract(from.getEyeLocation().toVector()).normalize();
        from.launchProjectile(org.bukkit.entity.Arrow.class, dir.multiply(1.6));
    }

    private boolean hasRangedWeapon(CastleGuard guard) {
        ItemStack main = guard.getEquipSlot(4);
        if (main == null) {
            return false;
        }
        Material type = main.getType();
        return type == Material.BOW || type == Material.CROSSBOW || type == Material.TRIDENT;
    }

    private void patrolTick(CastleGuard guard, NPC npc, LivingEntity living) {
        List<Location> pts = guard.getPatrolPoints();
        if (pts.isEmpty()) {
            if (guard.getHome() != null) {
                navigate(npc, guard.getHome());
            }
            return;
        }
        int idx = guard.getPatrolIndex() % pts.size();
        Location dest = pts.get(idx);
        if (dest.getWorld() == null) {
            return;
        }
        if (living.getLocation().distanceSquared(dest) <= 4.0) {
            guard.setPatrolIndex((idx + 1) % pts.size());
            dest = pts.get(guard.getPatrolIndex());
        }
        navigate(npc, dest);
        updateStuck(guard, npc, living);
    }

    private void updateStuck(CastleGuard guard, NPC npc, LivingEntity living) {
        if (npc.getNavigator().isNavigating()) {
            Location dest = npc.getNavigator().getTargetAsLocation();
            if (dest != null && living.getLocation().distanceSquared(dest) > 2.25) {
                guard.setStuckTicks(guard.getStuckTicks() + 1);
                if (guard.getStuckTicks() >= siege.getConfig().getGuardStuckTicks()) {
                    teleportHome(npc, guard);
                    guard.setStuckTicks(0);
                }
                return;
            }
        }
        guard.setStuckTicks(0);
    }

    private void navigate(NPC npc, Location target) {
        if (npc == null || target == null || target.getWorld() == null) {
            return;
        }
        if (!npc.isSpawned()) {
            return;
        }
        npc.getNavigator().setTarget(target);
    }

    private void teleportHome(NPC npc, CastleGuard guard) {
        Location home = guard.getHome();
        if (home == null || home.getWorld() == null) {
            return;
        }
        npc.despawn();
        npc.spawn(home);
        applyEquipment(guard);
        GuardCombatTrait trait = npc.getOrAddTrait(GuardCombatTrait.class);
        trait.bind(this, guard.getId());
    }

    private boolean ensureNpc(CastleGuard guard) {
        if (!isCitizensReady()) {
            return false;
        }
        NPC existing = getNpc(guard);
        if (existing != null) {
            if (!existing.isSpawned() && guard.getHome() != null) {
                existing.spawn(guard.getHome());
            }
            applyEquipment(guard);
            GuardCombatTrait trait = existing.getOrAddTrait(GuardCombatTrait.class);
            trait.bind(this, guard.getId());
            npcToGuard.put(existing.getId(), guard.getId());
            return true;
        }
        Location home = guard.getHome();
        if (home == null || home.getWorld() == null) {
            return false;
        }
        NPCRegistry registry = CitizensAPI.getNPCRegistry();
        NPC npc = registry.createNPC(EntityType.PLAYER, guard.getName());
        npc.setProtected(false);
        try {
            Owner owner = npc.getOrAddTrait(Owner.class);
            SiegeCore core = siege.getCore(guard.getCoreId()).orElse(null);
            if (core != null) {
                owner.setOwner(core.getLeader());
            }
        } catch (Throwable ignored) {
        }
        GuardCombatTrait trait = npc.getOrAddTrait(GuardCombatTrait.class);
        trait.bind(this, guard.getId());
        npc.spawn(home);
        guard.setNpcId(npc.getId());
        npcToGuard.put(npc.getId(), guard.getId());
        applyEquipment(guard);
        applyMode(guard);
        if (npc.getEntity() instanceof LivingEntity living) {
            living.setMaxHealth(Math.max(1.0, guard.getMaxHp()));
            living.setHealth(Math.max(1.0, Math.min(living.getMaxHealth(), guard.getCurrentHp())));
            living.setRemoveWhenFarAway(false);
        }
        return true;
    }

    private void despawnNpc(CastleGuard guard, boolean destroy) {
        NPC npc = getNpc(guard);
        if (npc == null) {
            return;
        }
        npcToGuard.remove(npc.getId());
        try {
            if (npc.isSpawned()) {
                npc.despawn();
            }
            if (destroy) {
                npc.destroy();
                guard.setNpcId(-1);
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed to despawn guard NPC: " + t.getMessage());
        }
    }

    private NPC getNpc(CastleGuard guard) {
        if (guard == null || guard.getNpcId() < 0 || !isCitizensReady()) {
            return null;
        }
        return CitizensAPI.getNPCRegistry().getById(guard.getNpcId());
    }

    private void registerTrait() {
        if (traitRegistered || !isCitizensReady()) {
            return;
        }
        try {
            CitizensAPI.getTraitFactory().registerTrait(TraitInfo.create(GuardCombatTrait.class));
            traitRegistered = true;
        } catch (Throwable t) {
            // Already registered on reload
            traitRegistered = true;
        }
    }

    private static ItemStack cloneOrAir(ItemStack[] snap, int index) {
        if (snap == null || index < 0 || index >= snap.length || snap[index] == null) {
            return new ItemStack(Material.AIR);
        }
        return snap[index].clone();
    }

    private static UUID resolvePlayerId(Entity entity) {
        if (entity instanceof Player player) {
            return player.getUniqueId();
        }
        if (entity instanceof Projectile projectile) {
            ProjectileSource src = projectile.getShooter();
            if (src instanceof Player player) {
                return player.getUniqueId();
            }
        }
        return null;
    }

    private boolean isOwnGuardDamager(Entity entity, SiegeCore core) {
        if (entity == null || core == null || !isCitizensReady()) {
            return false;
        }
        NPC npc = CitizensAPI.getNPCRegistry().getNPC(entity);
        if (npc == null) {
            return false;
        }
        return getGuardByNpcId(npc.getId())
                .map(g -> g.getCoreId().equals(core.getId()))
                .orElse(false);
    }

    private void load() {
        guards.clear();
        npcToGuard.clear();
        if (!storageFile.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(storageFile);
        ConfigurationSection root = yaml.getConfigurationSection("guards");
        if (root == null) {
            return;
        }
        for (String key : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            try {
                UUID id = UUID.fromString(key);
                UUID coreId = UUID.fromString(section.getString("core-id"));
                String worldName = section.getString("home.world");
                World world = worldName == null ? null : Bukkit.getWorld(worldName);
                Location home = null;
                if (world != null) {
                    home = new Location(
                            world,
                            section.getDouble("home.x"),
                            section.getDouble("home.y"),
                            section.getDouble("home.z"),
                            (float) section.getDouble("home.yaw", 0),
                            (float) section.getDouble("home.pitch", 0)
                    );
                }
                CastleGuard guard = new CastleGuard(
                        id,
                        coreId,
                        section.getString("name", "Castle Guard"),
                        GuardMode.fromString(section.getString("mode", "MELEE")),
                        home,
                        section.getDouble("max-hp", siege.getConfig().getGuardMaxHp())
                );
                guard.setCurrentHp(section.getDouble("current-hp", guard.getMaxHp()));
                guard.setNpcId(section.getInt("npc-id", -1));
                guard.setRespawnAt(section.getLong("respawn-at", 0L));
                List<?> equipList = section.getList("equipment", List.of());
                for (int i = 0; i < Math.min(6, equipList.size()); i++) {
                    Object raw = equipList.get(i);
                    if (raw instanceof ItemStack stack) {
                        guard.setEquipSlot(i, stack);
                    }
                }
                ConfigurationSection patrol = section.getConfigurationSection("patrol");
                if (patrol != null && world != null) {
                    for (String pKey : patrol.getKeys(false)) {
                        ConfigurationSection p = patrol.getConfigurationSection(pKey);
                        if (p == null) {
                            continue;
                        }
                        guard.getPatrolPoints().add(new Location(
                                world,
                                p.getDouble("x"),
                                p.getDouble("y"),
                                p.getDouble("z")
                        ));
                    }
                }
                guards.put(id, guard);
            } catch (Exception ex) {
                plugin.getLogger().warning("Skipping invalid guard '" + key + "': " + ex.getMessage());
            }
        }
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (CastleGuard guard : guards.values()) {
            String path = "guards." + guard.getId();
            yaml.set(path + ".core-id", guard.getCoreId().toString());
            yaml.set(path + ".name", guard.getName());
            yaml.set(path + ".mode", guard.getMode().name());
            yaml.set(path + ".max-hp", guard.getMaxHp());
            yaml.set(path + ".current-hp", guard.getCurrentHp());
            yaml.set(path + ".npc-id", guard.getNpcId());
            yaml.set(path + ".respawn-at", guard.getRespawnAt());
            Location home = guard.getHome();
            if (home != null && home.getWorld() != null) {
                yaml.set(path + ".home.world", home.getWorld().getName());
                yaml.set(path + ".home.x", home.getX());
                yaml.set(path + ".home.y", home.getY());
                yaml.set(path + ".home.z", home.getZ());
                yaml.set(path + ".home.yaw", home.getYaw());
                yaml.set(path + ".home.pitch", home.getPitch());
            }
            List<ItemStack> equip = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                equip.add(guard.getEquipSlot(i));
            }
            yaml.set(path + ".equipment", equip);
            int i = 0;
            for (Location point : guard.getPatrolPoints()) {
                if (point == null || point.getWorld() == null) {
                    continue;
                }
                String pp = path + ".patrol." + i++;
                yaml.set(pp + ".x", point.getX());
                yaml.set(pp + ".y", point.getY());
                yaml.set(pp + ".z", point.getZ());
            }
        }
        try {
            yaml.save(storageFile);
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().warning("Failed to save guards.yml: " + ex.getMessage());
        }
    }
}
