package net.mca.politics;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;

import java.util.*;

/**
 * A state: a group of nearby villages that elects a governor, two senators and representatives.
 */
public class PoliticalState {
    public final int id;
    public String name;
    // Some states have mayors, others have supervisors.
    public Office localStyle = Office.MAYOR;
    public final List<Integer> villageIds = new ArrayList<>();
    public Official governor = null;
    public final List<Official> senators = new ArrayList<>();
    public final Map<Integer, Official> districtSenators = new HashMap<>();
    public final Map<Integer, Official> representatives = new HashMap<>();
    public final Map<Integer, Integer> villageDistricts = new HashMap<>();
    /** Fixed 16x16-block map cells keyed as "chunkX,chunkZ" -> district id. */
    public final Map<String, Integer> gridDistricts = new HashMap<>();
    /** Cells changed by the latest redistricting pass; clients can render these as flip boundaries. */
    public final Set<String> flippedGridCells = new HashSet<>();
    /** Last known party control for each grid cell, used to detect election-night flips. */
    public final Map<String, String> gridPartyControl = new HashMap<>();
    /** Enacted and pending laws are persisted with the state. */
    public final Set<String> activeLaws = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    public final Set<String> proposedLaws = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    public long nextElectionDay = 0;
    /** State legislative districts are redrawn on a 28-day cycle. */
    public long nextRedistrictDay = 0;

    public PoliticalState(int id, String name) {
        this.id = id;
        this.name = name;
    }

    public PoliticalState(NbtCompound nbt) {
        id = nbt.getInt("id");
        name = nbt.getString("name");
        localStyle = nbt.getInt("localStyle") == Office.SUPERVISOR.ordinal() ? Office.SUPERVISOR : Office.MAYOR;
        nextElectionDay = nbt.getLong("nextElectionDay");
        nextRedistrictDay = nbt.contains("nextRedistrictDay") ? nbt.getLong("nextRedistrictDay") : 0;

        for (int v : nbt.getIntArray("villages")) {
            villageIds.add(v);
        }
        if (nbt.contains("governor")) {
            governor = Official.load(nbt.getCompound("governor"));
        }
        NbtList sen = nbt.getList("senators", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < sen.size(); i++) {
            Official official = Official.load(sen.getCompound(i));
            senators.add(official);
            districtSenators.put(i, official);
        }
        NbtList districtSenatorList = nbt.getList("districtSenators", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < districtSenatorList.size(); i++) {
            NbtCompound entry = districtSenatorList.getCompound(i);
            districtSenators.put(entry.getInt("district"), Official.load(entry.getCompound("official")));
        }
        senators.clear();
        districtSenators.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> senators.add(entry.getValue()));
        NbtList reps = nbt.getList("representatives", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < reps.size(); i++) {
            NbtCompound entry = reps.getCompound(i);
            representatives.put(entry.getInt("district"), Official.load(entry.getCompound("official")));
        }
        NbtCompound grid = nbt.getCompound("gridDistricts");
        for (String key : grid.getKeys()) gridDistricts.put(key, grid.getInt(key));
        NbtList flips = nbt.getList("flippedGridCells", NbtElement.STRING_TYPE);
        for (int i = 0; i < flips.size(); i++) flippedGridCells.add(flips.getString(i));
        NbtCompound controls = nbt.getCompound("gridPartyControl");
        for (String key : controls.getKeys()) gridPartyControl.put(key, controls.getString(key));
        NbtList laws = nbt.getList("activeLaws", NbtElement.STRING_TYPE);
        for (int i = 0; i < laws.size(); i++) activeLaws.add(laws.getString(i));
        NbtList proposals = nbt.getList("proposedLaws", NbtElement.STRING_TYPE);
        for (int i = 0; i < proposals.size(); i++) proposedLaws.add(proposals.getString(i));

        NbtList districts = nbt.getList("districts", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < districts.size(); i++) {
            NbtCompound entry = districts.getCompound(i);
            villageDistricts.put(entry.getInt("village"), entry.getInt("district"));
        }
    }

    public NbtCompound save() {
        NbtCompound nbt = new NbtCompound();
        nbt.putInt("id", id);
        nbt.putString("name", name);
        nbt.putInt("localStyle", localStyle.ordinal());
        nbt.putLong("nextElectionDay", nextElectionDay);
        nbt.putLong("nextRedistrictDay", nextRedistrictDay);
        nbt.putIntArray("villages", villageIds);
        if (governor != null) {
            nbt.put("governor", governor.save());
        }
        NbtList sen = new NbtList();
        senators.forEach(s -> sen.add(s.save()));
        nbt.put("senators", sen);

        NbtList districtSenatorList = new NbtList();
        districtSenators.forEach((district, official) -> {
            NbtCompound entry = new NbtCompound();
            entry.putInt("district", district);
            entry.put("official", official.save());
            districtSenatorList.add(entry);
        });
        nbt.put("districtSenators", districtSenatorList);

        NbtList reps = new NbtList();
        representatives.forEach((district, official) -> {
            NbtCompound entry = new NbtCompound();
            entry.putInt("district", district);
            entry.put("official", official.save());
            reps.add(entry);
        });
        nbt.put("representatives", reps);

        NbtCompound grid = new NbtCompound();
        gridDistricts.forEach(grid::putInt);
        nbt.put("gridDistricts", grid);
        NbtList flips = new NbtList();
        flippedGridCells.forEach(cell -> flips.add(net.minecraft.nbt.NbtString.of(cell)));
        nbt.put("flippedGridCells", flips);
        NbtCompound controls = new NbtCompound();
        gridPartyControl.forEach(controls::putString);
        nbt.put("gridPartyControl", controls);
        NbtList laws = new NbtList();
        activeLaws.forEach(law -> laws.add(net.minecraft.nbt.NbtString.of(law)));
        nbt.put("activeLaws", laws);
        NbtList proposals = new NbtList();
        proposedLaws.forEach(law -> proposals.add(net.minecraft.nbt.NbtString.of(law)));
        nbt.put("proposedLaws", proposals);

        NbtList districts = new NbtList();
        villageDistricts.forEach((village, district) -> {
            NbtCompound entry = new NbtCompound();
            entry.putInt("village", village);
            entry.putInt("district", district);
            districts.add(entry);
        });
        nbt.put("districts", districts);
        return nbt;
    }

    public int getDistrictCount() {
        return Math.max(5, villageDistricts.values().stream().mapToInt(i -> i + 1).max().orElse(0));
    }
}
