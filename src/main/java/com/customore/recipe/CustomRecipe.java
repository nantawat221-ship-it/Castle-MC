package com.customore.recipe;

/**
 * A plugin-owned custom crafting recipe that can register/unregister with Bukkit.
 */
public interface CustomRecipe {

    /** Stable id matching recipes.yml key. */
    String id();

    void register();

    void unregister();
}
