package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shows Castle Core HP on a boss bar for the duration of an active raid.
 */
public final class SiegeBossBarService {

    private static final double VIEW_RANGE_SQ = 96.0 * 96.0;

    private final SiegeService siegeService;
    private final Map<UUID, BossBar> bars = new ConcurrentHashMap<>();

    public SiegeBossBarService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.siegeService = siegeService;
    }

    public void show(SiegeCore core) {
        if (core == null) {
            return;
        }
        BossBar bar = bars.computeIfAbsent(core.getId(), id ->
                Bukkit.createBossBar("Castle Core", BarColor.RED, BarStyle.SEGMENTED_10));
        bar.setVisible(true);
        update(core);
        syncViewers(core, bar);
    }

    public void update(SiegeCore core) {
        if (core == null) {
            return;
        }
        BossBar bar = bars.get(core.getId());
        if (bar == null) {
            if (siegeService.isRaidActive(core) && core.getState() != CoreState.DOWNED) {
                show(core);
            }
            return;
        }
        float hp = Math.max(0f, Math.min(1f, 1f - core.getRaidDigDamage()));
        bar.setProgress(hp);
        int pct = Math.round(hp * 100f);
        String tier = core.getTier().displayName();
        ChatColor hpChat = hp > 0.6f ? ChatColor.GREEN : (hp > 0.3f ? ChatColor.GOLD : ChatColor.DARK_RED);
        bar.setTitle(ChatColor.DARK_RED + "⚔ " + ChatColor.RED + ChatColor.BOLD + tier + " Core"
                + ChatColor.DARK_GRAY + "  —  " + hpChat + pct + "% HP");
        if (hp <= 0.25f) {
            bar.setColor(BarColor.PINK);
        } else if (hp <= 0.5f) {
            bar.setColor(BarColor.YELLOW);
        } else {
            bar.setColor(BarColor.RED);
        }
        syncViewers(core, bar);
    }

    public void hide(UUID coreId) {
        BossBar bar = bars.remove(coreId);
        if (bar == null) {
            return;
        }
        bar.removeAll();
        bar.setVisible(false);
    }

    public void hide(SiegeCore core) {
        if (core != null) {
            hide(core.getId());
        }
    }

    public void tick() {
        for (SiegeCore core : siegeService.getCores().values()) {
            if (siegeService.isRaidActive(core) && core.getState() != CoreState.DOWNED) {
                if (!bars.containsKey(core.getId())) {
                    show(core);
                } else {
                    update(core);
                }
            } else if (bars.containsKey(core.getId())) {
                hide(core);
            }
        }
        bars.keySet().removeIf(id -> !siegeService.getCores().containsKey(id));
    }

    public void removeAll() {
        for (UUID id : new HashSet<>(bars.keySet())) {
            hide(id);
        }
        bars.clear();
    }

    private void syncViewers(SiegeCore core, BossBar bar) {
        World world = Bukkit.getWorld(core.getWorldName());
        if (world == null) {
            bar.removeAll();
            return;
        }
        Set<Player> shouldSee = new HashSet<>();
        double cx = core.getX() + 0.5;
        double cy = core.getY() + 0.5;
        double cz = core.getZ() + 0.5;
        for (Player player : world.getPlayers()) {
            if (!player.getWorld().equals(world)) {
                continue;
            }
            double dx = player.getLocation().getX() - cx;
            double dy = player.getLocation().getY() - cy;
            double dz = player.getLocation().getZ() - cz;
            if (dx * dx + dy * dy + dz * dz <= VIEW_RANGE_SQ) {
                shouldSee.add(player);
            }
        }
        for (Player viewer : new HashSet<>(bar.getPlayers())) {
            if (!shouldSee.contains(viewer)) {
                bar.removePlayer(viewer);
            }
        }
        for (Player player : shouldSee) {
            if (!bar.getPlayers().contains(player)) {
                bar.addPlayer(player);
            }
        }
    }
}
