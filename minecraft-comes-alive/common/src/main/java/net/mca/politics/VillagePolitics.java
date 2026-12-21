package net.mca.politics;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;

import java.util.ArrayList;
import java.util.List;

/**
 * Political data attached to a village. Persisted with the village and therefore also synced to the client
 * through the existing village packet.
 */
public class VillagePolitics {
    public int stateId = -1;
    public String stateName = "";
    // MAYOR or SUPERVISOR, decided by the state's style of local government
    public Office localOffice = Office.MAYOR;
    public Official local = null;
    public long nextLocalElectionDay = 0;

    // the drawn county this village lies in, if any
    public int countyId = -1;
    public String countyName = "";
    public Official countyExecutive = null;

    // cached from the state, so the client can show it
    public Official governor = null;
    public List<Official> senators = new ArrayList<>();
    public Official representative = null;
    public int district = -1;
    public PartyTally statePopulation = new PartyTally();
    public PartyTally districtPopulation = new PartyTally();
    public float districtLean = 0.0f;
    public PartyTally senateSeats = new PartyTally();
    public PartyTally houseSeats = new PartyTally();
    public final java.util.Set<String> localLaws = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    public VillagePolitics() {
    }

    public VillagePolitics(NbtCompound nbt) {
        stateId = nbt.getInt("stateId");
        stateName = nbt.getString("stateName");
        localOffice = Office.byOrdinal(nbt.getInt("localOffice"));
        if (localOffice != Office.SUPERVISOR) {
            localOffice = Office.MAYOR;
        }
        nextLocalElectionDay = nbt.getLong("nextLocalElectionDay");
        countyId = nbt.contains("countyId") ? nbt.getInt("countyId") : -1;
        countyName = nbt.getString("countyName");
        if (nbt.contains("countyExecutive")) {
            countyExecutive = Official.load(nbt.getCompound("countyExecutive"));
        }
        if (nbt.contains("local")) {
            local = Official.load(nbt.getCompound("local"));
        }
        if (nbt.contains("governor")) {
            governor = Official.load(nbt.getCompound("governor"));
        }
        NbtList list = nbt.getList("senators", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < list.size(); i++) {
            senators.add(Official.load(list.getCompound(i)));
        }
        if (nbt.contains("representative")) {
            representative = Official.load(nbt.getCompound("representative"));
        }
        district = nbt.contains("district") ? nbt.getInt("district") : -1;
        statePopulation = loadTally(nbt.getCompound("statePopulation"));
        districtPopulation = loadTally(nbt.getCompound("districtPopulation"));
        districtLean = nbt.contains("districtLean") ? nbt.getFloat("districtLean") : 0.0f;
        senateSeats = loadTally(nbt.getCompound("senateSeats"));
        houseSeats = loadTally(nbt.getCompound("houseSeats"));
        NbtList laws = nbt.getList("localLaws", NbtElement.STRING_TYPE);
        for (int i = 0; i < laws.size(); i++) localLaws.add(laws.getString(i));
    }

    public NbtCompound save() {
        NbtCompound nbt = new NbtCompound();
        nbt.putInt("stateId", stateId);
        nbt.putString("stateName", stateName);
        nbt.putInt("localOffice", localOffice.ordinal());
        nbt.putLong("nextLocalElectionDay", nextLocalElectionDay);
        nbt.putInt("countyId", countyId);
        nbt.putString("countyName", countyName);
        if (countyExecutive != null) {
            nbt.put("countyExecutive", countyExecutive.save());
        }
        if (local != null) {
            nbt.put("local", local.save());
        }
        if (governor != null) {
            nbt.put("governor", governor.save());
        }
        NbtList list = new NbtList();
        for (Official senator : senators) {
            list.add(senator.save());
        }
        nbt.put("senators", list);
        if (representative != null) {
            nbt.put("representative", representative.save());
        }
        nbt.putInt("district", district);
        nbt.put("statePopulation", saveTally(statePopulation));
        nbt.put("districtPopulation", saveTally(districtPopulation));
        nbt.putFloat("districtLean", districtLean);
        nbt.put("senateSeats", saveTally(senateSeats));
        nbt.put("houseSeats", saveTally(houseSeats));
        NbtList laws = new NbtList();
        localLaws.forEach(law -> laws.add(net.minecraft.nbt.NbtString.of(law)));
        nbt.put("localLaws", laws);
        return nbt;
    }

    public boolean hasState() {
        return stateId >= 0;
    }

    private static NbtCompound saveTally(PartyTally tally) {
        NbtCompound nbt = new NbtCompound();
        nbt.putInt("d", tally.democrats);
        nbt.putInt("r", tally.republicans);
        nbt.putInt("i", tally.independents);
        return nbt;
    }

    private static PartyTally loadTally(NbtCompound nbt) {
        PartyTally tally = new PartyTally();
        tally.democrats = nbt.getInt("d");
        tally.republicans = nbt.getInt("r");
        tally.independents = nbt.getInt("i");
        return tally;
    }
}
