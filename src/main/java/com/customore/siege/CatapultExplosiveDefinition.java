package com.customore.siege;

/** One Catapult Explosive tier (damage + blast radius + model). */
public record CatapultExplosiveDefinition(
        int tier,
        int damage,
        int radius,
        int customModelData,
        String displayName
) {
}
