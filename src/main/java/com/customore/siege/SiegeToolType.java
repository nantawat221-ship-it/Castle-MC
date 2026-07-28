package com.customore.siege;

public enum SiegeToolType {
    /** Throwable fiery charge — sticks then explodes to breach Protected blocks. */
    BOOMSTICK,
    SLEDGE,
    ACID,
    EXPLOSIVE,
    /** Heavy melee — high damage to doors / gates / trapdoors. */
    BATTERING_RAM,
    /** Deployable 3×5 slung-log ram — continuous-F QTE and radius-3 hemispherical wall smash. */
    LARGE_BATTERING_RAM,
    /** Member tool — restores Protected block HP in a plane; charges from rune shards. */
    REPAIR_WAND,
    /** Tiered pickaxe used to down Castle Cores. */
    CORE_BREAKER,
    /** Plantable fiery tunnel drill — 2 HP ticks, 200 budget, advances on breach. */
    FLAME_DRILL,
    /** Floor plant next to wall — dig timer then under-wall boom. */
    SAPPER_CHARGE,
    /** Placeable siege engine — load explosives, Angry Birds aim, lob onto walls. */
    CATAPULT,
    /** Temporary climbable ladder column on a vertical wall face. */
    SIEGE_LADDER,
    /** Placeable claim double-door — right-click wall/opening to plant. */
    CASTLE_GATE,
    /** Member defense — right-click closed gate to add a temporary brace HP pool. */
    GATE_BRACE,
    /** Member defense — hold RMB from wall top to pour boiling oil on attackers below. */
    BOILING_OIL,
    /** Member claim furniture — bind reinforce walls with a mark + materials. */
    BINDING_TABLE,
    /** Declares a raid after its defender-visible warmup completes. */
    RAID_FLAG;

    /** Legacy config name for boomstick. */
    public static final String LEGACY_FIREBRAND = "FIREBRAND";
}
