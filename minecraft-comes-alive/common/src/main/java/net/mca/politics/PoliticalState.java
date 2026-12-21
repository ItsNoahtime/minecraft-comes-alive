package net.mca.politics;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;

import java.util.*;

/**
 * A state: a group of nearby villages that elects a governor, two senators and one representative per district.
 */
public class PoliticalState {
    public final int id;
    public String name;
    // Some states have mayors, others have supervisors.
    public Office localStyle = Office.MAYOR;
    public final List<Integer> villageIds = new ArrayList<>();
    public Official governor = null;
    /** True for states the player drew on the map. They exist even with no villages and are never auto-merged. */
    public boolean drawn = false;
    /** When true, map brush strokes cannot alter this state's territory. */
    public boolean locked = false;
    /** RGB colour on the state map; 0 means "pick from the palette by id". */
    public int color = 0;
    /** Chunks that belong to this state, as packed keys (see StateMapData.key). */
    public final Set<Long> territory = new HashSet<>();
    public static final int[] PALETTE = {0xe34b4b, 0x477be5, 0xa34bd1, 0x54b64b, 0xe5ce3e, 0xe58a3e,
            0x3ec9c9, 0xd14b9a, 0x8a8a8a, 0x7a5a3a, 0x5ab0e0, 0xa0d04a};

    public int getColor() {
        return color != 0 ? color : PALETTE[Math.floorMod(id, PALETTE.length)];
    }
    public final List<Official> senators = new ArrayList<>();
    public final Map<Integer, Official> districtSenators = new HashMap<>();
    public final Map<Integer, Official> representatives = new HashMap<>();
    public final Map<Integer, Integer> villageDistricts = new HashMap<>();
    /**
     * Geographic centre (block x, z) of every district. A district is everything closer to its centre than to any
     * other centre, so the map is a Voronoi diagram of these points and every village sits inside exactly one district.
     */
    public final Map<Integer, int[]> districtCenters = new HashMap<>();
    /** Fixed 16x16-block map cells keyed as "chunkX,chunkZ" -> district id. */
    public final Map<String, Integer> gridDistricts = new HashMap<>();
    /** Cells changed by the latest redistricting pass; clients can render these as flip boundaries. */
    public final Set<String> flippedGridCells = new HashSet<>();
    /** Last known party control for each grid cell, used to detect election-night flips. */
    public final Map<String, String> gridPartyControl = new HashMap<>();
    /** Enacted and pending laws are persisted with the state. */
    public final Set<String> activeLaws = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    public final Set<String> proposedLaws = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    /** Democratic-minus-Republican district lean, in percentage points. */
    public final Map<Integer, Float> districtLeans = new HashMap<>();
    /** Temporary campaign rally momentum, in percentage points, by district. */
    public final Map<Integer, Float> rallyMomentum = new HashMap<>();
    /** Approval ratings are retained for officials while they hold office. */
    public final Map<String, Integer> officialApproval = new HashMap<>();
    public final List<String> recentPoliticalEvents = new ArrayList<>();
    /** Legislation workflow: proposed -> passed -> signed/vetoed/enacted. */
    public final Map<String, String> billStatus = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    public final Map<String, String> billVoteRecords = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    /** Tax rate is a fraction; revenue is a persistent simulated accounting total. */
    public float stateTaxRate = 0.05f;
    public long taxRevenue = 0L;
    /** Persistent public treasury and budget accounting, in simulated currency units. */
    public long treasury = 0L;
    public long governmentExpenses = 0L;
    public long publicWorksBudget = 0L;
    public long safetyBudget = 0L;
    public long servicesBudget = 0L;
    public long lastBudgetDay = -1L;
    /** Per-legislator roll-call record and debate summary for each bill. */
    public final Map<String, String> billIndividualVotes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    public final Map<String, String> billDebates = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    public final Set<String> vetoedLaws = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    public final List<String> scandals = new ArrayList<>();
    public final Map<String, String> latestElectionResults = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    /** Individual simulated ballots by race, stored as voter UUID=party pairs. */
    public final Map<String, List<String>> latestIndividualBallots = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    /** Player ballots are keyed by UUID and persisted for the current election day. */
    public final Map<UUID, String> playerBallots = new HashMap<>();
    public long playerBallotDay = -1L;
    public long nextPoliticalEventDay = 0;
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
        nextPoliticalEventDay = nbt.contains("nextPoliticalEventDay") ? nbt.getLong("nextPoliticalEventDay") : 0;
        nextRedistrictDay = nbt.contains("nextRedistrictDay") ? nbt.getLong("nextRedistrictDay") : 0;

        for (int v : nbt.getIntArray("villages")) {
            villageIds.add(v);
        }
        if (nbt.contains("governor")) {
            governor = Official.load(nbt.getCompound("governor"));
        }
        drawn = nbt.getBoolean("drawn");
        locked = nbt.getBoolean("locked");
        color = nbt.getInt("color");
        for (long chunk : nbt.getLongArray("territory")) {
            territory.add(chunk);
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
        NbtList centers = nbt.getList("districtCenters", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < centers.size(); i++) {
            NbtCompound entry = centers.getCompound(i);
            districtCenters.put(entry.getInt("district"), new int[]{entry.getInt("x"), entry.getInt("z")});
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
        NbtCompound leans = nbt.getCompound("districtLeans");
        for (String key : leans.getKeys()) { try { districtLeans.put(Integer.parseInt(key), leans.getFloat(key)); } catch (NumberFormatException ignored) {} }
        NbtCompound momentum = nbt.getCompound("rallyMomentum");
        for (String key : momentum.getKeys()) { try { rallyMomentum.put(Integer.parseInt(key), momentum.getFloat(key)); } catch (NumberFormatException ignored) {} }
        NbtCompound approval = nbt.getCompound("officialApproval");
        for (String key : approval.getKeys()) officialApproval.put(key, approval.getInt(key));
        NbtList events = nbt.getList("recentPoliticalEvents", NbtElement.STRING_TYPE);
        for (int i = 0; i < events.size(); i++) recentPoliticalEvents.add(events.getString(i));
        NbtCompound statuses = nbt.getCompound("billStatus");
        for (String key : statuses.getKeys()) billStatus.put(key, statuses.getString(key));
        NbtCompound votes = nbt.getCompound("billVoteRecords");
        for (String key : votes.getKeys()) billVoteRecords.put(key, votes.getString(key));
        stateTaxRate = Math.max(0.0f, Math.min(1.0f, nbt.contains("stateTaxRate") ? nbt.getFloat("stateTaxRate") : 0.05f));
        taxRevenue = Math.max(0L, nbt.getLong("taxRevenue"));
        treasury = Math.max(0L, nbt.getLong("treasury"));
        governmentExpenses = Math.max(0L, nbt.getLong("governmentExpenses"));
        publicWorksBudget = Math.max(0L, nbt.getLong("publicWorksBudget"));
        safetyBudget = Math.max(0L, nbt.getLong("safetyBudget"));
        servicesBudget = Math.max(0L, nbt.getLong("servicesBudget"));
        lastBudgetDay = nbt.contains("lastBudgetDay") ? nbt.getLong("lastBudgetDay") : -1L;
        NbtCompound individualVotes = nbt.getCompound("billIndividualVotes");
        for (String key : individualVotes.getKeys()) billIndividualVotes.put(key, individualVotes.getString(key));
        NbtCompound debates = nbt.getCompound("billDebates");
        for (String key : debates.getKeys()) billDebates.put(key, debates.getString(key));
        NbtList vetoes = nbt.getList("vetoedLaws", NbtElement.STRING_TYPE);
        for (int i = 0; i < vetoes.size(); i++) vetoedLaws.add(vetoes.getString(i));
        NbtList scandalList = nbt.getList("scandals", NbtElement.STRING_TYPE);
        for (int i = 0; i < scandalList.size(); i++) scandals.add(scandalList.getString(i));
        NbtCompound electionResults = nbt.getCompound("latestElectionResults");
        for (String key : electionResults.getKeys()) latestElectionResults.put(key, electionResults.getString(key));
        NbtCompound individualBallots = nbt.getCompound("latestIndividualBallots");
        for (String key : individualBallots.getKeys()) {
            NbtList records = individualBallots.getList(key, NbtElement.STRING_TYPE);
            List<String> values = new ArrayList<>();
            for (int i = 0; i < records.size(); i++) values.add(records.getString(i));
            latestIndividualBallots.put(key, values);
        }
        playerBallotDay = nbt.contains("playerBallotDay") ? nbt.getLong("playerBallotDay") : -1L;
        NbtCompound ballotData = nbt.getCompound("playerBallots");
        for (String key : ballotData.getKeys()) {
            try { playerBallots.put(UUID.fromString(key), ballotData.getString(key)); }
            catch (IllegalArgumentException ignored) { }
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
        nbt.putLong("nextPoliticalEventDay", nextPoliticalEventDay);
        nbt.putLong("nextRedistrictDay", nextRedistrictDay);
        nbt.putIntArray("villages", villageIds);
        if (governor != null) {
            nbt.put("governor", governor.save());
        }
        nbt.putBoolean("drawn", drawn);
        nbt.putBoolean("locked", locked);
        nbt.putInt("color", color);
        nbt.putLongArray("territory", territory.stream().mapToLong(Long::longValue).toArray());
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

        NbtList centers = new NbtList();
        districtCenters.forEach((district, xz) -> {
            NbtCompound entry = new NbtCompound();
            entry.putInt("district", district);
            entry.putInt("x", xz[0]);
            entry.putInt("z", xz[1]);
            centers.add(entry);
        });
        nbt.put("districtCenters", centers);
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
        NbtCompound leans = new NbtCompound(); districtLeans.forEach((k, v) -> leans.putFloat(Integer.toString(k), v)); nbt.put("districtLeans", leans);
        NbtCompound momentum = new NbtCompound(); rallyMomentum.forEach((k, v) -> momentum.putFloat(Integer.toString(k), v)); nbt.put("rallyMomentum", momentum);
        NbtCompound approval = new NbtCompound(); officialApproval.forEach(approval::putInt); nbt.put("officialApproval", approval);
        NbtList events = new NbtList(); recentPoliticalEvents.forEach(e -> events.add(net.minecraft.nbt.NbtString.of(e))); nbt.put("recentPoliticalEvents", events);

        NbtCompound statuses = new NbtCompound(); billStatus.forEach(statuses::putString); nbt.put("billStatus", statuses);
        NbtCompound votes = new NbtCompound(); billVoteRecords.forEach(votes::putString); nbt.put("billVoteRecords", votes);
        nbt.putFloat("stateTaxRate", Math.max(0.0f, Math.min(1.0f, stateTaxRate)));
        nbt.putLong("taxRevenue", Math.max(0L, taxRevenue));
        nbt.putLong("treasury", Math.max(0L, treasury));
        nbt.putLong("governmentExpenses", Math.max(0L, governmentExpenses));
        nbt.putLong("publicWorksBudget", Math.max(0L, publicWorksBudget));
        nbt.putLong("safetyBudget", Math.max(0L, safetyBudget));
        nbt.putLong("servicesBudget", Math.max(0L, servicesBudget));
        nbt.putLong("lastBudgetDay", lastBudgetDay);
        NbtCompound individualVotes = new NbtCompound(); billIndividualVotes.forEach(individualVotes::putString); nbt.put("billIndividualVotes", individualVotes);
        NbtCompound debates = new NbtCompound(); billDebates.forEach(debates::putString); nbt.put("billDebates", debates);
        NbtList vetoes = new NbtList(); vetoedLaws.forEach(law -> vetoes.add(net.minecraft.nbt.NbtString.of(law))); nbt.put("vetoedLaws", vetoes);
        NbtList scandalList = new NbtList(); scandals.forEach(item -> scandalList.add(net.minecraft.nbt.NbtString.of(item))); nbt.put("scandals", scandalList);
        NbtCompound electionResults = new NbtCompound(); latestElectionResults.forEach(electionResults::putString); nbt.put("latestElectionResults", electionResults);
        NbtCompound individualBallotData = new NbtCompound();
        latestIndividualBallots.forEach((race, records) -> {
            NbtList saved = new NbtList(); records.forEach(record -> saved.add(net.minecraft.nbt.NbtString.of(record)));
            individualBallotData.put(race, saved);
        });
        nbt.put("latestIndividualBallots", individualBallotData);
        nbt.putLong("playerBallotDay", playerBallotDay);
        NbtCompound ballotData = new NbtCompound();
        playerBallots.forEach((uuid, party) -> ballotData.putString(uuid.toString(), party));
        nbt.put("playerBallots", ballotData);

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
        return villageDistricts.values().stream().mapToInt(i -> i + 1).max().orElse(0);
    }
}
