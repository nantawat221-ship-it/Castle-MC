package com.customore.recipe;

import com.customore.CustomOrePlugin;
import com.customore.siege.SiegeService;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Recipe;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Plugin section for custom crafting recipes (recipes.yml).
 * Registered recipes are unlocked into the vanilla recipe book on join.
 */
public final class CustomRecipeService implements Listener {

    private final CustomOrePlugin plugin;
    private final SiegeService siegeService;
    private final Map<String, CustomRecipe> recipes = new LinkedHashMap<>();
    private final List<Object> listeners = new ArrayList<>();
    private final Set<NamespacedKey> recipeBookKeys = new LinkedHashSet<>();
    private boolean enabled;
    private boolean autoUnlockRecipeBook = true;

    public CustomRecipeService(CustomOrePlugin plugin, SiegeService siegeService) {
        this.plugin = plugin;
        this.siegeService = siegeService;
    }

    public void start() {
        stop();
        plugin.saveResourceIfAbsent("recipes.yml");
        File file = new File(plugin.getDataFolder(), "recipes.yml");
        FileConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        enabled = yaml.getBoolean("enabled", true);
        autoUnlockRecipeBook = yaml.getBoolean("auto-unlock-recipe-book", true);
        if (!enabled) {
            plugin.getLogger().info("Custom recipes disabled (recipes.yml).");
            return;
        }

        ConfigurationSection section = yaml.getConfigurationSection("recipes");
        if (section == null) {
            return;
        }

        Logger log = plugin.getLogger();
        for (String id : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(id);
            if (entry == null || !entry.getBoolean("enabled", true)) {
                continue;
            }
            CustomRecipe recipe = createRecipe(id);
            if (recipe == null) {
                log.warning("Unknown custom recipe id in recipes.yml: " + id);
                continue;
            }
            if (recipe instanceof Listener listener) {
                Bukkit.getPluginManager().registerEvents(listener, plugin);
                listeners.add(listener);
            }
            recipe.register();
            recipes.put(recipe.id(), recipe);
        }

        refreshRecipeBookKeys();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        listeners.add(this);

        // Push recipe list + unlock for anyone already online (reload / late start).
        try {
            Bukkit.updateRecipes();
        } catch (Throwable ignored) {
        }
        if (autoUnlockRecipeBook) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                unlockRecipeBook(player);
            }
        }

        log.info("Custom recipes ready: " + recipes.size() + " registered"
                + (autoUnlockRecipeBook ? ", recipe book unlock on join" : "") + ".");
    }

    public void stop() {
        for (CustomRecipe recipe : recipes.values()) {
            try {
                recipe.unregister();
            } catch (Exception ignored) {
            }
        }
        recipes.clear();
        recipeBookKeys.clear();
        for (Object listener : listeners) {
            if (listener instanceof Listener l) {
                HandlerList.unregisterAll(l);
            }
        }
        listeners.clear();
    }

    public void reload() {
        start();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Map<String, CustomRecipe> getRecipes() {
        return Map.copyOf(recipes);
    }

    /** Namespaced keys currently shown / unlockable in the vanilla recipe book. */
    public Set<NamespacedKey> getRecipeBookKeys() {
        return Set.copyOf(recipeBookKeys);
    }

    public void unlockRecipeBook(Player player) {
        if (player == null || recipeBookKeys.isEmpty()) {
            return;
        }
        player.discoverRecipes(recipeBookKeys);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (!autoUnlockRecipeBook || recipeBookKeys.isEmpty()) {
            return;
        }
        Player player = event.getPlayer();
        // Next tick so client recipe sync has settled after join.
        Bukkit.getScheduler().runTask(plugin, () -> unlockRecipeBook(player));
    }

    private void refreshRecipeBookKeys() {
        recipeBookKeys.clear();
        String ns = plugin.getName().toLowerCase(Locale.ROOT);
        Iterator<Recipe> it = Bukkit.recipeIterator();
        while (it.hasNext()) {
            Recipe recipe;
            try {
                recipe = it.next();
            } catch (IllegalArgumentException | IllegalStateException ex) {
                // Paper can throw when a recipe has an empty/invalid result (e.g. failed custom item).
                plugin.getLogger().warning("Skipping invalid recipe during recipe-book scan: " + ex.getMessage());
                continue;
            }
            if (!(recipe instanceof Keyed keyed)) {
                continue;
            }
            NamespacedKey key = keyed.getKey();
            if (ns.equals(key.getNamespace())) {
                recipeBookKeys.add(key);
            }
        }
    }

    private CustomRecipe createRecipe(String id) {
        return switch (id.toLowerCase()) {
            case RepairWandChargeRecipe.ID, "repair-wand-charge", "wand_charge" ->
                    new RepairWandChargeRecipe(plugin, siegeService);
            case RuneShardCraftRecipe.ID, "rune-shard-craft", "rune_shard" ->
                    new RuneShardCraftRecipe(plugin, siegeService);
            case ManaGemCraftRecipe.ID, "mana-gem-craft", "mana_gem",
                 "mana_orb_craft", "mana-orb-craft", "mana_orb",
                 "rune_seal_craft", "rune-seal-craft", "rune_seal" ->
                    new ManaGemCraftRecipe(plugin, siegeService);
            case ManaStoneCraftRecipe.ID, "mana-stone-craft", "mana_stone",
                 "rune_glyph_craft", "rune-glyph-craft", "rune_glyph" ->
                    new ManaStoneCraftRecipe(plugin, siegeService);
            case ManaRuneCraftRecipe.ID, "mana-rune-craft", "mana_rune",
                 "elder_rune_craft", "elder-rune-craft", "elder_rune" ->
                    new ManaRuneCraftRecipe(plugin, siegeService);
            case DenseObsidianCraftRecipe.ID, "dense-obsidian-craft", "dense_obsidian" ->
                    new DenseObsidianCraftRecipe(plugin, siegeService);
            case HellStoneCraftRecipe.ID, "hell-stone-craft", "hell_stone" ->
                    new HellStoneCraftRecipe(plugin, siegeService);
            case ReinforceCraftRecipe.ID, "reinforce-craft", "reinforce" ->
                    new ReinforceCraftRecipe(plugin, siegeService);
            case BindingTableCraftRecipe.ID, "binding-table-craft", "binding_table",
                 "binding_mark_station_craft", "binding-mark-station-craft" ->
                    new BindingTableCraftRecipe(plugin, siegeService);
            case FlameDrillCraftRecipe.ID, "flame-drill-craft", "flame_drill", "flamedrill" ->
                    new FlameDrillCraftRecipe(plugin, siegeService);
            case SapperChargeCraftRecipe.ID, "sapper-charge-craft", "sapper_charge", "sapper" ->
                    new SapperChargeCraftRecipe(plugin, siegeService);
            case SiegeLadderCraftRecipe.ID, "siege-ladder-craft", "siege_ladder", "ladder" ->
                    new SiegeLadderCraftRecipe(plugin, siegeService);
            case CatapultCraftRecipe.ID, "catapult-craft", "catapult" ->
                    new CatapultCraftRecipe(plugin, siegeService);
            case CatapultExplosiveCraftRecipe.ID, "catapult-explosive-craft", "catapult_explosive" ->
                    new CatapultExplosiveCraftRecipe(plugin, siegeService);
            case SiegeGearCraftRecipes.ID, "siege-gear-craft", "siege_gear" ->
                    new SiegeGearCraftRecipes(plugin, siegeService);
            case HireTokenCraftRecipe.ID, "hire-token-craft", "hire_token", "hire-token" ->
                    new HireTokenCraftRecipe(plugin, siegeService);
            default -> null;
        };
    }
}
