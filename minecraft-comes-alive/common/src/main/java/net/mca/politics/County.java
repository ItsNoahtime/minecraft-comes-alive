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
    /** Saved individual simulated ballots as voter UUID=party pairs. */
    public java.util.List<String> latestIndividualBallots = new java.util.ArrayList<>();
    /** County treasury and recurring budget accounting, persisted independently of its parent state. */
    public long treasury = 0L;
    public long taxRevenue = 0L;
    public long expenses = 0L;
    public float countyTaxRate = 0.01f;
    public long publicWorksBudget = 0L;
    public long servicesBudget = 0L;
    public long lastBudgetDay = -1L;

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
        net.minecraft.nbt.NbtList ballotList = nbt.getList("latestIndividualBallots", net.minecraft.nbt.NbtElement.STRING_TYPE);
        for (int i = 0; i < ballotList.size(); i++) latestIndividualBallots.add(ballotList.getString(i));
        treasury = Math.max(0L, nbt.getLong("treasury"));
        taxRevenue = Math.max(0L, nbt.getLong("taxRevenue"));
        expenses = Math.max(0L, nbt.getLong("expenses"));
        countyTaxRate = Math.max(0.0f, Math.min(0.10f, nbt.contains("countyTaxRate") ? nbt.getFloat("countyTaxRate") : 0.01f));
        publicWorksBudget = Math.max(0L, nbt.getLong("publicWorksBudget"));
        servicesBudget = Math.max(0L, nbt.getLong("servicesBudget"));
        lastBudgetDay = nbt.contains("lastBudgetDay") ? nbt.getLong("lastBudgetDay") : -1L;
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
        net.minecraft.nbt.NbtList ballotList = new net.minecraft.nbt.NbtList();
        latestIndividualBallots.forEach(ballot -> ballotList.add(net.minecraft.nbt.NbtString.of(ballot)));
        nbt.put("latestIndividualBallots", ballotList);
        nbt.putLong("treasury", Math.max(0L, treasury));
        nbt.putLong("taxRevenue", Math.max(0L, taxRevenue));
        nbt.putLong("expenses", Math.max(0L, expenses));
        nbt.putFloat("countyTaxRate", Math.max(0.0f, Math.min(0.10f, countyTaxRate)));
        nbt.putLong("publicWorksBudget", Math.max(0L, publicWorksBudget));
        nbt.putLong("servicesBudget", Math.max(0L, servicesBudget));
        nbt.putLong("lastBudgetDay", lastBudgetDay);
        if (executive != null) {
            nbt.put("executive", executive.save());
        }
        nbt.putLongArray("territory", territory.stream().mapToLong(Long::longValue).toArray());
        return nbt;
    }
}
