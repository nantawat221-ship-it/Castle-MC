package com.customore.siege;

public enum CoreState {
    ONLINE,
    OFFLINE,
    /** Siege-mined: claim stays, chests unlock temporarily, core does not decay. */
    DOWNED,
    DECAYED
}
