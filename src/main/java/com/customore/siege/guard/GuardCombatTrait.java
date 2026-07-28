package com.customore.siege.guard;

import net.citizensnpcs.api.trait.Trait;
import net.citizensnpcs.api.trait.TraitName;
import org.bukkit.entity.LivingEntity;

/**
 * Citizens trait: target selection + melee/ranged attacks.
 * Combat rules live in {@link CastleGuardService}; this trait is a thin tick hook.
 */
@TraitName("castle_guard_combat")
public final class GuardCombatTrait extends Trait {

    private CastleGuardService service;
    private java.util.UUID guardId;

    public GuardCombatTrait() {
        super("castle_guard_combat");
    }

    public void bind(CastleGuardService service, java.util.UUID guardId) {
        this.service = service;
        this.guardId = guardId;
    }

    public java.util.UUID getGuardId() {
        return guardId;
    }

    @Override
    public void run() {
        if (service == null || guardId == null || npc == null || !npc.isSpawned()) {
            return;
        }
        if (!(npc.getEntity() instanceof LivingEntity living)) {
            return;
        }
        service.tickCombat(guardId, npc, living);
    }

    @Override
    public void onDespawn() {
        // Persistence kept by CastleGuardService — chunk unload must not wipe data.
    }
}
