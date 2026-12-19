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

    public Party getLeader() {
        if (democrats == republicans) {
            return Party.INDEPENDENT;
        }
        return democrats > republicans ? Party.DEMOCRAT : Party.REPUBLICAN;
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
