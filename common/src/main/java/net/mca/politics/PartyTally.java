package net.mca.politics;

/**
 * Counts of residents by party, plus helpers to turn that into a lean and a map color.
 * Lean is -1 (all Republican) .. +1 (all Democrat), 0 is balanced.
 */
public class PartyTally {
    public int democrats;
    public int republicans;
    public int independents;

    public void add(Party party) {
        switch (party) {
            case DEMOCRAT -> democrats++;
            case REPUBLICAN -> republicans++;
            default -> independents++;
        }
    }

    public void add(PartyTally other) {
        democrats += other.democrats;
        republicans += other.republicans;
        independents += other.independents;
    }

    public int total() {
        return democrats + republicans + independents;
    }

    public float getLean() {
        int partisans = democrats + republicans;
        return partisans == 0 ? 0.0f : (democrats - republicans) / (float) partisans;
    }

    /**
     * Two-party leader only (Democrat vs Republican). Independents are ignored.
     * Used by village party drift, where only the two big parties pull on a villager.
     */
    public Party getPartisanLeader() {
        if (democrats == republicans) {
            return Party.INDEPENDENT;
        }
        return democrats > republicans ? Party.DEMOCRAT : Party.REPUBLICAN;
    }

    /**
     * The group with the MOST PEOPLE, independents included. A tie for first place returns INDEPENDENT,
     * so check {@link #isTied()} when you need to tell "independents lead" from "no clear leader".
     */
    public Party getLeader() {
        int max = Math.max(democrats, Math.max(republicans, independents));
        if (max == 0 || isTied()) {
            return Party.INDEPENDENT;
        }
        return democrats == max ? Party.DEMOCRAT : republicans == max ? Party.REPUBLICAN : Party.INDEPENDENT;
    }

    /** True when two or more groups share first place (or nobody lives here). */
    public boolean isTied() {
        int max = Math.max(democrats, Math.max(republicans, independents));
        int winners = (democrats == max ? 1 : 0) + (republicans == max ? 1 : 0) + (independents == max ? 1 : 0);
        return max == 0 || winners > 1;
    }

    /** First place minus second place, as a share of everyone (0..1). */
    public float getLeadMargin() {
        int total = total();
        if (total == 0) {
            return 0.0f;
        }
        int first = Math.max(democrats, Math.max(republicans, independents));
        int last = Math.min(democrats, Math.min(republicans, independents));
        int second = democrats + republicans + independents - first - last;
        return (first - second) / (float) total;
    }

    /** Short label for the plurality group: "D+12", "R+3", "I+8" or "EVEN". */
    public String getLeadLabel() {
        int percent = Math.round(getLeadMargin() * 100.0f);
        if (isTied() || percent == 0) {
            return "EVEN";
        }
        Party leader = getLeader();
        String letter = leader == Party.DEMOCRAT ? "D" : leader == Party.REPUBLICAN ? "R" : "I";
        return letter + "+" + percent;
    }

    /**
     * Election-style partisan categories. Lean is the two-party margin expressed as a
     * fraction: Tilt 0.1-1%, Lean 1-5%, Likely 5-15%, Solid 15%+.
     * Each category has a distinct shade; the neutral center never becomes purple.
     */
    public int getColor(int alpha) {
        if (total() == 0) return (alpha << 24) | 0x777777;
        float margin = Math.abs(getLean());
        int neutral = 0x858585;
        int target = getLean() >= 0 ? 0x1769E0 : 0xD83A3A;
        int categoryColor;
        if (margin >= 0.15f) categoryColor = target;                 // Solid
        else if (margin >= 0.05f) categoryColor = mix(neutral, target, 0.68f); // Likely
        else if (margin >= 0.01f) categoryColor = mix(neutral, target, 0.42f); // Lean
        else if (margin >= 0.001f) categoryColor = mix(neutral, target, 0.20f); // Tilt
        else categoryColor = neutral;
        return (alpha << 24) | categoryColor;
    }

    private static int mix(int from, int to, float amount) {
        int r = Math.round(((from >> 16) & 255) * (1 - amount) + ((to >> 16) & 255) * amount);
        int g = Math.round(((from >> 8) & 255) * (1 - amount) + ((to >> 8) & 255) * amount);
        int b = Math.round((from & 255) * (1 - amount) + (to & 255) * amount);
        return (r << 16) | (g << 8) | b;
    }
}
