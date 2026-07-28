package com.customore.siege;

public enum CoreTier {
    TIER1,
    TIER2,
    TIER3,
    TIER4,
    TIER5;

    private static final String[] DISPLAY = {
            "Altar", "Hearth", "Citadel", "Fortress", "Stronghold"
    };

    public static CoreTier fromNumber(int value) {
        if (value == 2) {
            return TIER2;
        }
        if (value == 3) {
            return TIER3;
        }
        if (value == 4) {
            return TIER4;
        }
        if (value == 5) {
            return TIER5;
        }
        return TIER1;
    }

    public int toNumber() {
        return ordinal() + 1;
    }

    public CoreTier next() {
        int i = ordinal() + 1;
        CoreTier[] all = values();
        return i < all.length ? all[i] : null;
    }

    public String displayName() {
        return DISPLAY[ordinal()];
    }

    public int blockNote() {
        return 11 + toNumber();
    }

    public static boolean isCoreNote(int noteId) {
        return noteId >= 12 && noteId <= 21;
    }

    public static CoreTier fromBlockNote(int noteId) {
        if (noteId >= 17) {
            return fromNumber(noteId - 16);
        }
        return fromNumber(noteId - 11);
    }

    public static boolean isDecayedBlockNote(int noteId) {
        return noteId >= 17 && noteId <= 21;
    }

    public boolean isMax() {
        return this == TIER5;
    }
}
