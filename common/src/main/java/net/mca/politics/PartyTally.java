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
     * Red <-> purple <-> blue, desaturated toward gray when independents dominate.
     */
    public int getColor(int alpha) {
        if (total() == 0) {
            return (alpha << 24) | 0x707070;
        }
        float lean = getLean();
        float t = (lean + 1.0f) * 0.5f;
        int r = (int) (212 + (59 - 212) * t);
        int g = (int) (59 + (111 - 59) * t);
        int b = (int) (59 + (212 - 59) * t);

        float gray = independents / (float) total();
        r = (int) (r + (150 - r) * gray * 0.7f);
        g = (int) (g + (143 - g) * gray * 0.7f);
        b = (int) (b + (176 - b) * gray * 0.7f);

        return (alpha << 24) | (r << 16) | (g << 8) | b;
    }
}
