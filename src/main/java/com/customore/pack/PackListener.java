package com.customore.pack;

import com.customore.CustomOrePlugin;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

public final class PackListener implements Listener {

    private final CustomOrePlugin plugin;

    public PackListener(CustomOrePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.getServer().getScheduler().runTaskLater(
                plugin,
                () -> plugin.getResourcePackService().sendTo(event.getPlayer()),
                20L
        );
    }
}
