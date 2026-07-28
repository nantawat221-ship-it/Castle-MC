package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-driven Castle Core digs (same hardness sync as custom ores):
 * freeze {@link Attribute#BLOCK_BREAK_SPEED}, progress by Core Breaker dig time, crack via packets.
 */
public final class CoreMiningService {

    private static final int HOLD_TIMEOUT_TICKS = 10;

    private final CustomOrePlugin plugin;
    private final NamespacedKey breakSpeedKey;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private BukkitTask ticker;

    public CoreMiningService(CustomOrePlugin plugin) {
        this.plugin = plugin;
        this.breakSpeedKey = new NamespacedKey(plugin, "castle_core_dig");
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

    public void abort(Player player) {
        Session session = sessions.remove(player.getUniqueId());
        restoreBreakSpeed(player);
        if (session == null) {
            return;
        }
        clearClientBreakState(player, session);
    }

    public boolean isDigging(Player player) {
        return sessions.containsKey(player.getUniqueId());
    }

    /** Dig START: begin hold + freeze client break speed. */
    public void beginDig(Player player, Block block, SiegeCore core) {
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        if (plugin.getMiningService() != null) {
            plugin.getMiningService().abort(player);
        }

        if (core.getState() == CoreState.DECAYED || core.getState() == CoreState.DOWNED) {
            abort(player);
            return;
        }
        if (plugin.getSiegeService().isMember(core, player.getUniqueId())) {
            abort(player);
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("You cannot mine your own ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Core"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
            return;
        }
        if (!plugin.getSiegeService().canAssaultClaim(player, core)) {
            abort(player);
            SiegeFeedback.denyMessage(player, "Place a Raid Flag to declare war.");
            return;
        }

        Optional<Integer> breakerOpt = plugin.getSiegeItems()
                .readCoreBreakerTier(player.getInventory().getItemInMainHand());
        if (breakerOpt.isEmpty()) {
            abort(player);
            SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Need a ", SiegeFeedback.DENY), SiegeFeedback.label("Core Breaker"), SiegeFeedback.plain(" to mine ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Cores"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
            player.sendBlockChange(block.getLocation(), block.getBlockData());
            return;
        }

        int breakerTier = breakerOpt.get();
        int mineMs = plugin.getSiegeConfig().getCoreMineMillis(breakerTier, core.getTier().toNumber());
        long key = blockKey(block);
        Session session = sessions.get(player.getUniqueId());

        if (session == null
                || session.blockKey != key
                || !session.coreId.equals(core.getId())
                || session.breakerTier != breakerTier
                || session.mineMs != mineMs) {
            if (session != null) {
                clearClientBreakState(player, session);
            }
            session = new Session(
                    key,
                    block.getWorld().getUID(),
                    block.getX(),
                    block.getY(),
                    block.getZ(),
                    core.getId(),
                    breakerTier,
                    mineMs
            );
            sessions.put(player.getUniqueId(), session);
        }

        session.holding = true;
        session.ticksSinceHoldSignal = 0;
        // Digging the core counts as raid activity (keeps idle timer alive).
        if (!plugin.getSiegeService().isMember(core, player.getUniqueId())) {
            plugin.getSiegeService().refreshRaidTimer(core, player.getUniqueId());
        }
        ensureFrozen(player, session);
        player.sendBlockChange(block.getLocation(), block.getBlockData());
        syncCrack(player, block, session);
        float remaining = Math.max(0f, 1f - session.progress);
        int secondsLeft = Math.max(1, (int) Math.ceil(mineMs * remaining / 1000.0));
        SiegeFeedback.info(player, SiegeFeedback.line(SiegeFeedback.INFO,
                SiegeFeedback.label("Core Breaker T" + breakerTier),
                SiegeFeedback.plain(" → ", SiegeFeedback.HINT),
                SiegeFeedback.label(core.getTier().displayName()),
                SiegeFeedback.plain(" … ", SiegeFeedback.HINT),
                SiegeFeedback.value(Math.round(remaining * 100f) + "%"),
                SiegeFeedback.sep(),
                SiegeFeedback.value(secondsLeft + "s")));
    }

    public void onDigCancelled(Player player) {
        resetForRelease(player);
    }

    public void onClientFinishedEarly(Player player, Block block, SiegeCore core) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || session.blockKey != blockKey(block) || !session.coreId.equals(core.getId())) {
            beginDig(player, block, core);
            return;
        }
        if (!session.holding) {
            resetForRelease(player);
            return;
        }
        session.ticksSinceHoldSignal = 0;
        ensureFrozen(player, session);
        player.sendBlockChange(block.getLocation(), block.getBlockData());
        syncCrack(player, block, session);
    }

    public void continueDig(Player player, Block block, SiegeCore core) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || !session.holding) {
            return;
        }
        if (session.blockKey != blockKey(block) || !session.coreId.equals(core.getId())) {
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
        clearClientBreakState(player, session);
        resetCoreDigProgress(session.coreId);
    }

    private void resetCoreDigProgress(UUID coreId) {
        SiegeService siege = plugin.getSiegeService();
        if (siege == null) {
            return;
        }
        // Only clear boss-bar HP if nobody else is still digging this core.
        for (Session other : sessions.values()) {
            if (other.coreId.equals(coreId) && other.holding) {
                return;
            }
        }
        siege.getCore(coreId).ifPresent(core -> {
            core.setRaidDigDamage(0f);
            siege.getBossBars().update(core);
        });
    }

    private void tick() {
        SiegeService siege = plugin.getSiegeService();
        if (siege == null) {
            return;
        }
        Iterator<Map.Entry<UUID, Session>> it = sessions.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Session> entry = it.next();
            Session session = entry.getValue();
            Player player = plugin.getServer().getPlayer(entry.getKey());
            if (player == null || !player.isOnline()) {
                resetCoreDigProgress(session.coreId);
                it.remove();
                continue;
            }

            Block block = blockAt(session);
            Optional<SiegeCore> coreOpt = siege.getCore(session.coreId);
            if (block == null || coreOpt.isEmpty()) {
                restoreBreakSpeed(player);
                it.remove();
                continue;
            }
            SiegeCore core = coreOpt.get();
            if (core.getState() == CoreState.DECAYED || core.getState() == CoreState.DOWNED
                    || core.getX() != session.x || core.getY() != session.y || core.getZ() != session.z) {
                clearClientBreakState(player, session);
                restoreBreakSpeed(player);
                it.remove();
                continue;
            }
            if (!siege.canAssaultClaim(player, core)) {
                clearClientBreakState(player, session);
                restoreBreakSpeed(player);
                it.remove();
                resetCoreDigProgress(session.coreId);
                SiegeFeedback.denyMessage(player, "Place a Raid Flag to declare war.");
                continue;
            }

            Block target = player.getTargetBlockExact(5);
            boolean aiming = target != null && blockKey(target) == session.blockKey;
            if (!aiming) {
                session.ticksSinceHoldSignal++;
                if (session.ticksSinceHoldSignal > HOLD_TIMEOUT_TICKS) {
                    clearClientBreakState(player, session);
                    restoreBreakSpeed(player);
                    it.remove();
                    resetCoreDigProgress(session.coreId);
                }
                continue;
            }

            if (!session.holding) {
                clearClientBreakState(player, session);
                restoreBreakSpeed(player);
                it.remove();
                resetCoreDigProgress(session.coreId);
                continue;
            }

            // Still aiming at the core — keep digging. Release is CANCELLED_DIGGING or look-away.
            session.ticksSinceHoldSignal = 0;

            Optional<Integer> breakerOpt = plugin.getSiegeItems()
                    .readCoreBreakerTier(player.getInventory().getItemInMainHand());
            if (breakerOpt.isEmpty() || breakerOpt.get() != session.breakerTier) {
                session.progress = 0f;
                clearClientBreakState(player, session);
                restoreBreakSpeed(player);
                it.remove();
                resetCoreDigProgress(session.coreId);
                SiegeFeedback.denyMessage(player, SiegeFeedback.line(SiegeFeedback.DENY, SiegeFeedback.plain("Need a ", SiegeFeedback.DENY), SiegeFeedback.label("Core Breaker"), SiegeFeedback.plain(" to mine ", SiegeFeedback.DENY), SiegeFeedback.label("Castle Cores"), SiegeFeedback.plain(".", SiegeFeedback.DENY)));
                continue;
            }

            ensureFrozen(player, session);
            float seconds = Math.max(1.0f, session.mineMs / 1000.0f);
            float stepPerTick = 1.0f / Math.max(1.0f, seconds * 20.0f);
            session.progress = Math.min(1.0f, session.progress + stepPerTick);
            core.setRaidDigDamage(session.progress);
            syncCrack(player, block, session);
            siege.getBossBars().update(core);

            float remaining = Math.max(0f, 1f - session.progress);
            int secondsLeft = Math.max(1, (int) Math.ceil(seconds * remaining));
            int pct = Math.round(remaining * 100f);
            if (session.lastActionBarSecond != secondsLeft) {
                session.lastActionBarSecond = secondsLeft;
                SiegeFeedback.info(player, SiegeFeedback.line(SiegeFeedback.INFO,
                        SiegeFeedback.label("Core Breaker T" + session.breakerTier),
                        SiegeFeedback.plain(" → ", SiegeFeedback.HINT),
                        SiegeFeedback.label(core.getTier().displayName()),
                        SiegeFeedback.plain(" … ", SiegeFeedback.HINT),
                        SiegeFeedback.value(pct + "%"),
                        SiegeFeedback.sep(),
                        SiegeFeedback.value(secondsLeft + "s")));
            }

            if (session.progress >= 1.0f) {
                it.remove();
                player.sendBlockDamage(block.getLocation(), 0f, entityId(player, block));
                restoreBreakSpeed(player);
                siege.downCore(core, player);
            }
        }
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

    private void clearClientBreakState(Player player, Session session) {
        Block block = blockAt(session);
        if (block == null) {
            return;
        }
        player.sendBlockDamage(block.getLocation(), 0f, entityId(player, block));
        session.lastCrackStage = -1;
        player.sendBlockChange(block.getLocation(), block.getBlockData());
    }

    private Block blockAt(Session session) {
        var world = plugin.getServer().getWorld(session.worldId);
        if (world == null) {
            return null;
        }
        return world.getBlockAt(session.x, session.y, session.z);
    }

    private static int entityId(Player player, Block block) {
        return 0x60000000 ^ player.getEntityId() ^ block.hashCode();
    }

    private static long blockKey(Block block) {
        return (((long) block.getX() & 0x3FFFFFFL) << 38)
                | (((long) block.getZ() & 0x3FFFFFFL) << 12)
                | ((long) block.getY() & 0xFFFL);
    }

    private static final class Session {
        private final long blockKey;
        private final UUID worldId;
        private final int x;
        private final int y;
        private final int z;
        private final UUID coreId;
        private final int breakerTier;
        private final int mineMs;
        private float progress;
        private boolean holding;
        private int ticksSinceHoldSignal;
        private boolean speedFrozen;
        private int lastCrackStage = -1;
        private int lastActionBarSecond = -1;

        private Session(
                long blockKey,
                UUID worldId,
                int x,
                int y,
                int z,
                UUID coreId,
                int breakerTier,
                int mineMs
        ) {
            this.blockKey = blockKey;
            this.worldId = worldId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.coreId = coreId;
            this.breakerTier = breakerTier;
            this.mineMs = mineMs;
        }
    }
}
