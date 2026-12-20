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
