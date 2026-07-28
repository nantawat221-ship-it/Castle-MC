package com.customore.siege;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared action-bar feedback: consistent colors by intent, bold emphasis on key parts.
 *
 * <pre>
 * DENY  = red       SUCCESS = green     WARN = gold
 * HINT  = gray      INFO    = white
 * label = aqua bold · action = yellow bold · value = white bold
 * </pre>
 */
public final class SiegeFeedback {

    public static final NamedTextColor DENY = NamedTextColor.RED;
    public static final NamedTextColor SUCCESS = NamedTextColor.GREEN;
    public static final NamedTextColor WARN = NamedTextColor.GOLD;
    public static final NamedTextColor HINT = NamedTextColor.GRAY;
    public static final NamedTextColor INFO = NamedTextColor.WHITE;
    public static final NamedTextColor ACTION = NamedTextColor.YELLOW;
    public static final NamedTextColor LABEL = NamedTextColor.AQUA;
    public static final NamedTextColor MUTED = NamedTextColor.DARK_GRAY;

    private SiegeFeedback() {
    }

    // --- builders -----------------------------------------------------------

    public static Component bold(String text, NamedTextColor color) {
        return Component.text(text == null ? "" : text, color, TextDecoration.BOLD);
    }

    public static Component plain(String text, NamedTextColor color) {
        return Component.text(text == null ? "" : text, color);
    }

    public static Component plain(String text) {
        return plain(text, HINT);
    }

    /** Tool / item / place name — aqua bold. */
    public static Component label(String text) {
        return bold(text, LABEL);
    }

    /** Control / keybind — yellow bold. */
    public static Component action(String text) {
        return bold(text, ACTION);
    }

    /** Number / tier / HP / time — white bold. */
    public static Component value(String text) {
        return bold(text, INFO);
    }

    public static Component sep() {
        return Component.text(" · ", MUTED);
    }

    public static Component dash() {
        return Component.text(" — ", MUTED);
    }

    /** Concatenate parts (nulls skipped). */
    public static Component join(Component... parts) {
        TextComponent.Builder b = Component.text();
        if (parts != null) {
            for (Component part : parts) {
                if (part != null) {
                    b.append(part);
                }
            }
        }
        return b.build();
    }

    /**
     * Build a line. {@link String} parts use {@code base} color;
     * pass {@link Component} for emphasized segments.
     */
    public static Component line(NamedTextColor base, Object... parts) {
        TextComponent.Builder b = Component.text();
        if (parts == null) {
            return b.build();
        }
        for (Object part : parts) {
            if (part == null) {
                continue;
            }
            if (part instanceof Component c) {
                b.append(c);
            } else {
                b.append(Component.text(String.valueOf(part), base));
            }
        }
        return b.build();
    }

    // --- send ---------------------------------------------------------------

    public static void send(Player player, Component message) {
        if (player == null || message == null) {
            return;
        }
        player.sendActionBar(message);
    }

    public static void deny(Player player, Location at, String message) {
        if (player == null) {
            return;
        }
        playDenySound(player, at);
        if (message != null && !message.isBlank()) {
            send(player, plain(message, DENY));
        }
    }

    public static void deny(Player player, Location at, Component message) {
        if (player == null) {
            return;
        }
        playDenySound(player, at);
        send(player, message);
    }

    /** Red action bar without deny sound (caller already played one). */
    public static void denyMessage(Player player, String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        send(player, plain(message, DENY));
    }

    public static void denyMessage(Player player, Component message) {
        send(player, message);
    }

    public static void denyNeedSiegeWeapon(Player player, Location at) {
        deny(player, at, line(DENY,
                plain("Need a ", DENY), label("siege tool"), plain(" on this block", DENY)));
    }

    public static void playDenySound(Player player, Location at) {
        Location soundAt = at != null ? at : (player != null ? player.getLocation() : null);
        if (player == null || soundAt == null) {
            return;
        }
        player.playSound(soundAt, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.PLAYERS, 0.55f, 0.65f);
        player.playSound(soundAt, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.35f, 1.55f);
    }

    public static void softHint(Player player, String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        send(player, plain(message, HINT));
    }

    public static void softHint(Player player, Component message) {
        send(player, message);
    }

    public static void success(Player player, String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        send(player, plain(message, SUCCESS));
    }

    public static void success(Player player, Component message) {
        send(player, message);
    }

    public static void warn(Player player, String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        send(player, plain(message, WARN));
    }

    public static void warn(Player player, Component message) {
        send(player, message);
    }

    public static void info(Player player, String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        send(player, plain(message, INFO));
    }

    public static void info(Player player, Component message) {
        send(player, message);
    }

    public static void giveOrDrop(Player player, ItemStack stack) {
        if (player == null || stack == null || stack.getType().isAir()) {
            return;
        }
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(stack);
        for (ItemStack left : leftover.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), left);
        }
    }

    public static Optional<Double> cooldownSecondsLeft(
            UUID playerId, Map<UUID, Long> cooldownMap, long cooldownMillis, long now
    ) {
        if (playerId == null || cooldownMap == null || cooldownMillis <= 0L) {
            return Optional.empty();
        }
        Long last = cooldownMap.get(playerId);
        if (last == null) {
            return Optional.empty();
        }
        long elapsed = now - last;
        if (elapsed >= cooldownMillis) {
            return Optional.empty();
        }
        return Optional.of((cooldownMillis - elapsed) / 1000.0);
    }

    public static boolean onCooldown(
            Player player,
            Map<UUID, Long> cooldownMap,
            long cooldownMillis,
            String toolLabel
    ) {
        if (player == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        Optional<Double> left = cooldownSecondsLeft(player.getUniqueId(), cooldownMap, cooldownMillis, now);
        if (left.isEmpty()) {
            return false;
        }
        playDenySound(player, player.getLocation());
        warn(player, line(WARN,
                label(toolLabel), plain(" cooldown ", WARN), value(String.format("%.1fs", left.get()))));
        return true;
    }

    public static Component holdHint(SiegeToolType type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case BOOMSTICK -> line(HINT,
                    label("Boomstick"), sep(), action("Right-click"), plain(" throw"), sep(),
                    plain("auto-fuse on impact"));
            case EXPLOSIVE -> line(HINT,
                    label("Blast Charge"), sep(), action("Right-click"), plain(" floor top to plant"), sep(),
                    action("Flint and Steel"), plain(" to fuse"));
            case BATTERING_RAM -> line(HINT,
                    label("Battering Ram"), sep(), action("Right-click"), plain(" surface to stick"), sep(),
                    plain("auto-smashes"));
            case LARGE_BATTERING_RAM -> line(HINT,
                    label("Large Ram"), sep(), action("Right-click"), plain(" wall or ground to plant"), sep(),
                    action("F"), plain(" hold to strike"), sep(),
                    action("Sneak+left-click"), plain(" retrieve"));
            case FLAME_DRILL -> line(HINT,
                    label("Flame Drill"), sep(), action("Right-click"), plain(" wall to plant"), sep(),
                    plain("bores inward"));
            case SAPPER_CHARGE -> line(HINT,
                    label("Sapper"), sep(), action("Right-click"), plain(" floor beside a wall"), sep(),
                    plain("digs then booms"));
            case SIEGE_LADDER -> line(HINT,
                    label("Siege Ladder"), sep(), action("Right-click"), plain(" wall/floor"), sep(),
                    plain("anyone can climb"), sep(),
                    plain("damage HP · members hold RMB 5s at tip to kick"));
            case CASTLE_GATE -> line(HINT,
                    label("Castle Gate"), sep(), action("Right-click"), plain(" wall/opening"), sep(),
                    plain("claim members open"), sep(),
                    action("Sneak+left-click"), plain(" retrieve"), sep(),
                    plain("no retrieve/plant during siege"));
            case GATE_BRACE -> line(HINT,
                    label("Gate Brace"), sep(), action("Sneak+hold RMB"), plain(" 4s install"), sep(),
                    plain("same to retrieve (empty hand OK)"));
            case BOILING_OIL -> line(HINT,
                    label("Boiling Oil"), sep(), action("Right-click"), plain(" floor to plant"), sep(),
                    plain("faces N/E/S/W"), sep(),
                    action("Hold RMB"), plain(" on cauldron to tip & pour"), sep(),
                    action("Sneak+left-click"), plain(" retrieve"));
            case BINDING_TABLE -> line(HINT,
                    label("Binding Station"), sep(), action("Right-click"), plain(" floor to plant"), sep(),
                    action("Right-click"), plain(" station to bind walls"), sep(),
                    action("Sneak+left-click"), plain(" retrieve"));
            case CATAPULT -> line(HINT,
                    label("Catapult"), sep(), action("Right-click"), plain(" floor to plant"), sep(),
                    plain("load explosive"), sep(), action("F"), plain(" to fire"));
            case REPAIR_WAND -> line(HINT,
                    label("Repair Wand"), sep(), action("Right-click"), plain(" damaged blocks"), sep(),
                    action("Sneak+click"), plain(" recharge"));
            case CORE_BREAKER -> line(HINT,
                    label("Core Breaker"), sep(), action("Left-click"), plain(" "), label("Castle Core"),
                    plain(" to down it"));
            case RAID_FLAG -> line(HINT,
                    label("Raid Flag"), sep(), action("Right-click"), plain(" open ground"), sep(),
                    plain("foreign = war"), sep(), action("Sneak+left-click"), plain(" retrieve"));
            case SLEDGE -> line(HINT,
                    label("Sledge"), sep(), action("Left-click"), plain(" Protected blocks"), sep(),
                    plain("high melee damage"));
            case ACID -> line(HINT,
                    label("Acid"), sep(), action("Left-click"), plain(" Protected blocks"), sep(),
                    plain("corrodes HP"));
        };
    }

    public static Component plantPreviewHint(SiegeToolType type, boolean valid) {
        Component state = valid
                ? bold("Ready to plant", SUCCESS)
                : bold("Cannot plant here", DENY);
        Component detail = switch (type) {
            case CATAPULT -> join(sep(), plain("3×3 footprint"));
            case BATTERING_RAM -> join(sep(), plain("ram will stick to this face"));
            case LARGE_BATTERING_RAM -> join(sep(), plain("wall face or ground in front"), sep(),
                    plain("3×5 footprint"));
            case FLAME_DRILL -> join(sep(), plain("drill bores this block"));
            case SAPPER_CHARGE -> join(sep(), plain("floor plant"), sep(), plain("glow marks target wall"));
            case SIEGE_LADDER -> join(sep(), plain("wall face or floor in front of wall"));
            case CASTLE_GATE -> join(sep(), plain("clear opening on this face"));
            case GATE_BRACE -> join(sep(), plain("sneak+hold RMB 4s from inside"));
            default -> Component.empty();
        };
        return join(state, detail);
    }
}
