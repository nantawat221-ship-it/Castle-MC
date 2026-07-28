package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.ChatColor;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Small per-player locale layer for new Siege messages. */
public final class SiegeLocale {
    private final NamespacedKey localeKey;
    private final Map<String, YamlConfiguration> bundles = new HashMap<>();

    public SiegeLocale(CustomOrePlugin plugin) {
        this.localeKey = new NamespacedKey(plugin, "siege_locale");
        load(plugin, "en");
        load(plugin, "th");
    }

    public boolean setLocale(Player player, String locale) {
        String normalized = locale == null ? "" : locale.toLowerCase(Locale.ROOT);
        if (!bundles.containsKey(normalized)) {
            return false;
        }
        player.getPersistentDataContainer().set(localeKey, PersistentDataType.STRING, normalized);
        return true;
    }

    public String getLocale(Player player) {
        if (player == null) {
            return "en";
        }
        String locale = player.getPersistentDataContainer().get(localeKey, PersistentDataType.STRING);
        return bundles.containsKey(locale) ? locale : "en";
    }

    public void msg(Player player, String key, String... placeholders) {
        if (player == null) {
            return;
        }
        String message = bundles.getOrDefault(getLocale(player), bundles.get("en"))
                .getString(key, bundles.get("en").getString(key, key));
        for (int i = 0; i + 1 < placeholders.length; i += 2) {
            message = message.replace("{" + placeholders[i] + "}", placeholders[i + 1]);
        }
        player.sendMessage(ChatColor.translateAlternateColorCodes('&', message));
    }

    private void load(CustomOrePlugin plugin, String locale) {
        try (var stream = plugin.getResource("lang/" + locale + ".yml")) {
            if (stream == null) {
                throw new IllegalStateException("Missing language resource: " + locale);
            }
            bundles.put(locale, YamlConfiguration.loadConfiguration(
                    new InputStreamReader(stream, StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            plugin.getLogger().warning("Could not load " + locale + " Siege locale: " + ex.getMessage());
            bundles.put(locale, new YamlConfiguration());
        }
    }
}
