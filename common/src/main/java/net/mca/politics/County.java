package net.mca.politics;

import net.minecraft.nbt.NbtCompound;

import java.util.HashSet;
import java.util.Set;

/**
 * A county: a piece of land the player drew on the map. Villages whose centre lies inside it are its residents,
 * and they elect a county executive from among themselves.
 */
public class County {
    public final int id;
    public String name;
    public int color;
    public final Set<Long> territory = new HashSet<>();
    public Official executive = null;
    public long nextElectionDay = 0;
    /** Last simulated county election: actual ballots counted by party, not voter registration totals. */
    public String latestElectionResults = "No county election has been held yet.";

    public County(int id, String name, int color) {
        this.id = id;
        this.name = name;
        this.color = color;
    }

    public County(NbtCompound nbt) {
        id = nbt.getInt("id");
        name = nbt.getString("name");
        color = nbt.getInt("color");
        nextElectionDay = nbt.getLong("nextElectionDay");
        latestElectionResults = nbt.contains("latestElectionResults") ? nbt.getString("latestElectionResults") : "No county election has been held yet.";
        if (nbt.contains("executive")) {
            executive = Official.load(nbt.getCompound("executive"));
        }
        for (long chunk : nbt.getLongArray("territory")) {
            territory.add(chunk);
        }
    }

    public NbtCompound save() {
        NbtCompound nbt = new NbtCompound();
        nbt.putInt("id", id);
        nbt.putString("name", name);
        nbt.putInt("color", color);
        nbt.putLong("nextElectionDay", nextElectionDay);
        nbt.putString("latestElectionResults", latestElectionResults);
        if (executive != null) {
            nbt.put("executive", executive.save());
        }
        nbt.putLongArray("territory", territory.stream().mapToLong(Long::longValue).toArray());
        return nbt;
    }
}
