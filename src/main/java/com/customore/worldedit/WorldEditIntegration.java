package com.customore.worldedit;

import com.customore.CustomOrePlugin;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.util.eventbus.Subscribe;

/**
 * Soft-loads when WorldEdit / FAWE is present.
 * <ul>
 *   <li>Registers custom ore/block ids as WorldEdit block names ({@code //set mythril}).</li>
 *   <li>Keeps {@link com.customore.ore.OreTracker} in sync on set/copy/paste/replace/undo.</li>
 * </ul>
 */
public final class WorldEditIntegration {

    private static Object editSessionListener;
    private static boolean registered;

    private WorldEditIntegration() {
    }

    public static void register(CustomOrePlugin plugin) {
        unregister();
        try {
            // Fail fast if the jar is incomplete / classloader is broken after a soft reload.
            Class.forName("com.customore.worldedit.CustomOreExtent", true,
                    WorldEditIntegration.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("CustomOreExtent missing from plugin jar — rebuild/redeploy", e);
        }

        WorldEdit we = WorldEdit.getInstance();
        we.getBlockFactory().register(new CustomOreBlockParser(we, plugin));
        editSessionListener = new Object() {
            @Subscribe
            public void onEditSession(EditSessionEvent event) {
                try {
                    if (event.getStage() != EditSession.Stage.BEFORE_CHANGE) {
                        return;
                    }
                    if (event.getWorld() == null) {
                        return;
                    }
                    event.setExtent(new CustomOreExtent(event.getExtent(), plugin, event.getWorld()));
                } catch (Throwable t) {
                    plugin.getLogger().warning("WorldEdit extent wrap failed (edit continues without OreTracker sync): "
                            + t.getClass().getSimpleName() + ": " + t.getMessage());
                }
            }
        };
        we.getEventBus().register(editSessionListener);
        registered = true;
        plugin.getLogger().info("WorldEdit hook enabled — use ids from /csi list "
                + "(e.g. //set mythril, //replace customore:firestone stone).");
    }

    /** Drop the EditSession listener so soft-reloads do not leave a dead handler on FAWE's bus. */
    public static void unregister() {
        if (!registered && editSessionListener == null) {
            return;
        }
        try {
            if (editSessionListener != null) {
                WorldEdit.getInstance().getEventBus().unregister(editSessionListener);
            }
        } catch (Throwable ignored) {
            // WorldEdit may already be disabled.
        }
        editSessionListener = null;
        registered = false;
    }
}
