package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Persistent per-player supply used to deploy siege equipment.
 */
public final class SiegeSupplyService implements Listener {
    private static final String OBJECTIVE_NAME = "cop_supply";
    private static final String ENTRY = ChatColor.GOLD + "Supply";

    private final CustomOrePlugin plugin;
    private final SiegeConfig config;
    private final SiegeItems items;
    private final File file;
    private final Map<UUID, Integer> supply = new HashMap<>();
    private final Map<UUID, Scoreboard> previousBoards = new HashMap<>();
    private BukkitTask ticker;

    public SiegeSupplyService(CustomOrePlugin plugin, SiegeConfig config, SiegeItems items) {
        this.plugin = plugin;
        this.config = config;
        this.items = items;
        this.file = new File(plugin.getDataFolder(), "siege-supply.yml");
        load();
    }

    public void start() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        for (Player player : Bukkit.getOnlinePlayers()) {
            loadPlayer(player);
            updateScoreboard(player);
        }
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                int current = get(player);
                if (current < config.getSupplyMax()) {
                    set(player, current + config.getSupplyRegenPerSecond());
                } else {
                    updateScoreboard(player);
                }
            }
        }, 20L, 20L);
    }

    public void stop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            clearScoreboard(player);
        }
        save();
    }

    public int get(Player player) {
        if (player == null) {
            return config.getSupplyMax();
        }
        return supply.computeIfAbsent(player.getUniqueId(), ignored -> config.getSupplyMax());
    }

    public boolean trySpend(Player player, int cost) {
        int normalized = Math.max(0, cost);
        int current = get(player);
        if (current < normalized) {
            SiegeFeedback.denyMessage(player, "Not enough Siege Supply (" + current + "/"
                    + config.getSupplyMax() + "; need " + normalized + ").");
            updateScoreboard(player);
            return false;
        }
        set(player, current - normalized);
        return true;
    }

    public void refund(Player player, int amount) {
        if (player != null && amount > 0) {
            set(player, get(player) + amount);
        }
    }

    public void set(Player player, int amount) {
        if (player == null) {
            return;
        }
        supply.put(player.getUniqueId(), Math.max(0, Math.min(config.getSupplyMax(), amount)));
        updateScoreboard(player);
    }

    public void updateScoreboard(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (!shouldShow(player)) {
            clearScoreboard(player);
            return;
        }
        Scoreboard board = player.getScoreboard();
        Objective existing = board.getObjective(OBJECTIVE_NAME);
        if (existing == null || existing.getDisplaySlot() != DisplaySlot.SIDEBAR) {
            ScoreboardManager manager = Bukkit.getScoreboardManager();
            if (manager == null) {
                return;
            }
            if (!previousBoards.containsKey(player.getUniqueId())) {
                previousBoards.put(player.getUniqueId(), board);
            }
            board = manager.getNewScoreboard();
            existing = board.registerNewObjective(OBJECTIVE_NAME, Criteria.DUMMY,
                    ChatColor.GOLD + "Siege Supply");
            existing.setDisplaySlot(DisplaySlot.SIDEBAR);
            player.setScoreboard(board);
        }
        for (String entry : board.getEntries()) {
            if (entry.startsWith(ENTRY)) {
                board.resetScores(entry);
            }
        }
        existing.getScore(ENTRY + ChatColor.WHITE + " " + get(player) + "/" + config.getSupplyMax()).setScore(1);
    }

    public void clearScoreboard(Player player) {
        if (player == null) {
            return;
        }
        Scoreboard previous = previousBoards.remove(player.getUniqueId());
        if (previous != null) {
            player.setScoreboard(previous);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        loadPlayer(event.getPlayer());
        updateScoreboard(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        save();
        clearScoreboard(event.getPlayer());
    }

    @EventHandler
    public void onHeldItem(PlayerItemHeldEvent event) {
        Bukkit.getScheduler().runTask(plugin, () -> updateScoreboard(event.getPlayer()));
    }

    private boolean shouldShow(Player player) {
        return get(player) < config.getSupplyMax() || isSiegePlaceable(player.getInventory().getItemInMainHand());
    }

    private boolean isSiegePlaceable(ItemStack item) {
        return items.readToolType(item)
                .map(type -> config.supplyCost(type.name().toLowerCase()) > 0)
                .orElseGet(() -> items.isCatapultExplosive(item));
    }

    private void load() {
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String key : yaml.getKeys(false)) {
            try {
                supply.put(UUID.fromString(key), Math.max(0, Math.min(config.getSupplyMax(), yaml.getInt(key))));
            } catch (IllegalArgumentException ignored) {
                plugin.getLogger().warning("Ignoring invalid siege supply player id: " + key);
            }
        }
    }

    private void loadPlayer(Player player) {
        supply.putIfAbsent(player.getUniqueId(), config.getSupplyMax());
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, Integer> entry : supply.entrySet()) {
            yaml.set(entry.getKey().toString(), entry.getValue());
        }
        try {
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save siege supply: " + e.getMessage());
        }
    }
}
