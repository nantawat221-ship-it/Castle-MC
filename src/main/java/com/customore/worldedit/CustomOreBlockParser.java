package com.customore.worldedit;

import com.customore.CustomOrePlugin;
import com.customore.ore.OreDefinition;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extension.input.InputParseException;
import com.sk89q.worldedit.extension.input.NoMatchException;
import com.sk89q.worldedit.extension.input.ParserContext;
import com.sk89q.worldedit.internal.registry.InputParser;
import com.sk89q.worldedit.world.block.BaseBlock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Lets WorldEdit/FAWE accept custom ore/block ids as block names:
 * {@code //set mythril}, {@code //replace reinforce_plank stone},
 * {@code //set reinforce5}, etc.
 */
final class CustomOreBlockParser extends InputParser<BaseBlock> {

    private static final String[] NAMESPACES = {"customore:", "csi:", "ore:"};

    private final CustomOrePlugin plugin;

    CustomOreBlockParser(WorldEdit worldEdit, CustomOrePlugin plugin) {
        super(worldEdit);
        this.plugin = plugin;
    }

    @Override
    public BaseBlock parseFromInput(String input, ParserContext context) throws InputParseException {
        if (input == null || input.isBlank()) {
            return null;
        }
        String raw = input.trim();
        boolean namespaced = hasNamespace(raw);
        boolean reinforceAlias = isReinforceAlias(stripNamespace(raw.toLowerCase(Locale.ROOT)));
        Optional<OreDefinition> ore = resolve(raw);
        if (ore.isEmpty()) {
            if (namespaced || reinforceAlias) {
                throw new NoMatchException("Unknown custom block '" + raw + "'. Try /csi list");
            }
            return null;
        }
        return BukkitAdapter.adapt(ore.get().createBlockData()).toBaseBlock();
    }

    @Override
    public Stream<String> getSuggestions(String input, ParserContext context) {
        String prefix = input == null ? "" : input.trim().toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String id : plugin.getOreManager().getAll().keySet()) {
            suggest(out, id, prefix);
            suggest(out, "customore:" + id, prefix);
        }
        if (plugin.getSiegeConfig() != null) {
            for (int tier = 1; tier <= 12; tier++) {
                suggest(out, "reinforce" + tier, prefix);
                suggest(out, "protection" + tier, prefix);
            }
        }
        return out.stream().sorted().distinct();
    }

    private static void suggest(List<String> out, String candidate, String prefix) {
        if (prefix.isEmpty() || candidate.startsWith(prefix)) {
            out.add(candidate);
        }
    }

    private Optional<OreDefinition> resolve(String input) {
        String key = stripNamespace(input.trim().toLowerCase(Locale.ROOT));
        if (key.isEmpty()) {
            return Optional.empty();
        }
        Optional<OreDefinition> direct = plugin.getOreManager().getOre(key);
        if (direct.isPresent()) {
            return direct;
        }
        // reinforce_brick_stairs → default north-facing world block
        if (key.endsWith("_stairs")) {
            Optional<OreDefinition> stairs = plugin.getOreManager().getOre(key + "_n");
            if (stairs.isPresent()) {
                return stairs;
            }
        }
        // reinforce1 / protection12 → siege.yml block-id (e.g. reinforce_plank)
        Optional<OreDefinition> byTier = resolveReinforceTierAlias(key);
        if (byTier.isPresent()) {
            return byTier;
        }
        // Allow mythril_ore / mythril_block style aliases.
        if (key.endsWith("_ore")) {
            Optional<OreDefinition> ore = plugin.getOreManager().getOre(key.substring(0, key.length() - 4));
            if (ore.isPresent() && ore.get().getKind() == OreDefinition.Kind.ORE) {
                return ore;
            }
        }
        if (key.endsWith("_block")) {
            Optional<OreDefinition> block = plugin.getOreManager().getOre(key.substring(0, key.length() - 6));
            if (block.isPresent() && block.get().getKind() == OreDefinition.Kind.BLOCK) {
                return block;
            }
        }
        return Optional.empty();
    }

    private Optional<OreDefinition> resolveReinforceTierAlias(String key) {
        if (plugin.getSiegeConfig() == null) {
            return Optional.empty();
        }
        // reinforce3_slab / reinforce12_stairs / reinforce1_stairs_n
        java.util.regex.Matcher shaped = java.util.regex.Pattern
                .compile("^(reinforce|protection)(\\d{1,2})(_slab|_stairs(?:_[nesw])?)?$")
                .matcher(key);
        if (!shaped.matches()) {
            return Optional.empty();
        }
        int tier;
        try {
            tier = Integer.parseInt(shaped.group(2));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
        Optional<String> blockId = plugin.getSiegeConfig().protectionTier(tier).map(pt -> pt.blockId());
        if (blockId.isEmpty()) {
            return Optional.empty();
        }
        String shape = shaped.group(3);
        String id = blockId.get();
        if (shape == null) {
            return plugin.getOreManager().getOre(id);
        }
        if ("_stairs".equals(shape)) {
            return plugin.getOreManager().getOre(id + "_stairs_n");
        }
        return plugin.getOreManager().getOre(id + shape);
    }

    private static boolean isReinforceAlias(String key) {
        return key.matches("reinforce\\d{1,2}(_slab|_stairs(?:_[nesw])?)?")
                || key.matches("protection\\d{1,2}(_slab|_stairs(?:_[nesw])?)?");
    }

    private static boolean hasNamespace(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        for (String ns : NAMESPACES) {
            if (lower.startsWith(ns)) {
                return true;
            }
        }
        return false;
    }

    private static String stripNamespace(String lower) {
        for (String ns : NAMESPACES) {
            if (lower.startsWith(ns)) {
                return lower.substring(ns.length());
            }
        }
        return lower;
    }
}
