package net.mca.politics;

import java.util.Locale;

public enum Office {
    NONE,
    MAYOR,
    SUPERVISOR,
    GOVERNOR,
    REPRESENTATIVE,
    SENATOR,
    COUNTY_EXECUTIVE;

    public static final Office[] VALUES = values();

    public String getTranslationKey() {
        return "politics.office." + name().toLowerCase(Locale.ROOT);
    }

    public static Office byOrdinal(int ordinal) {
        return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : NONE;
    }
}
