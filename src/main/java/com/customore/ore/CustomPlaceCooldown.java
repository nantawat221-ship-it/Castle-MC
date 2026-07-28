package com.customore.ore;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Matches vanilla block place cadence (~4 ticks / item-use delay).
 * Manual place paths cancel the normal interact pipeline, so without this
 * players can spam-place custom blocks faster than vanilla.
 */
public final class CustomPlaceCooldown {

    /** Vanilla client item-use / place delay. */
    public static final int PLACE_COOLDOWN_TICKS = 4;

    private static final Map<UUID, Integer> LAST_PLACE_TICK = new ConcurrentHashMap<>();

    private CustomPlaceCooldown() {
    }

    /**
     * @return true if a place is allowed now (and the cooldown is started)
     */
    public static boolean tryAcquire(Player player) {
        if (player == null) {
            return false;
        }
        int now = Bukkit.getCurrentTick();
        UUID id = player.getUniqueId();
        Integer last = LAST_PLACE_TICK.get(id);
        if (last != null && now - last < PLACE_COOLDOWN_TICKS) {
            return false;
        }
        LAST_PLACE_TICK.put(id, now);
        return true;
    }

    public static void clear(Player player) {
        if (player != null) {
            LAST_PLACE_TICK.remove(player.getUniqueId());
        }
    }

    public static void clear(UUID playerId) {
        if (playerId != null) {
            LAST_PLACE_TICK.remove(playerId);
        }
    }
}
