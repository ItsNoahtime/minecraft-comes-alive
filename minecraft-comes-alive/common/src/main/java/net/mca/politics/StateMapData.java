package net.mca.politics;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * What the state-drawing screen needs: every state, which chunks around the player belong to which state,
 * and the towns nearby for orientation.
 */
public class StateMapData implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    public static class StateInfo implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        public final int id;
        public final String name;
        public final int color;
        public final boolean drawn;
        public final boolean locked;
        public final int villages;
        /** Democrat-positive two-party lean, from -1.0 (R) to +1.0 (D). */
        public final float lean;
        /** Plurality label includes independents, e.g. D+12, R+8, I+4 or EVEN. */
        public final String leanLabel;

        public StateInfo(int id, String name, int color, boolean drawn, int villages) {
            this(id, name, color, drawn, villages, 0.0f, "NO DATA", false);
        }

        public StateInfo(int id, String name, int color, boolean drawn, int villages, float lean, String leanLabel) {
            this(id, name, color, drawn, villages, lean, leanLabel, false);
        }

        public StateInfo(int id, String name, int color, boolean drawn, int villages, float lean, String leanLabel, boolean locked) {
            this.id = id;
            this.name = name;
            this.color = color;
            this.drawn = drawn;
            this.locked = locked;
            this.villages = villages;
            this.lean = Math.max(-1.0f, Math.min(1.0f, lean));
            this.leanLabel = leanLabel == null ? "NO DATA" : leanLabel;
        }
    }

    public static class TownInfo implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        public final String name;
        public final int x;
        public final int z;

        public TownInfo(String name, int x, int z) {
            this.name = name;
            this.x = x;
            this.z = z;
        }
    }

    public final int centerChunkX;
    public final int centerChunkZ;
    public final int radius;
    public final ArrayList<StateInfo> states = new ArrayList<>();
    public final ArrayList<TownInfo> towns = new ArrayList<>();
    /** Persistent election-night summaries shown directly on the country map. */
    public final ArrayList<String> electionResults = new ArrayList<>();
    /** Chunk key to state id, only for chunks that belong to a drawn state. */
    public final HashMap<Long, Integer> owners = new HashMap<>();
    /** Counties are a second, independent layer. Their "villages" field counts the villages inside. */
    public final ArrayList<StateInfo> counties = new ArrayList<>();
    public final HashMap<Long, Integer> countyOwners = new HashMap<>();
    /** Chunks actually visited by a player, persisted by the politics manager. */
    public final java.util.HashSet<Long> explored = new java.util.HashSet<>();
    /** Sixteen vanilla map-colour samples captured when a chunk is first explored. */
    public final HashMap<Long, int[]> terrainSamples = new HashMap<>();

    public StateMapData(int centerChunkX, int centerChunkZ, int radius) {
        this.centerChunkX = centerChunkX;
        this.centerChunkZ = centerChunkZ;
        this.radius = radius;
    }

    public static long key(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    public static int chunkX(long key) {
        return (int) (key >> 32);
    }

    public static int chunkZ(long key) {
        return (int) key;
    }

    public StateInfo getCounty(int id) {
        for (StateInfo county : counties) {
            if (county.id == id) {
                return county;
            }
        }
        return null;
    }

    public StateInfo get(int id) {
        for (StateInfo state : states) {
            if (state.id == id) {
                return state;
            }
        }
        return null;
    }
}
