package net.mca.politics;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything the client needs to draw a state's district map: where each district is, how it leans,
 * who represents it and where that person lives. Sent from the server to the Blueprint politics page.
 */
public class DistrictMapData implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /** An elected person together with the town they live in. */
    public static class Person implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        public final String name;
        public final String party;
        public final int votePercent;
        public final String home;

        public Person(String name, String party, int votePercent, String home) {
            this.name = name;
            this.party = party;
            this.votePercent = votePercent;
            this.home = home;
        }

        public Party getParty() {
            try {
                return Party.valueOf(party);
            } catch (IllegalArgumentException e) {
                return Party.INDEPENDENT;
            }
        }
    }

    public static class Town implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        public final String name;
        public final int x;
        public final int z;
        public final int population;
        public final int district;

        public Town(String name, int x, int z, int population, int district) {
            this.name = name;
            this.x = x;
            this.z = z;
            this.population = population;
            this.district = district;
        }
    }

    public static class District implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        public final int id;
        public final int centerX;
        public final int centerZ;
        public final int democrats;
        public final int republicans;
        public final int independents;
        /** True when this district's representative changed party at the last election. */
        public final boolean flipped;
        /** Null while the seat is vacant. */
        public final Person representative;
        public final ArrayList<String> towns;

        public District(int id, int centerX, int centerZ, PartyTally tally, boolean flipped, Person representative, ArrayList<String> towns) {
            this.id = id;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.democrats = tally.democrats;
            this.republicans = tally.republicans;
            this.independents = tally.independents;
            this.flipped = flipped;
            this.representative = representative;
            this.towns = towns;
        }

        public PartyTally tally() {
            PartyTally tally = new PartyTally();
            tally.democrats = democrats;
            tally.republicans = republicans;
            tally.independents = independents;
            return tally;
        }
    }

    public final String stateName;
    public final ArrayList<District> districts = new ArrayList<>();
    public final ArrayList<Town> towns = new ArrayList<>();
    public final ArrayList<Person> senators = new ArrayList<>();

    public DistrictMapData(String stateName) {
        this.stateName = stateName;
    }

    /** Index of the district whose centre is closest to the given block position, or -1 if there are none. */
    public int districtAt(double x, double z) {
        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        for (District d : districts) {
            double dx = d.centerX - x;
            double dz = d.centerZ - z;
            double distance = dx * dx + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = d.id;
            }
        }
        return best;
    }

    public District get(int id) {
        for (District d : districts) {
            if (d.id == id) {
                return d;
            }
        }
        return null;
    }

    public List<Town> townsIn(int district) {
        List<Town> result = new ArrayList<>();
        for (Town t : towns) {
            if (t.district == district) {
                result.add(t);
            }
        }
        return result;
    }
}
