package com.customore.ore;


import com.customore.siege.SiegeFeedback;
import com.customore.CustomOrePlugin;
import com.customore.siege.CoreState;
import com.customore.siege.SiegeCore;
import com.customore.siege.SiegeService;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Server-driven hardness. Progress only while left-click is held.
 * Hold is tracked by dig START + arm swings; no signal for a few ticks = released.
 */
public final class OreMiningService {

    /** No START/swing for this many ticks => treat as mouse released. */
    private static final int HOLD_TIMEOUT_TICKS = 10;

    private final CustomOrePlugin plugin;
    private final NamespacedKey breakSpeedKey;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private BukkitTask ticker;

    public OreMiningService(CustomOrePlugin plugin) {
        this.plugin = plugin;
        this.breakSpeedKey = new NamespacedKey(plugin, "custom_ore_dig");
    }

    public void start() {
        stop();
        ticker = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void stop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        for (UUID id : sessions.keySet()) {
            Player player = plugin.getServer().getPlayer(id);
            if (player != null) {
                abort(player);
            }
        }
        sessions.clear();
    }

    public boolean isDigging(Player player) {
        return sessions.containsKey(player.getUniqueId());
    }

    public void abort(Player player) {
        Session session = sessions.remove(player.getUniqueId());
        restoreBreakSpeed(player);
        if (session == null) {
            return;
        }
        clearClientBreakState(player, session);
    }

    /** Dig START / left-click: holding begins. */
    public void beginDig(Player player, Block block, OreDefinition ore) {
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }

        if (isOutsiderClaimBlock(player, block)) {
            abort(player);
            player.sendBlockChange(block.getLocation(), block.getBlockData());
            playClaimDeny(player, block);
            return;
        }

        if (plugin.getCoreMiningService() != null) {
            plugin.getCoreMiningService().abort(player);
        }

        UUID id = player.getUniqueId();
        long key = blockKey(block);
        Session session = sessions.get(id);

        if (session == null || session.blockKey != key || !session.oreId.equals(ore.getId())) {
            if (session != null) {
                clearClientBreakState(player, session);
            }
            session = new Session(key, block.getWorld().getUID(), block.getX(), block.getY(), block.getZ(), ore.getId());
            sessions.put(id, session);
        }

        session.holding = true;
        session.ticksSinceHoldSignal = 0;
        ensureFrozen(player, session);
        player.sendBlockChange(block.getLocation(), block.getBlockData());
        syncCrack(player, block, session);
    }

    /** Dig CANCELLED: mouse released. Reset progress. */
    public void onDigCancelled(Player player) {
        resetForRelease(player);
    }

    /**
     * Client finished soft note-block dig early while still holding.
     * Do not reset progress; wait for CANCELLED or hold-timeout.
     */
    public void onClientFinishedEarly(Player player, Block block, OreDefinition ore) {
        if (isOutsiderClaimBlock(player, block)) {
            abort(player);
            player.sendBlockChange(block.getLocation(), block.getBlockData());
            return;
        }
        Session session = sessions.get(player.getUniqueId());
        if (session == null || session.blockKey != blockKey(block) || !session.oreId.equals(ore.getId())) {
            beginDig(player, block, ore);
            return;
        }
        if (!session.holding) {
            // Not holding - treat like cancel
            resetForRelease(player);
            return;
        }
        session.ticksSinceHoldSignal = 0;
        ensureFrozen(player, session);
        player.sendBlockChange(block.getLocation(), block.getBlockData());
        syncCrack(player, block, session);
    }

    /** Arm swing while already holding: proves left-click is still down. */
    public void continueDig(Player player, Block block, OreDefinition ore) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || !session.holding) {
            return;
        }
        if (session.blockKey != blockKey(block) || !session.oreId.equals(ore.getId())) {
            return;
        }
        session.ticksSinceHoldSignal = 0;
        ensureFrozen(player, session);
    }

    private void resetForRelease(Player player) {
        Session session = sessions.remove(player.getUniqueId());
        restoreBreakSpeed(player);
        if (session == null) {
            return;
        }
        session.progress = 0f;
        session.holding = false;
        clearClientBreakState(player, session);
    }

    private void tick() {
        Iterator<Map.Entry<UUID, Session>> it = sessions.entrySet().iterator();

        while (it.hasNext()) {
            Map.Entry<UUID, Session> entry = it.next();
            Session session = entry.getValue();
            Player player = plugin.getServer().getPlayer(entry.getKey());
            if (player == null || !player.isOnline()) {
                it.remove();
                continue;
            }

            Block block = blockAt(session);
            if (block == null) {
                restoreBreakSpeed(player);
                it.remove();
                continue;
            }

            Optional<OreDefinition> oreOpt = plugin.getOreManager().getOre(session.oreId);
            if (oreOpt.isEmpty()
                    || !OreTracker.isTrackedCached(session.worldId, session.x, session.y, session.z)) {
                clearClientBreakState(player, session);
                restoreBreakSpeed(player);
                it.remove();
                continue;
            }

            OreDefinition ore = oreOpt.get();
            Block target = player.getTargetBlockExact(5);
            boolean aiming = target != null && blockKey(target) == session.blockKey;
            if (!aiming && ore.usesDisplayHost()) {
                aiming = isAimingDisplayHost(player, session);
            }

            if (!aiming) {
                session.ticksSinceHoldSignal++;
                if (session.ticksSinceHoldSignal > HOLD_TIMEOUT_TICKS) {
                    clearClientBreakState(player, session);
                    restoreBreakSpeed(player);
                    it.remove();
                }
                continue;
            }

            if (!session.holding) {
                clearClientBreakState(player, session);
                restoreBreakSpeed(player);
                it.remove();
                continue;
            }

            // Hold watchdog: no START/swing means mouse was released (CANCELLED may be missing)
            session.ticksSinceHoldSignal++;
            if (session.ticksSinceHoldSignal > HOLD_TIMEOUT_TICKS) {
                session.progress = 0f;
                clearClientBreakState(player, session);
                restoreBreakSpeed(player);
                it.remove();
                continue;
            }

            ensureFrozen(player, session);

            ItemStack tool = player.getInventory().getItemInMainHand();
            float seconds = ToolTier.digSeconds(tool, ore.getHardness());
            float stepPerTick = 1.0f / Math.max(1.0f, seconds * 20.0f);
            session.progress = Math.min(1.0f, session.progress + stepPerTick);

            syncCrack(player, block, session);

            if (session.progress >= 1.0f) {
                if (isOutsiderClaimBlock(player, block)) {
                    clearClientBreakState(player, session);
                    restoreBreakSpeed(player);
                    it.remove();
                    player.sendBlockChange(block.getLocation(), block.getBlockData());
                    playClaimDeny(player, block);
                    continue;
                }
                it.remove();
                player.sendBlockDamage(block.getLocation(), 0f, entityId(player, block));
                restoreBreakSpeed(player);
                breakOre(player, block, ore, tool);
            }
        }
    }

    /** True if the player is looking at the runestone Interaction / ItemDisplay. */
    private boolean isAimingDisplayHost(Player player, Session session) {
        RunestoneDisplayService displays = plugin.getRunestoneDisplayService();
        if (displays == null) {
            return false;
        }
        var result = player.rayTraceEntities(5, true);
        if (result == null || result.getHitEntity() == null) {
            return false;
        }
        return displays.blockFromEntity(result.getHitEntity())
                .filter(b -> blockKey(b) == session.blockKey)
                .isPresent();
    }

    private void ensureFrozen(Player player, Session session) {
        if (session.speedFrozen) {
            return;
        }
        AttributeInstance attr = player.getAttribute(Attribute.BLOCK_BREAK_SPEED);
        if (attr == null) {
            return;
        }
        attr.getModifiers().stream()
                .filter(mod -> mod.getKey().equals(breakSpeedKey))
                .forEach(attr::removeModifier);
        attr.addModifier(new AttributeModifier(
                breakSpeedKey,
                -1.0,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1
        ));
        session.speedFrozen = true;
    }

    private void restoreBreakSpeed(Player player) {
        AttributeInstance attr = player.getAttribute(Attribute.BLOCK_BREAK_SPEED);
        if (attr == null) {
            return;
        }
        attr.getModifiers().stream()
                .filter(mod -> mod.getKey().equals(breakSpeedKey))
                .forEach(attr::removeModifier);
    }

    /** Send crack packet only when the visual stage (0–9) changes. */
    private static void syncCrack(Player player, Block block, Session session) {
        int stage = crackStage(session.progress);
        if (stage == session.lastCrackStage) {
            return;
        }
        session.lastCrackStage = stage;
        float damage = stage <= 0 ? 0f : Math.min(0.9f, Math.max(0.05f, stage / 10f));
        player.sendBlockDamage(block.getLocation(), damage, entityId(player, block));
    }

    private static int crackStage(float progress) {
        if (progress <= 0f) {
            return 0;
        }
        return Math.min(9, Math.max(1, (int) (progress * 10f)));
    }

    public void breakOre(Player player, Block block, OreDefinition ore, ItemStack tool) {
        breakOreInternal(player, block, ore, tool, false);
    }

    /**
     * Breaks a tracked custom ore / decorative block with proper custom drops.
     * Used by siege weapons so note-block hosts do not drop vanilla note blocks.
     *
     * @return true if the block was a custom ore/block and was handled
     */
    public boolean breakCustomBlock(Block block, Player player, ItemStack tool) {
        if (block == null) {
            return false;
        }
        Optional<OreDefinition> oreOpt = plugin.getOreManager().findOreForBlock(block);
        if (oreOpt.isPresent()) {
            // Siege breach always yields drops (ignore tool-tier gate).
            breakOreInternal(player, block, oreOpt.get(), tool, true);
            return true;
        }
        // Orphan tracked note block with missing definition — clear without vanilla note drop.
        if (OreTracker.getOreId(block).isPresent()) {
            if (plugin.getRunestoneDisplayService() != null) {
                plugin.getRunestoneDisplayService().removeVisual(block);
            }
            OreTracker.unmark(block);
            block.setType(Material.AIR, true);
            plugin.getLightService().updateAround(block);
            return true;
        }
        return false;
    }

    /**
     * Outsiders cannot hardness-mine custom blocks inside an active claim —
     * those must be breached with siege weapons (HP pool).
     */
    private boolean isOutsiderClaimBlock(Player player, Block block) {
        if (player == null || block == null) {
            return false;
        }
        SiegeService siege = plugin.getSiegeService();
        if (siege == null) {
            return false;
        }
        Optional<SiegeCore> claimOpt = siege.findClaimAt(block);
        if (claimOpt.isEmpty()) {
            return false;
        }
        SiegeCore claim = claimOpt.get();
        if (claim.getState() == CoreState.DECAYED) {
            return false;
        }
        return !siege.isMember(claim, player.getUniqueId());
    }

    /** Same deny feedback as soft Protected blocks without a siege weapon. */
    private static void playClaimDeny(Player player, Block block) {
        player.playSound(block.getLocation(), Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.7f, 1.4f);
        SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Need a ", SiegeFeedback.DENY), SiegeFeedback.label("siege tool")));
    }

    private void breakOreInternal(
            Player player, Block block, OreDefinition ore, ItemStack tool, boolean siegeBypassTier
    ) {
        // Normal dig must never breach claim walls; siege breach uses siegeBypassTier.
        if (!siegeBypassTier && isOutsiderClaimBlock(player, block)) {
            if (player != null) {
                player.sendBlockChange(block.getLocation(), block.getBlockData());
            }
            return;
        }
        OreTracker.unmark(block);
        if (ore.usesDisplayHost() && plugin.getRunestoneDisplayService() != null) {
            plugin.getRunestoneDisplayService().removeVisual(block);
        }
        block.setType(Material.AIR, true);
        plugin.getLightService().updateAround(block);

        for (Player nearby : block.getWorld().getPlayers()) {
            if (nearby.getLocation().distanceSquared(block.getLocation()) < 64 * 64) {
                nearby.sendBlockChange(block.getLocation(), Material.AIR.createBlockData());
                nearby.sendBlockDamage(block.getLocation(), 0f, entityId(nearby, block));
            }
        }

        block.getWorld().playSound(block.getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_STONE_BREAK, SoundCategory.BLOCKS, 1f, 0.8f);
        block.getWorld().spawnParticle(
                Particle.BLOCK,
                block.getLocation().add(0.5, 0.5, 0.5),
                40,
                0.3,
                0.3,
                0.3,
                Material.STONE.createBlockData()
        );

        if (!siegeBypassTier && !ToolTier.canHarvest(tool, ore.getMinTier())) {
            return;
        }

        if (ore.isDecorativeBlock()) {
            int amount = ore.getDropAmount();
            if (ore.isFortune() && tool != null) {
                amount += fortuneBonus(tool.getEnchantmentLevel(Enchantment.FORTUNE), amount);
            }
            block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), ore.createOreBlockItem(amount));
        } else if (ore.isSilkTouch()
                && tool != null
                && tool.getEnchantmentLevel(Enchantment.SILK_TOUCH) > 0) {
            block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), ore.createOreBlockItem(1));
        } else {
            int amount = ore.getRandomDropAmount();
            if (ore.isFortune() && tool != null) {
                amount += fortuneBonus(tool.getEnchantmentLevel(Enchantment.FORTUNE), amount);
            }
            block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5),
                    plugin.getOreManager().createDropItem(ore, amount));
            if (player != null) {
                player.giveExp(3);
            }
        }

        if (player != null) {
            damageTool(player, tool);
        }
    }

    private void clearClientBreakState(Player player, Session session) {
        Block block = blockAt(session);
        if (block == null) {
            return;
        }
        player.sendBlockDamage(block.getLocation(), 0f, entityId(player, block));
        session.lastCrackStage = -1;
        if (OreTracker.isTrackedCached(session.worldId, session.x, session.y, session.z)) {
            player.sendBlockChange(block.getLocation(), block.getBlockData());
        }
    }

    private Block blockAt(Session session) {
        var world = plugin.getServer().getWorld(session.worldId);
        if (world == null) {
            return null;
        }
        return world.getBlockAt(session.x, session.y, session.z);
    }

    private static int entityId(Player player, Block block) {
        return player.getEntityId() ^ block.hashCode();
    }

    private static long blockKey(Block block) {
        return (((long) block.getX() & 0x3FFFFFFL) << 38)
                | (((long) block.getZ() & 0x3FFFFFFL) << 12)
                | ((long) block.getY() & 0xFFFL);
    }

    private static void damageTool(Player player, ItemStack tool) {
        if (tool == null || player.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        ItemMeta meta = tool.getItemMeta();
        if (!(meta instanceof Damageable damageable)) {
            return;
        }
        if (tool.getType().getMaxDurability() <= 0) {
            return;
        }
        int unbreaking = tool.getEnchantmentLevel(Enchantment.UNBREAKING);
        if (unbreaking > 0 && ThreadLocalRandom.current().nextInt(unbreaking + 1) > 0) {
            return;
        }
        int damage = damageable.getDamage() + 1;
        if (damage >= tool.getType().getMaxDurability()) {
            player.getInventory().setItemInMainHand(null);
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 1f, 1f);
            return;
        }
        damageable.setDamage(damage);
        tool.setItemMeta(meta);
    }

    private static int fortuneBonus(int fortuneLevel, int baseAmount) {
        if (fortuneLevel <= 0) {
            return 0;
        }
        int bonus = 0;
        for (int i = 0; i < baseAmount; i++) {
            if (ThreadLocalRandom.current().nextInt(fortuneLevel + 2) > 1) {
                bonus += ThreadLocalRandom.current().nextInt(fortuneLevel + 1);
            }
        }
        return bonus;
    }

    private static final class Session {
        private final long blockKey;
        private final UUID worldId;
        private final int x;
        private final int y;
        private final int z;
        private final String oreId;
        private float progress;
        private boolean holding;
        private int ticksSinceHoldSignal;
        private boolean speedFrozen;
        private int lastCrackStage = -1;

        private Session(long blockKey, UUID worldId, int x, int y, int z, String oreId) {
            this.blockKey = blockKey;
            this.worldId = worldId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.oreId = oreId;
        }
    }
}
