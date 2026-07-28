package com.customore.siege;

import com.customore.CustomOrePlugin;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.List;

/** Routes compact player-facing commands into the existing Siege command handler. */
public final class SiegeAliasCommand implements CommandExecutor, TabCompleter {
    private final SiegeCommand siege;

    public SiegeAliasCommand(CustomOrePlugin plugin) {
        this.siege = new SiegeCommand(plugin, plugin.getSiegeService());
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label,
                             @NotNull String[] args) {
        String mapped = switch (command.getName().toLowerCase()) {
            case "siege" -> "help";
            case "ally" -> "invite";
            case "join" -> "accept";
            case "leavekeep" -> "leave";
            case "supply" -> "supply";
            case "alphakit" -> "alphakit";
            case "raidinfo" -> "raidinfo";
            case "lang" -> "lang";
            default -> "help";
        };
        String[] routed = new String[args.length + 2];
        routed[0] = "siege";
        routed[1] = mapped;
        System.arraycopy(args, 0, routed, 2, args.length);
        return siege.handle(sender, label, routed);
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, @NotNull String[] args) {
        if (command.getName().equalsIgnoreCase("lang") && args.length == 1) {
            return List.of("en", "th").stream().filter(value -> value.startsWith(args[0].toLowerCase())).toList();
        }
        if ((command.getName().equalsIgnoreCase("ally") || command.getName().equalsIgnoreCase("alphakit"))
                && args.length == 1) {
            return Arrays.stream(org.bukkit.Bukkit.getOnlinePlayers().toArray(Player[]::new))
                    .map(Player::getName).filter(name -> name.toLowerCase().startsWith(args[0].toLowerCase())).toList();
        }
        return List.of();
    }
}
