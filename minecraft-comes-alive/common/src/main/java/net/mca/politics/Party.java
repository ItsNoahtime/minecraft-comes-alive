package net.mca.politics;

import java.util.Locale;

/**
 * Party affiliation of a villager. Independents are first-class citizens, not an afterthought.
 */
public enum Party {
    DEMOCRAT(0xff3b6fd4),
    REPUBLICAN(0xffd43b3b),
    INDEPENDENT(0xff9a8fb0);

    public static final Party[] VALUES = values();

    private final int color;

    Party(int color) {
        this.color = color;
    }

    public int getColor() {
        return color;
    }

    public String getTranslationKey() {
        return "politics.party." + name().toLowerCase(Locale.ROOT);
    }

    public static Party byOrdinal(int ordinal) {
        return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : INDEPENDENT;
    }
}
