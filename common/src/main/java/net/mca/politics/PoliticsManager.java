package net.mca.politics;

import net.mca.Config;
import net.mca.entity.VillagerEntityMCA;
import net.mca.item.ItemsMCA;
import net.mca.server.world.data.PlayerSaveData;
import net.mca.server.world.data.Village;
import net.mca.server.world.data.VillageManager;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.text.ClickEvent;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3i;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.PersistentState;
import net.minecraft.world.Heightmap;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Forms states out of clusters of villages, holds elections and keeps the cached political data of every village
 * up to date. Everything works on the data villages remember about their residents, so unloaded villagers
 * can still vote, run and win.
 */
public class PoliticsManager extends PersistentState {
    private static final long DAY = 24000L;
    private static final int REFRESH_INTERVAL = 200;
    /** Roughly how many residents one district should hold. Small enough that small states still get real districts. */
    private static final int TARGET_DISTRICT_POPULATION = 40;
    private static final int MAX_DISTRICTS = 100;
    /** Every state sends two senators, elected by the whole state. */
    private static final int SENATE_SEATS = 2;
    private static final long REDISTRICT_INTERVAL_DAYS = 28;

    private static final String[] STATE_NAMES = {
            "Aldermere", "Brightwater", "Cinderfall", "Dunmere", "Eastvale", "Frostmoor", "Greenhollow", "Highcrest",
            "Ironvale", "Juniper Reach", "Kestrel", "Longmeadow", "Mistral", "Northreach", "Oakhaven", "Pinecrest",
            "Quarry Bend", "Redstone", "Stonebridge", "Thornfield", "Umberfall", "Verdant", "Westmarch", "Yarrow"
    };

    private final Map<Integer, PoliticalState> states = new HashMap<>();
    /** Chunk key to the drawn state that owns it. Rebuilt from the states' territories. */
    private final Map<Long, Integer> chunkOwner = new HashMap<>();
    /** The state each player was last seen in (-1 for none), to announce border crossings. */
    private final Map<UUID, Integer> lastBorderState = new HashMap<>();
    /** Drawn counties, and which county owns each chunk. */
    private final Map<Integer, County> counties = new HashMap<>();
    private final Map<Long, Integer> countyOwner = new HashMap<>();
    /** World-persistent fog-of-war exploration, stored as packed chunk coordinates. */
    private final Set<Long> exploredChunks = new HashSet<>();
    /** Persistent vanilla map colours for explored chunks, sampled once so distant terrain remains filled. */
    private final Map<Long, int[]> exploredTerrain = new HashMap<>();
    private final Map<UUID, Integer> lastBorderCounty = new HashMap<>();
    private int lastCountyId = 0;
    /** Set by holdElection and consumed immediately by the office-specific election caller. */
    private String lastElectionBallotSummary = "No ballots recorded.";
    private List<String> lastElectionIndividualBallots = new ArrayList<>();
    /** Extra player ballots are applied only to statewide races while that state's election is being counted. */
    private Map<Party, Integer> additionalElectionVotes = Collections.emptyMap();
    /** Last election day on which each loaded villager was sent to a polling place or mail-in depot. */
    private final Map<UUID, Long> voterTripDay = new HashMap<>();

    private static final String[] COUNTY_NAMES = {
            "Fox", "Maple", "Granite", "Willow", "Copper", "Raven", "Amber", "Cedar", "Harbor", "Lantern", "Marlow", "Briar",
            "Thistle", "Falcon", "Hollow", "Juniper", "Quartz", "Sable", "Tamarack", "Wren"
    };
    private int lastStateId = 0;
    private final ServerWorld world;

    public static PoliticsManager get(ServerWorld world) {
        return world.getPersistentStateManager().getOrCreate(
                nbt -> new PoliticsManager(world, nbt),
                () -> new PoliticsManager(world),
                "mca_politics"
        );
    }

    PoliticsManager(ServerWorld world) {
        this.world = world;
    }

    PoliticsManager(ServerWorld world, NbtCompound nbt) {
        this.world = world;
        lastStateId = nbt.getInt("lastStateId");
        NbtList list = nbt.getList("states", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < list.size(); i++) {
            PoliticalState state = new PoliticalState(list.getCompound(i));
            states.put(state.id, state);
        }
        for (long key : nbt.getLongArray("exploredChunks")) exploredChunks.add(key);
        NbtList terrainList = nbt.getList("exploredTerrain", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < terrainList.size(); i++) {
            NbtCompound entry = terrainList.getCompound(i);
            int[] samples = entry.getIntArray("samples");
            if (samples.length == 16) exploredTerrain.put(entry.getLong("chunk"), samples);
        }
        lastCountyId = nbt.getInt("lastCountyId");
        NbtCompound trips = nbt.getCompound("voterTripDay");
        for (String key : trips.getKeys()) {
            try { voterTripDay.put(UUID.fromString(key), trips.getLong(key)); }
            catch (IllegalArgumentException ignored) { }
        }
        NbtList countyList = nbt.getList("counties", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < countyList.size(); i++) {
            County county = new County(countyList.getCompound(i));
            counties.put(county.id, county);
        }
        rebuildOwners();
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        nbt.putInt("lastStateId", lastStateId);
        nbt.putInt("lastCountyId", lastCountyId);
        NbtCompound trips = new NbtCompound();
        voterTripDay.forEach((uuid, day) -> trips.putLong(uuid.toString(), day));
        nbt.put("voterTripDay", trips);
        long[] explored = new long[exploredChunks.size()];
        int exploredIndex = 0;
        for (long key : exploredChunks) explored[exploredIndex++] = key;
        nbt.putLongArray("exploredChunks", explored);
        NbtList terrainList = new NbtList();
        exploredTerrain.forEach((key, samples) -> {
            NbtCompound entry = new NbtCompound();
            entry.putLong("chunk", key);
            entry.putIntArray("samples", samples);
            terrainList.add(entry);
        });
        nbt.put("exploredTerrain", terrainList);
        NbtList countyList = new NbtList();
        counties.values().forEach(c -> countyList.add(c.save()));
        nbt.put("counties", countyList);
        NbtList list = new NbtList();
        states.values().forEach(s -> list.add(s.save()));
        nbt.put("states", list);
        return nbt;
    }

    public Collection<PoliticalState> getStates() {
        return states.values();
    }

    public PoliticalState getState(int id) { return states.get(id); }

    /** Records an actual debate contribution against a pending bill. */
    public boolean recordBillDebate(int stateId, String bill, String statement) {
        PoliticalState state = states.get(stateId);
        if (state == null || bill == null || bill.isBlank() || statement == null || statement.isBlank()) return false;
        if (!state.proposedLaws.contains(bill)) return false;
        String old = state.billDebates.getOrDefault(bill, "");
        String entry = statement.length() > 240 ? statement.substring(0, 240) : statement;
        state.billDebates.put(bill, old.isBlank() ? entry : old + " | " + entry);
        state.billStatus.put(bill, "debate");
        markDirty();
        return true;
    }

    /** Runs a member-by-member legislative roll call. Votes are saved by official name and party. */
    public String holdLegislativeVote(int stateId, String bill) {
        PoliticalState state = states.get(stateId);
        if (state == null || !state.proposedLaws.contains(bill)) return null;
        List<Official> members = legislativeMembers(state);
        if (members.isEmpty()) return "No seated legislators are available for a roll call.";
        java.util.Random random = new java.util.Random(Objects.hash(state.id, bill.toLowerCase(Locale.ROOT), world.getTimeOfDay()));
        int yea = 0, nay = 0;
        List<String> roll = new ArrayList<>();
        for (Official member : members) {
            boolean supports = random.nextDouble() < billSupportChance(member.party(), bill);
            if (supports) yea++; else nay++;
            roll.add(member.name() + " (" + member.party().name() + "): " + (supports ? "Yea" : "Nay"));
        }
        boolean passed = yea > nay;
        state.billIndividualVotes.put(bill, String.join("; ", roll));
        state.billVoteRecords.put(bill, "Yea " + yea + " — Nay " + nay + " — " + members.size() + " legislators voting");
        state.billStatus.put(bill, passed ? "passed" : "failed");
        if (passed) {
            state.proposedLaws.remove(bill);
            state.activeLaws.add(bill);
        } else {
            state.proposedLaws.remove(bill);
        }
        markDirty();
        return state.billVoteRecords.get(bill) + (passed ? "; bill passed." : "; bill failed.");
    }

    /** The elected governor may veto a bill passed by the legislature. */
    public boolean vetoBill(int stateId, String bill) {
        PoliticalState state = states.get(stateId);
        if (state == null || state.governor == null || !state.activeLaws.remove(bill)) return false;
        state.vetoedLaws.add(bill);
        state.billStatus.put(bill, "vetoed by Governor " + state.governor.name());
        markDirty();
        return true;
    }

    /** A veto is overridden only when at least two thirds of the currently seated legislature vote yea. */
    public String overrideVeto(int stateId, String bill) {
        PoliticalState state = states.get(stateId);
        if (state == null || !state.vetoedLaws.contains(bill)) return null;
        List<Official> members = legislativeMembers(state);
        if (members.isEmpty()) return "No seated legislators are available for an override vote.";
        java.util.Random random = new java.util.Random(Objects.hash(state.id, bill.toLowerCase(Locale.ROOT), "override", world.getTimeOfDay()));
        int yea = 0, nay = 0;
        List<String> roll = new ArrayList<>();
        for (Official member : members) {
            double support = billSupportChance(member.party(), bill);
            // Veto overrides are harder: legislators must be especially committed to the bill.
            boolean supports = random.nextDouble() < Math.max(0.05, support - 0.12);
            if (supports) yea++; else nay++;
            roll.add(member.name() + " (" + member.party().name() + "): " + (supports ? "Yea" : "Nay"));
        }
        int required = (int) Math.ceil(members.size() * (2.0 / 3.0));
        boolean passed = yea >= required;
        state.billIndividualVotes.put(bill, "Override roll call — " + String.join("; ", roll));
        state.billVoteRecords.put(bill, "Override: Yea " + yea + " — Nay " + nay + " — " + required + " required (two-thirds)");
        state.billStatus.put(bill, passed ? "veto overridden; enacted" : "veto sustained");
        if (passed) {
            state.vetoedLaws.remove(bill);
            state.activeLaws.add(bill);
        }
        markDirty();
        return state.billVoteRecords.get(bill) + (passed ? "; veto overridden and bill enacted." : "; veto sustained.");
    }

    private List<Official> legislativeMembers(PoliticalState state) {
        Map<UUID, Official> unique = new LinkedHashMap<>();
        state.representatives.values().forEach(o -> unique.put(o.id(), o));
        state.senators.forEach(o -> unique.put(o.id(), o));
        return new ArrayList<>(unique.values());
    }

    private double billSupportChance(Party party, String bill) {
        String normalized = bill.toLowerCase(Locale.ROOT);
        boolean progressive = normalized.contains("public works") || normalized.contains("infrastructure")
                || normalized.contains("community safety") || normalized.contains("education") || normalized.contains("services");
        boolean conservative = normalized.contains("tax cut") || normalized.contains("deregulation")
                || normalized.contains("business") || normalized.contains("market") || normalized.contains("property rights");
        if (progressive) return party == Party.DEMOCRAT ? 0.78 : party == Party.REPUBLICAN ? 0.36 : 0.56;
        if (conservative) return party == Party.REPUBLICAN ? 0.78 : party == Party.DEMOCRAT ? 0.36 : 0.56;
        return party == Party.INDEPENDENT ? 0.58 : 0.52;
    }

    public Collection<County> getCounties() {
        return counties.values();
    }

    /** Administrator-triggered election. Uses the same candidate and voter rules as scheduled elections. */
    public void runAdministratorElection() {
        // The command starts Election Day; it must never count ballots or replace officials here.
        // The normal world tick counts each jurisdiction only when its own polls close.
        Map<Integer, Village> active = activeVillages();
        long day = world.getTimeOfDay() / DAY;
        for (PoliticalState state : states.values()) {
            state.nextElectionDay = day;
            state.latestElectionResults.clear();
            state.latestIndividualBallots.clear();
            state.playerBallots.clear();
            state.playerBallotDay = day;
        }
        for (County county : counties.values()) {
            county.nextElectionDay = day;
            county.latestElectionResults = "Election Day is in progress; polls have not closed.";
            county.latestIndividualBallots.clear();
        }
        for (Village village : active.values()) {
            village.getPolitics().nextLocalElectionDay = day;
            village.markDirty();
        }
        claimVillagesByCounty(active);
        markDirty();
        announceAll("politics.event.news", "Election Day has begun! Polls will close throughout the day; results will be reported only as each jurisdiction closes.");
    }


    /**
     * Polls close between 7 PM and 10 PM game-local time. The map's west-to-east span is
     * divided into four approximate time zones so distant states report at different times.
     */
    private long pollCloseTimeForX(int x) {
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (PoliticalState candidate : states.values()) {
            for (long key : candidate.territory) {
                int chunkX = StateMapData.chunkX(key);
                min = Math.min(min, chunkX * 16 + 8);
                max = Math.max(max, chunkX * 16 + 8);
            }
        }
        if (min == Integer.MAX_VALUE || max <= min) return 13_000L;
        double eastward = Math.max(0.0, Math.min(1.0, (x - min) / (double) (max - min)));
        return 16_000L - Math.round(eastward * 3_000.0);
    }

    private long pollCloseTime(PoliticalState state) {
        if (state.territory.isEmpty()) return 13_000L;
        long total = 0;
        for (long key : state.territory) total += (long) StateMapData.chunkX(key) * 16L + 8L;
        return pollCloseTimeForX((int) (total / state.territory.size()));
    }

    private long pollCloseTime(County county, Collection<Village> members) {
        if (members.isEmpty()) return 13_000L;
        long total = 0;
        for (Village village : members) total += village.getCenter().getX();
        return pollCloseTimeForX((int) (total / members.size()));
    }

    /** Opens the paper ballot menu for the player's current state on election day. */
    public void openBallot(ServerPlayerEntity player) {
        long day = world.getTimeOfDay() / DAY;
        int chunkX = player.getChunkPos().x;
        int chunkZ = player.getChunkPos().z;
        Integer stateId = chunkOwner.get(StateMapData.key(chunkX, chunkZ));
        PoliticalState state = stateId == null ? null : states.get(stateId);
        if (state == null) {
            player.sendMessage(Text.literal("There is no registered state election at this location."), false);
            return;
        }
        if (day != state.nextElectionDay || world.getTimeOfDay() % DAY >= pollCloseTime(state)) {
            player.sendMessage(Text.literal("The polls are not open in " + state.name + ". Election day is every 14 days; polls close between 7 PM and 10 PM local game time."), false);
            return;
        }
        if (state.playerBallotDay != day) {
            state.playerBallots.clear();
            state.playerBallotDay = day;
        }
        if (state.playerBallots.containsKey(player.getUuid())) {
            player.sendMessage(Text.literal("Your ballot has already been recorded for this election."), false);
            return;
        }
        player.sendMessage(Text.literal("Election ballot — " + state.name + "\nChoose your party:").formatted(Formatting.GOLD), false);
        player.sendMessage(ballotChoice("Democratic", "democrat", Formatting.BLUE), false);
        player.sendMessage(ballotChoice("Republican", "republican", Formatting.RED), false);
        player.sendMessage(ballotChoice("Independent", "independent", Formatting.GRAY), false);
        player.sendMessage(Text.literal("Your choice is private and can only be submitted once."), false);
    }

    private Text ballotChoice(String label, String command, Formatting color) {
        return Text.literal("[ " + label + " ]").formatted(color).styled(style -> style
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/mca ballot " + command)));
    }

    /** Records one player ballot. Ballots are persistent and counted in statewide races at poll closing. */
    public boolean castPlayerBallot(ServerPlayerEntity player, Party party) {
        long day = world.getTimeOfDay() / DAY;
        Integer stateId = chunkOwner.get(StateMapData.key(player.getChunkPos().x, player.getChunkPos().z));
        PoliticalState state = stateId == null ? null : states.get(stateId);
        if (state == null || day != state.nextElectionDay || world.getTimeOfDay() % DAY >= pollCloseTime(state)) return false;
        if (state.playerBallotDay != day) {
            state.playerBallots.clear();
            state.playerBallotDay = day;
        }
        if (state.playerBallots.containsKey(player.getUuid())) return false;
        state.playerBallots.put(player.getUuid(), party.name());
        markDirty();
        player.sendMessage(Text.literal("Your " + party.name().toLowerCase(Locale.ROOT) + " ballot was recorded for " + state.name + "."), false);
        return true;
    }

    private Map<Party, Integer> playerBallotCounts(PoliticalState state, long day) {
        Map<Party, Integer> counts = new EnumMap<>(Party.class);
        if (state.playerBallotDay != day) return counts;
        for (String value : state.playerBallots.values()) {
            try { counts.merge(Party.valueOf(value), 1, Integer::sum); }
            catch (IllegalArgumentException ignored) { }
        }
        return counts;
    }

    private Map<Integer, Village> activeVillages() {
        Map<Integer, Village> active = new HashMap<>();
        for (Village village : VillageManager.get(world)) {
            if (village.isVillage()) {
                active.put(village.getId(), village);
            }
        }
        return active;
    }

    /**
     * Compares each district's current representative with the party that held the seat before. A change is a
     * "flip": it is announced once and the district is outlined in gold on the politics map until the next redistricting.
     */
    private void refreshGridPartyControl() {
        for (PoliticalState state : states.values()) {
            for (Map.Entry<Integer, Official> entry : state.representatives.entrySet()) {
                String key = "district:" + entry.getKey();
                String party = entry.getValue().party().name();
                String previous = state.gridPartyControl.put(key, party);
                if (previous != null && !previous.equals(party)) {
                    state.flippedGridCells.add(key);
                    String text = state.name + ": District " + (entry.getKey() + 1) + " flipped from "
                            + previous.charAt(0) + previous.substring(1).toLowerCase(Locale.ROOT) + " to "
                            + party.charAt(0) + party.substring(1).toLowerCase(Locale.ROOT) + "! "
                            + entry.getValue().name() + " takes the seat.";
                    state.recentPoliticalEvents.add(0, text);
                    while (state.recentPoliticalEvents.size() > 8) state.recentPoliticalEvents.remove(state.recentPoliticalEvents.size() - 1);
                    announceAll("politics.event.news", text);
                }
            }
        }
    }

    /** Snapshot of saved map assignments for the Blueprint client. */
    public Map<String, Integer> getGridDistricts(int stateId) {
        PoliticalState state = states.get(stateId);
        return state == null ? Collections.emptyMap() : new HashMap<>(state.gridDistricts);
    }

    public Set<String> getGridFlipCells(int stateId) {
        PoliticalState state = states.get(stateId);
        return state == null ? Collections.emptySet() : new HashSet<>(state.flippedGridCells);
    }

    /** Districts are drawn automatically from where villages are; they can no longer be painted by hand. */
    public boolean setGridDistrict(int stateId, int chunkX, int chunkZ, int district) {
        return false;
    }

    public boolean clearGridFlipHistory(int stateId) {
        PoliticalState state = states.get(stateId);
        if (state == null) return false;
        state.flippedGridCells.clear();
        markDirty();
        return true;
    }

    /** Force the normal 28-day redistricting algorithm immediately for every formed state. */
    public void redistrictNow() {
        Map<Integer, Village> active = activeVillages();
        long day = world.getTimeOfDay() / DAY;
        for (PoliticalState state : states.values()) {
            redistrict(state, active);
            state.nextRedistrictDay = day + REDISTRICT_INTERVAL_DAYS;
        }
        refreshDistrictLeans(active);
        refreshCaches(active);
        markDirty();
    }


    /** Rebuilds each district's partisan lean from its residents' current affiliations.
     * Positive values lean Democratic; negative values lean Republican. Independent share is reported separately by callers. */
    private void refreshDistrictLeans(Map<Integer, Village> active) {
        for (PoliticalState state : states.values()) {
            Map<Integer, PartyTally> totals = new HashMap<>();
            for (int villageId : state.villageIds) {
                Village village = active.get(villageId);
                if (village == null) continue;
                int district = state.villageDistricts.getOrDefault(villageId, -1);
                if (district < 0) continue;
                PartyTally tally = totals.computeIfAbsent(district, ignored -> new PartyTally());
                PartyTally residents = village.tallyAll();
                tally.democrats += residents.democrats;
                tally.republicans += residents.republicans;
                tally.independents += residents.independents;
            }
            for (int district = 0; district < state.getDistrictCount(); district++) {
                PartyTally tally = totals.get(district);
                if (tally == null || tally.total() == 0) { state.districtLeans.put(district, 0.0f); continue; }
                float base = 100.0f * (tally.democrats - tally.republicans) / tally.total();
                float momentum = state.rallyMomentum.getOrDefault(district, 0.0f);
                state.districtLeans.put(district, Math.max(-100.0f, Math.min(100.0f, base + momentum)));
            }
            state.rallyMomentum.replaceAll((district, value) -> Math.abs(value) < 0.15f ? 0.0f : value * 0.985f);
        }
    }

    private void adjustApproval(PoliticalState state, Official official, int delta) {
        if (official == null) return;
        state.officialApproval.compute(official.id().toString(), (id, a) -> Math.max(5, Math.min(100, (a == null ? 60 : a) + delta)));
    }

    private static String partyWord(Party party) {
        return party == Party.DEMOCRAT ? "Democratic" : party == Party.REPUBLICAN ? "Republican" : "Independent";
    }

    /** Periodic political news. Events are deliberately lighthearted and non-graphic. */
    private void processPoliticalEvents(Map<Integer, Village> active, long day) {
        for (PoliticalState state : states.values()) {
            if (state.nextPoliticalEventDay == 0) state.nextPoliticalEventDay = day + 3 + world.random.nextInt(5);
            if (day < state.nextPoliticalEventDay) continue;
            state.nextPoliticalEventDay = day + 3 + world.random.nextInt(6);

            List<Official> officials = new ArrayList<>(state.representatives.values());
            officials.addAll(state.senators);
            if (state.governor != null) officials.add(state.governor);
            Official target = officials.isEmpty() ? null : officials.get(world.random.nextInt(officials.size()));
            int districts = Math.max(1, state.getDistrictCount());
            int district = world.random.nextInt(districts);
            int roll = world.random.nextInt(100);
            String event;
            if (roll < 16) {
                String[] scandalTypes = {"a campaign-finance disclosure controversy", "a questionable public contract", "an ethics investigation", "a patronage allegation", "a conflict-of-interest inquiry", "a bribery allegation"};
                String scandal = scandalTypes[world.random.nextInt(scandalTypes.length)];
                event = state.name + ": " + (target == null ? "Officials face " : target.name() + " faces ") + scandal + ".";
                if (target != null) adjustApproval(state, target, -14);
                state.scandals.add(0, event);
                while (state.scandals.size() > 20) state.scandals.remove(state.scandals.size() - 1);
            } else if (roll < 30) {
                event = state.name + ": residents report a rise in local crime. Public safety is now the top issue.";
                for (Official official : officials) adjustApproval(state, official, -4);
            } else if (roll < 44) {
                event = state.name + ": a statewide harvest festival fills the streets. Spirits are high and officials bask in the glow.";
                for (Official official : officials) adjustApproval(state, official, 3);
                for (int d = 0; d < districts; d++) state.rallyMomentum.merge(d, 1.5f, Float::sum);
            } else if (roll < 56) {
                event = state.name + ": a major public-works controversy dominates the news."
                        + (target == null ? "" : " " + target.name() + " is in the hot seat.");
                adjustApproval(state, target, -8);
            } else if (roll < 70) {
                Party favored = world.random.nextBoolean() ? Party.DEMOCRAT : Party.REPUBLICAN;
                event = state.name + ": a beloved local figure endorsed the " + partyWord(favored) + " ticket in District " + (district + 1) + ".";
                state.rallyMomentum.merge(district, favored == Party.DEMOCRAT ? 3.0f : -3.0f, Float::sum);
            } else if (roll < 82) {
                PartyTally poll = new PartyTally();
                for (int villageId : state.villageIds) {
                    Village village = active.get(villageId);
                    if (village != null) poll.add(village.tallyAll());
                }
                if (poll.total() > 0) {
                    event = state.name + ": a new poll puts Democrats at " + Math.round(100.0f * poll.democrats / poll.total())
                            + "%, Republicans at " + Math.round(100.0f * poll.republicans / poll.total())
                            + "% and independents at " + Math.round(100.0f * poll.independents / poll.total()) + "%.";
                } else {
                    event = state.name + ": pollsters report that nobody is answering their phones.";
                }
            } else if (roll < 88) {
                event = state.name + ": a televised debate is held."
                        + (target == null ? "" : " " + target.name() + " is widely seen as the winner.");
                adjustApproval(state, target, 6);
            } else if (roll < 94) {
                if (state.governor != null) {
                    event = state.name + ": Governor " + state.governor.name() + " delivers the state of the state address to a packed hall.";
                    adjustApproval(state, state.governor, 5);
                } else {
                    event = state.name + ": residents wonder aloud why the governor's office is empty.";
                }
            } else {
                int tightest = -1;
                float closest = Float.MAX_VALUE;
                for (int d = 0; d < districts; d++) {
                    float lean = Math.abs(state.districtLeans.getOrDefault(d, 0.0f));
                    if (lean < closest) {
                        closest = lean;
                        tightest = d;
                    }
                }
                event = state.name + ": District " + (tightest + 1) + " is the tightest race in the state. Both parties are pouring in volunteers.";
            }
            state.recentPoliticalEvents.add(0, event);
            while (state.recentPoliticalEvents.size() > 8) state.recentPoliticalEvents.remove(state.recentPoliticalEvents.size() - 1);
            announceAll("politics.event.news", event);
        }
    }

    /** Starts a rally for the elected local or state executive and sends loaded MCA residents toward the town center. */
    public int holdRally(Village village) {
        if (village == null) return 0;
        VillagePolitics local = village.getPolitics();
        Official speaker = local.local;
        PoliticalState state = states.get(local.stateId);
        if (speaker == null && state != null) speaker = state.governor;
        if (speaker == null && state != null) speaker = state.representatives.get(local.district);
        if (speaker == null && state != null && !state.senators.isEmpty()) speaker = state.senators.get(0);
        if (speaker == null) return 0;
        Vec3i center = village.getCenter();
        BlockPos target = new BlockPos(center.getX(), center.getY(), center.getZ());
        Box area = new Box(target).expand(64, 24, 64);
        List<VillagerEntityMCA> crowd = world.getEntitiesByClass(VillagerEntityMCA.class, area, e -> true);
        for (VillagerEntityMCA villager : crowd) {
            if (villager.getUuid().equals(speaker.id())) continue;
            villager.getNavigation().startMovingTo(target.getX() + world.random.nextInt(9) - 4, target.getY(), target.getZ() + world.random.nextInt(9) - 4, 1.0);
        }
        int district = local.district;
        if (state != null && district >= 0) state.rallyMomentum.merge(district, speaker.party() == Party.DEMOCRAT ? 4.0f : speaker.party() == Party.REPUBLICAN ? -4.0f : 0.0f, Float::sum);
        if (state != null) {
            state.officialApproval.putIfAbsent(speaker.id().toString(), 60);
            state.officialApproval.merge(speaker.id().toString(), 3, (a, b) -> Math.min(100, a + b));
            state.recentPoliticalEvents.add(0, speaker.name() + " held a rally in " + village.getName() + ". Crowd: " + crowd.size() + " residents.");
            while (state.recentPoliticalEvents.size() > 8) state.recentPoliticalEvents.remove(state.recentPoliticalEvents.size() - 1);
        }
        markDirty();
        announceVillage(village, "politics.event.rally", speaker, village.getName(), crowd.size());
        return crowd.size();
    }

    /** Everything the client needs to draw the district map of a state. Null if the state does not exist. */
    public DistrictMapData buildDistrictMap(int stateId) {
        PoliticalState state = states.get(stateId);
        if (state == null) {
            return null;
        }
        VillageManager manager = VillageManager.get(world);
        DistrictMapData data = new DistrictMapData(state.name);
        Map<Integer, PartyTally> tallies = new HashMap<>();
        Map<Integer, ArrayList<String>> townNames = new HashMap<>();
        Map<UUID, String> homes = new HashMap<>();
        for (int villageId : state.villageIds) {
            Village village = manager.getOrEmpty(villageId).orElse(null);
            if (village == null) {
                continue;
            }
            int district = state.villageDistricts.getOrDefault(villageId, -1);
            Vec3i center = village.getCenter();
            data.towns.add(new DistrictMapData.Town(village.getName(), center.getX(), center.getZ(), village.getPopulation(), district));
            for (UUID resident : village.getResidentPolitics().keySet()) {
                homes.put(resident, village.getName());
            }
            if (district < 0) {
                continue;
            }
            tallies.computeIfAbsent(district, ignored -> new PartyTally()).add(village.tallyAll());
            townNames.computeIfAbsent(district, ignored -> new ArrayList<>()).add(village.getName());
        }
        for (int d = 0; d < state.getDistrictCount(); d++) {
            int[] center = state.districtCenters.getOrDefault(d, new int[]{0, 0});
            Official representative = state.representatives.get(d);
            data.districts.add(new DistrictMapData.District(d, center[0], center[1],
                    tallies.getOrDefault(d, new PartyTally()), state.flippedGridCells.contains("district:" + d),
                    representative == null ? null : toPerson(representative, homes),
                    townNames.getOrDefault(d, new ArrayList<>())));
        }
        for (Official senator : state.senators) {
            data.senators.add(toPerson(senator, homes));
        }
        return data;
    }

    private static DistrictMapData.Person toPerson(Official official, Map<UUID, String> homes) {
        return new DistrictMapData.Person(official.name(), official.party().name(), official.votePercent(), homes.getOrDefault(official.id(), "?"));
    }

    public Map<Integer, Float> getDistrictLeans(int stateId) {
        PoliticalState state = states.get(stateId);
        return state == null ? Collections.emptyMap() : new HashMap<>(state.districtLeans);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Ticking
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Called every tick by the village manager, does real work only once in a while.
     */
    public void tick(VillageManager villages) {
        if (!Config.getInstance().enablePolitics) {
            return;
        }
        if (world.getTime() % 20 == 0) {
            checkBorders();
            boolean explorationChanged = false;
            for (ServerPlayerEntity player : world.getPlayers()) {
                int chunkX = player.getChunkPos().x;
                int chunkZ = player.getChunkPos().z;
                long key = StateMapData.key(chunkX, chunkZ);
                if (exploredChunks.add(key)) explorationChanged = true;
                if (!exploredTerrain.containsKey(key)) {
                    int[] samples = new int[16];
                    for (int sx = 0; sx < 4; sx++) {
                        for (int sz = 0; sz < 4; sz++) {
                            int blockX = chunkX * 16 + sx * 4 + 2;
                            int blockZ = chunkZ * 16 + sz * 4 + 2;
                            int surfaceY = world.getTopY(Heightmap.Type.WORLD_SURFACE, blockX, blockZ) - 1;
                            BlockPos pos = new BlockPos(blockX, Math.max(world.getBottomY(), surfaceY), blockZ);
                            samples[sx * 4 + sz] = world.getBlockState(pos).getMapColor(world, pos).color;
                        }
                    }
                    exploredTerrain.put(key, samples);
                    explorationChanged = true;
                }
            }
            if (explorationChanged) markDirty();
        }
        if (world.getTime() % REFRESH_INTERVAL != 0) {
            return;
        }

        long day = world.getTimeOfDay() / DAY;
        Map<Integer, Village> active = new HashMap<>();
        for (Village village : villages) {
            if (village.isVillage()) {
                active.put(village.getId(), village);
            }
        }

        tickElectionDayTraffic(active, day);
        pruneStates(active);
        claimVillagesByTerritory(active);
        claimVillagesByCounty(active);
        formStates(active);
        claimVillagesByCounty(active);
        electStates(active, day);
        electCounties(active, day);
        electLocals(active, day);
        tickGovernmentBudgets(active, day);
        refreshDistrictLeans(active);
        refreshCaches(active);
        implementStateLaws(active);
        implementLocalLaws(active);
        refreshGridPartyControl();
        processPoliticalEvents(active, day);
        markDirty();
    }

    /** Elected executives and legislatures enact their recorded platform proposals and apply supported policies. */
    private void implementLocalLaws(Map<Integer, Village> active) {
        for (Village village : active.values()) {
            VillagePolitics politics = village.getPolitics();
            if (politics.local == null) continue;
            boolean changed = politics.localLaws.add("Village Maintenance Ordinance");
            changed |= politics.localLaws.add("Market Licensing Ordinance");
            // The elected mayor/supervisor is the local executive responsible for applying the town's tax rule.
            if (politics.localLaws.contains("No Local Tax")) village.setTaxes(0.0f);
            if (changed) village.markDirty();
        }
    }

    /**
     * Takes away any election prop the villager should no longer hold: after voting, after polls close,
     * outside the campaign, or when they belong to no state. Runs from the villager's own tick.
     */
    public void reconcileElectionProps(VillagerEntityMCA villager) {
        long day = world.getTimeOfDay() / DAY;
        PoliticalState state = villager.getResidency().getHomeVillage()
                .flatMap(village -> states.values().stream().filter(s -> s.villageIds.contains(village.getId())).findFirst())
                .orElse(null);
        boolean enabled = Config.getInstance().enablePolitics && state != null;
        boolean voted = voterTripDay.getOrDefault(villager.getUuid(), -1L) == day;
        boolean pollsOpen = enabled && day == state.nextElectionDay && world.getTimeOfDay() % DAY < pollCloseTime(state);
        boolean campaigning = enabled && day >= state.nextElectionDay - 3L && day < state.nextElectionDay;
        boolean ballotAllowed = pollsOpen && !voted;
        boolean signAllowed = campaigning || ballotAllowed;
        for (Hand hand : Hand.values()) {
            ItemStack held = villager.getStackInHand(hand);
            boolean sign = held.isOf(ItemsMCA.DEMOCRATIC_CAMPAIGN_SIGN.get()) || held.isOf(ItemsMCA.REPUBLICAN_CAMPAIGN_SIGN.get());
            if ((sign && !signAllowed) || (held.isOf(ItemsMCA.ELECTION_BALLOT.get()) && !ballotAllowed)) {
                villager.setStackInHand(hand, ItemStack.EMPTY);
            }
        }
    }

    /**
     * Sends loaded adult residents to their village storage building to cast a paper ballot.
     * Villages without storage use the state's virtual capitol depot for a mail-in ballot.
     */
    private void tickElectionDayTraffic(Map<Integer, Village> active, long day) {
        if (world.getTime() % 200L != 0L) return;
        // Campaign signs and paper ballots are temporary election props. Reconcile them on
        // every election-traffic pass so they are removed as soon as polls close, and also
        // clean up stale props after a reload or when the next election is still far away.
        for (PoliticalState state : states.values()) {
            boolean campaignPeriod = day >= state.nextElectionDay - 3L && day <= state.nextElectionDay;
            boolean pollsOpen = day == state.nextElectionDay
                    && world.getTimeOfDay() % DAY < pollCloseTime(state);
            for (int villageId : state.villageIds) {
                Village village = active.get(villageId);
                if (village == null) continue;
                Vec3i center = village.getCenter();
                Box campaignArea = new Box(center.getX() - 256, world.getBottomY(), center.getZ() - 256,
                        center.getX() + 256, world.getTopY(), center.getZ() + 256);
                List<VillagerEntityMCA> residents = world.getEntitiesByClass(VillagerEntityMCA.class, campaignArea,
                        entity -> !entity.isBaby() && entity.getResidency().getHomeVillage().orElse(null) == village);
                for (VillagerEntityMCA villager : residents) {
                    ItemStack offHand = villager.getOffHandStack();
                    boolean hasCampaignSign = offHand.isOf(ItemsMCA.DEMOCRATIC_CAMPAIGN_SIGN.get())
                            || offHand.isOf(ItemsMCA.REPUBLICAN_CAMPAIGN_SIGN.get());
                    if (campaignPeriod && (day < state.nextElectionDay || pollsOpen)
                            && voterTripDay.getOrDefault(villager.getUuid(), -1L) != day) {
                        // Do not overwrite a resident's unrelated off-hand item.
                        if (offHand.isEmpty() || hasCampaignSign) {
                            ItemStack sign = villager.getPolitics().getParty() == Party.DEMOCRAT
                                    ? new ItemStack(ItemsMCA.DEMOCRATIC_CAMPAIGN_SIGN.get())
                                    : villager.getPolitics().getParty() == Party.REPUBLICAN
                                    ? new ItemStack(ItemsMCA.REPUBLICAN_CAMPAIGN_SIGN.get()) : ItemStack.EMPTY;
                            villager.setStackInHand(Hand.OFF_HAND, sign);
                        }
                    } else if (hasCampaignSign) {
                        villager.setStackInHand(Hand.OFF_HAND, ItemStack.EMPTY);
                    }

                    // Ballots are carried only while the polls are open. If the poll has
                    // closed, remove the election item and cancel the election-directed walk.
                    if (!pollsOpen && villager.getMainHandStack().isOf(ItemsMCA.ELECTION_BALLOT.get())) {
                        villager.setStackInHand(Hand.MAIN_HAND, ItemStack.EMPTY);
                        villager.getNavigation().stop();
                    }
                }
            }
        }
        for (PoliticalState state : states.values()) {
            if (day != state.nextElectionDay || world.getTimeOfDay() % DAY >= pollCloseTime(state)) continue;
            List<Village> members = state.villageIds.stream().map(active::get).filter(Objects::nonNull).toList();
            if (members.isEmpty()) continue;
            int capitolX = (int) members.stream().mapToInt(v -> v.getCenter().getX()).average().orElse(0);
            int capitolZ = (int) members.stream().mapToInt(v -> v.getCenter().getZ()).average().orElse(0);
            int capitolY = world.getTopY(Heightmap.Type.MOTION_BLOCKING, capitolX, capitolZ);
            BlockPos virtualCapitolDepot = new BlockPos(capitolX, capitolY, capitolZ);
            BlockPos mailDepot = members.stream()
                    .flatMap(village -> village.getBuildingsOfType("state_capitol"))
                    .map(building -> building.getCenter()).findFirst().orElse(virtualCapitolDepot);

            for (Village village : members) {
                List<BlockPos> pollingPlaces = village.getBuildingsOfType("storage")
                        .map(building -> building.getCenter()).toList();
                Vec3i center = village.getCenter();
                Box searchArea = new Box(center.getX() - 256, world.getBottomY(), center.getZ() - 256,
                        center.getX() + 256, world.getTopY(), center.getZ() + 256);
                List<VillagerEntityMCA> residents = world.getEntitiesByClass(VillagerEntityMCA.class, searchArea,
                        entity -> !entity.isBaby() && entity.getResidency().getHomeVillage().orElse(null) == village);
                for (VillagerEntityMCA villager : residents) {
                    if (voterTripDay.getOrDefault(villager.getUuid(), -1L) == day) continue;
                    if (villager.getMainHandStack().isEmpty()) {
                        villager.setStackInHand(Hand.MAIN_HAND, new ItemStack(ItemsMCA.ELECTION_BALLOT.get()));
                    }
                    BlockPos destination;
                    if (!pollingPlaces.isEmpty()) {
                        destination = pollingPlaces.stream().min(Comparator.comparingDouble(pos -> pos.getSquaredDistance(villager.getBlockPos()))).orElseThrow();
                    } else {
                        destination = mailDepot;
                    }
                    if (villager.squaredDistanceTo(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5) <= 16.0) {
                        // The ballot is delivered only when the resident reaches the polling building or mail-in depot.
                        voterTripDay.put(villager.getUuid(), day);
                        villager.getNavigation().stop();
                        reconcileElectionProps(villager);
                    } else {
                        villager.getNavigation().startMovingTo(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5, 0.85);
                    }
                }
            }
        }
        voterTripDay.entrySet().removeIf(entry -> entry.getValue() < day - 28L);
    }

    /**
     * Collects a transparent, deterministic daily tax estimate and pays recurring government
     * operating costs. These are simulation units, not Minecraft items or real currency.
     */
    private void tickGovernmentBudgets(Map<Integer, Village> active, long day) {
        if (day < 0) return;
        for (PoliticalState state : states.values()) {
            if (state.lastBudgetDay == day) continue;
            long population = 0L;
            for (int villageId : state.villageIds) {
                Village village = active.get(villageId);
                if (village != null) population += Math.max(0, village.getPopulation());
            }
            long revenue = Math.max(0L, Math.round(population * 2.0 * state.stateTaxRate));
            long operating = Math.max(1L, population / 4L + state.representatives.size() * 8L + state.senators.size() * 12L);
            long publicWorks = state.activeLaws.contains("Public Works Program") ? Math.max(1L, population / 3L) : 0L;
            long safety = state.activeLaws.contains("Community Safety Program") ? Math.max(1L, population / 4L) : 0L;
            state.taxRevenue += revenue;
            state.treasury = Math.max(0L, state.treasury + revenue - operating - publicWorks - safety);
            state.governmentExpenses += operating + publicWorks + safety;
            state.publicWorksBudget += publicWorks;
            state.safetyBudget += safety;
            state.servicesBudget += operating;
            state.lastBudgetDay = day;
        }

        for (County county : counties.values()) {
            if (county.lastBudgetDay == day) continue;
            long population = 0L;
            for (Village village : active.values()) {
                Vec3i center = village.getCenter();
                long chunk = StateMapData.key(Math.floorDiv(center.getX(), 16), Math.floorDiv(center.getZ(), 16));
                if (countyOwner.getOrDefault(chunk, -1) == county.id) {
                    population += Math.max(0, village.getPopulation());
                }
            }
            long revenue = Math.max(0L, Math.round(population * 2.0 * county.countyTaxRate));
            long works = Math.max(1L, population / 5L);
            long services = Math.max(1L, population / 6L);
            long expenses = works + services;
            county.taxRevenue += revenue;
            county.treasury = Math.max(0L, county.treasury + revenue - expenses);
            county.expenses += expenses;
            county.publicWorksBudget += works;
            county.servicesBudget += services;
            county.lastBudgetDay = day;
        }
    }

    private void implementStateLaws(Map<Integer, Village> active) {
        for (PoliticalState state : states.values()) {
            if (!state.representatives.isEmpty() && !state.proposedLaws.isEmpty()) {
                for (String bill : new ArrayList<>(state.proposedLaws)) {
                    // Player-introduced bills stay pending until the player starts a debate and requests a roll call.
                    String workflowStatus = state.billStatus.getOrDefault(bill, "");
                    if (workflowStatus.equals("proposed") || workflowStatus.equals("debate")) continue;
                    int yes = 0, no = 0;
                    List<Official> legislators = new ArrayList<>(state.representatives.values());
                    legislators.addAll(state.senators);
                    StringBuilder rollCall = new StringBuilder();
                    for (Official member : legislators) {
                        boolean supports = switch (bill.toLowerCase(Locale.ROOT)) {
                            case "business licensing" -> member.party() != Party.REPUBLICAN;
                            case "community safety program" -> member.party() != Party.INDEPENDENT;
                            case "public works program" -> true;
                            case "no municipal tax" -> member.party() == Party.REPUBLICAN;
                            case "municipal tax: 5%" -> member.party() != Party.REPUBLICAN;
                            default -> member.party() != Party.INDEPENDENT;
                        };
                        if (supports) yes++; else no++;
                        if (rollCall.length() > 0) rollCall.append("; ");
                        rollCall.append(member.name()).append(" (").append(member.party().name()).append("): ")
                                .append(supports ? "Yea" : "Nay");
                    }
                    String vote = "Yea " + yes + " – Nay " + no;
                    state.billVoteRecords.put(bill, vote);
                    state.billIndividualVotes.put(bill, rollCall.toString());
                    state.billDebates.put(bill, "The bill was debated by " + legislators.size()
                            + " sitting legislators. The recorded positions followed each member's party platform; "
                            + "the roll-call record lists every member's yea or nay vote.");
                    if (yes <= no) {
                        state.billStatus.put(bill, "Failed in legislature (" + vote + ")");
                        state.proposedLaws.remove(bill);
                        state.recentPoliticalEvents.add(0, state.name + ": the legislature rejected " + bill + " (" + vote + ").");
                    } else if (state.governor == null) {
                        state.billStatus.put(bill, "Passed legislature; awaiting governor (" + vote + ")");
                    } else {
                        boolean signs = state.governor.party() != Party.INDEPENDENT || world.random.nextInt(4) != 0;
                        if (signs) {
                            state.activeLaws.add(bill);
                            state.vetoedLaws.remove(bill);
                            state.billStatus.put(bill, "Signed and enacted (" + vote + ")");
                            state.proposedLaws.remove(bill);
                            state.recentPoliticalEvents.add(0, state.name + ": Governor " + state.governor.name() + " signed " + bill + " into law.");
                        } else {
                            state.vetoedLaws.add(bill);
                            if (yes * 3 >= legislators.size() * 2) {
                                state.activeLaws.add(bill);
                                state.vetoedLaws.remove(bill);
                                state.billStatus.put(bill, "Governor veto overridden by two-thirds legislative vote (" + vote + ")");
                                state.proposedLaws.remove(bill);
                                state.recentPoliticalEvents.add(0, state.name + ": the legislature overrode Governor " + state.governor.name() + "'s veto of " + bill + ".");
                            } else {
                                state.billStatus.put(bill, "Vetoed; override failed (" + vote + ")");
                                state.proposedLaws.remove(bill);
                                state.recentPoliticalEvents.add(0, state.name + ": Governor " + state.governor.name() + " vetoed " + bill + "; the override lacked two-thirds support.");
                            }
                        }
                    }
                }
            }
            for (int villageId : state.villageIds) {
                Village village = active.get(villageId);
                if (village == null) continue;
                float tax = state.stateTaxRate;
                if (state.activeLaws.contains("No Municipal Tax")) tax = 0.0f;
                if (state.activeLaws.contains("Municipal Tax: 5%")) tax = 0.05f;
                village.setTaxes(Math.max(0.0f, Math.min(1.0f, tax)));
                village.markDirty();
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // States
    // ------------------------------------------------------------------------------------------------------------

    // ------------------------------------------------------------------------------------------------------------
    // Drawn states
    // ------------------------------------------------------------------------------------------------------------

    private void rebuildOwners() {
        countyOwner.clear();
        for (County county : counties.values()) {
            for (long chunk : county.territory) {
                countyOwner.put(chunk, county.id);
            }
        }
        chunkOwner.clear();
        for (PoliticalState state : states.values()) {
            for (long chunk : state.territory) {
                chunkOwner.put(chunk, state.id);
            }
        }
        // Counties are subordinate to states: discard persisted county chunks that no longer
        // belong to a state, and never rebuild an owner entry outside its parent state.
        for (County county : counties.values()) {
            county.territory.removeIf(chunk -> !chunkOwner.containsKey(chunk));
            for (long chunk : county.territory) {
                countyOwner.put(chunk, county.id);
            }
        }
        // District cells are always clipped to the owning state's territory.
        for (PoliticalState state : states.values()) {
            rebuildDistrictGrid(state);
        }
    }

    /** Rebuilds district cells only for chunks inside this state's territory. */
    private void rebuildDistrictGrid(PoliticalState state) {
        state.gridDistricts.clear();
        if (state.districtCenters.isEmpty() || state.territory.isEmpty()) return;
        for (long chunk : state.territory) {
            int chunkX = StateMapData.chunkX(chunk);
            int chunkZ = StateMapData.chunkZ(chunk);
            double blockX = chunkX * 16.0 + 8.0;
            double blockZ = chunkZ * 16.0 + 8.0;
            int bestDistrict = -1;
            double bestDistance = Double.MAX_VALUE;
            for (Map.Entry<Integer, int[]> entry : state.districtCenters.entrySet()) {
                int[] center = entry.getValue();
                double dx = center[0] - blockX;
                double dz = center[1] - blockZ;
                double distance = dx * dx + dz * dz;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestDistrict = entry.getKey();
                }
            }
            if (bestDistrict >= 0) {
                state.gridDistricts.put(chunkX + "," + chunkZ, bestDistrict);
            }
        }
    }

    /** Creates an empty state that the player will draw onto the map. */
    public PoliticalState createDrawnState(String name, int color) {
        String cleaned = name == null ? "" : name.trim();
        if (cleaned.length() > 24) {
            cleaned = cleaned.substring(0, 24);
        }
        PoliticalState state = new PoliticalState(++lastStateId, cleaned.isEmpty() ? pickStateName() : cleaned);
        state.drawn = true;
        state.color = color & 0xFFFFFF;
        state.localStyle = world.random.nextFloat() < Config.getInstance().politicsSupervisorChance
                ? Office.SUPERVISOR : Office.MAYOR;
        state.activeLaws.add("No Municipal Tax");
        state.proposedLaws.add("Business Licensing");
        state.proposedLaws.add("Community Safety Program");
        state.proposedLaws.add("Public Works Program");
        states.put(state.id, state);
        markDirty();
        return state;
    }

    /** Deletes a drawn state. Its villages are released and may join another state. */
    public boolean deleteDrawnState(int stateId) {
        PoliticalState state = states.get(stateId);
        if (state == null || !state.drawn || state.locked) {
            return false;
        }
        states.remove(stateId);
        rebuildOwners();
        markDirty();
        return true;
    }

    /** Toggles protection for a drawn state. */
    public boolean toggleStateLock(int stateId) {
        PoliticalState state = states.get(stateId);
        if (state == null || !state.drawn) return false;
        state.locked = !state.locked;
        markDirty();
        return true;
    }

    /**
     * Paints (or erases) chunks. A chunk belongs to at most one drawn state, so painting takes it from its old owner.
     * Returns how many chunks actually changed.
     */
    public int paintChunks(int stateId, long[] chunks, boolean erase) {
        PoliticalState target = states.get(stateId);
        if (!erase && (target == null || !target.drawn || target.locked)) {
            return 0;
        }
        int changed = 0;
        for (long chunk : chunks) {
            if (erase) {
                Integer previous = chunkOwner.remove(chunk);
                if (previous != null) {
                    PoliticalState old = states.get(previous);
                    if (old != null && old.locked) {
                        chunkOwner.put(chunk, previous); // locked territory is protected from erasing
                        continue;
                    }
                    if (old != null) old.territory.remove(chunk);
                    changed++;
                }
            } else {
                Integer previous = chunkOwner.put(chunk, stateId);
                if (previous != null && previous == stateId) {
                    continue;
                }
                if (previous != null) {
                    PoliticalState old = states.get(previous);
                    if (old != null && old.locked) {
                        chunkOwner.put(chunk, previous); // never transfer a locked state's chunks
                        continue;
                    }
                    if (old != null) old.territory.remove(chunk);
                }
                target.territory.add(chunk);
                changed++;
            }
        }
        if (changed > 0) {
            // A county chunk cannot survive outside its parent state's newly painted border.
            for (County county : counties.values()) {
                county.territory.removeIf(chunk -> !chunkOwner.containsKey(chunk));
            }
            rebuildOwners();
            markDirty();
        }
        return changed;
    }

    /** What the state-drawing screen shows: all states, the drawn chunks around the player, and nearby towns. */
    public StateMapData buildStateMap(ServerPlayerEntity player, int radius) {
        int centerX = player.getChunkPos().x;
        int centerZ = player.getChunkPos().z;
        StateMapData data = new StateMapData(centerX, centerZ, radius);
        Map<Integer, PartyTally> stateTallies = new HashMap<>();
        Map<Integer, PartyTally> countyTallies = new HashMap<>();
        Map<Integer, Integer> stateVillageCounts = new HashMap<>();
        Map<Integer, Integer> countyVillageCounts = new HashMap<>();
        for (Village village : VillageManager.get(world)) {
            if (!village.isVillage()) continue;
            PartyTally residents = village.tallyAll();
            int stateId = village.getPolitics().stateId;
            int countyId = village.getPolitics().countyId;
            if (stateId >= 0) {
                stateTallies.computeIfAbsent(stateId, ignored -> new PartyTally()).add(residents);
                stateVillageCounts.merge(stateId, 1, Integer::sum);
            }
            if (countyId >= 0) {
                // County partisan lean is based on the actual eligible electorate, not every
                // resident (children are excluded just as they are in county elections).
                PartyTally countyVoters = new PartyTally();
                village.getResidentPolitics().values().stream()
                        .filter(ResidentPolitics::adult)
                        .forEach(resident -> countyVoters.add(resident.party()));
                countyTallies.computeIfAbsent(countyId, ignored -> new PartyTally()).add(countyVoters);
                countyVillageCounts.merge(countyId, 1, Integer::sum);
            }
        }
        for (PoliticalState state : states.values()) {
            PartyTally tally = stateTallies.getOrDefault(state.id, new PartyTally());
            data.states.add(new StateMapData.StateInfo(state.id, state.name, state.getColor(), state.drawn,
                    stateVillageCounts.getOrDefault(state.id, state.villageIds.size()), tally.getLean(), tally.getLeadLabel(), state.locked));
            if (state.latestElectionResults.isEmpty()) {
                data.electionResults.add(state.name + ": No election results yet");
            } else {
                state.latestElectionResults.forEach((race, result) ->
                        data.electionResults.add(state.name + " " + race + ": " + result));
            }
        }
        // Publish county electorate tallies to the client. This was previously calculated but
        // never copied into StateMapData, leaving the county layer without real lean values.
        for (County county : counties.values()) {
            PartyTally tally = countyTallies.getOrDefault(county.id, new PartyTally());
            data.counties.add(new StateMapData.StateInfo(county.id, county.name, county.color, true,
                    countyVillageCounts.getOrDefault(county.id, 0), tally.getLean(), tally.getLeadLabel()));
            data.electionResults.add(county.name + " County: " + county.latestElectionResults);
        }
        // Send the complete explored political atlas, not just a small square around the player.
        // This allows the client to pan and zoom far out without losing state or county fills.
        data.owners.putAll(chunkOwner);
        data.countyOwners.putAll(countyOwner);
        for (long key : exploredChunks) {
            data.explored.add(key);
            int[] terrain = exploredTerrain.get(key);
            if (terrain != null) data.terrainSamples.put(key, terrain);
        }
        for (Village village : VillageManager.get(world)) {
            if (!village.isVillage()) continue;
            Vec3i c = village.getCenter();
            data.towns.add(new StateMapData.TownInfo(village.getName(), c.getX(), c.getZ()));
        }
        return data;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Counties
    // ------------------------------------------------------------------------------------------------------------

    public County createCounty(String name, int color) {
        String cleaned = name == null ? "" : name.trim();
        if (cleaned.toLowerCase(Locale.ROOT).endsWith(" county")) {
            cleaned = cleaned.substring(0, cleaned.length() - " county".length()).trim();
        }
        if (cleaned.length() > 20) {
            cleaned = cleaned.substring(0, 20);
        }
        if (cleaned.isEmpty()) {
            Set<String> used = counties.values().stream().map(c -> c.name).collect(Collectors.toSet());
            List<String> pool = new ArrayList<>(Arrays.asList(COUNTY_NAMES));
            pool.removeAll(used);
            cleaned = pool.isEmpty() ? "County " + (lastCountyId + 1) : pool.get(world.random.nextInt(pool.size()));
        }
        County county = new County(++lastCountyId, cleaned, color & 0xFFFFFF);
        counties.put(county.id, county);
        markDirty();
        return county;
    }

    public boolean deleteCounty(int countyId) {
        if (counties.remove(countyId) == null) {
            return false;
        }
        rebuildOwners();
        markDirty();
        return true;
    }

    public int paintCountyChunks(int countyId, long[] chunks, boolean erase) {
        County target = counties.get(countyId);
        if (!erase && target == null) {
            return 0;
        }
        int changed = 0;
        for (long chunk : chunks) {
            // A county may only claim land already assigned to a state.
            if (!erase && !chunkOwner.containsKey(chunk)) {
                continue;
            }
            if (erase) {
                Integer previous = countyOwner.remove(chunk);
                if (previous != null) {
                    County old = counties.get(previous);
                    if (old != null) old.territory.remove(chunk);
                    changed++;
                }
            } else {
                Integer previous = countyOwner.put(chunk, countyId);
                if (previous != null && previous == countyId) {
                    continue;
                }
                if (previous != null) {
                    County old = counties.get(previous);
                    if (old != null) old.territory.remove(chunk);
                }
                target.territory.add(chunk);
                changed++;
            }
        }
        if (changed > 0) {
            markDirty();
        }
        return changed;
    }

    /** A village belongs to the county whose land holds its centre. */
    private void claimVillagesByCounty(Map<Integer, Village> active) {
        for (Village village : active.values()) {
            VillagePolitics p = village.getPolitics();
            Vec3i c = village.getCenter();
            Integer owner = countyOwner.get(StateMapData.key(c.getX() >> 4, c.getZ() >> 4));
            int id = owner == null ? -1 : owner;
            County county = counties.get(id);
            String name = county == null ? "" : county.name;
            if (p.countyId != id || !p.countyName.equals(name)) {
                p.countyId = id;
                p.countyName = name;
                if (county == null) p.countyExecutive = null;
                village.markDirty();
            }
        }
    }

    private void electCounties(Map<Integer, Village> active, long day) {
        for (County county : counties.values()) {
            List<Village> members = active.values().stream().filter(v -> v.getPolitics().countyId == county.id).toList();
            List<Voter> voters = adults(members);
            Set<UUID> present = voters.stream().map(Voter::id).collect(Collectors.toSet());
            if (county.executive != null && !present.contains(county.executive.id())) {
                county.executive = null;
                county.nextElectionDay = Math.min(county.nextElectionDay, day);
            }
            if (voters.isEmpty()) continue;
            boolean countyElectionDue = day >= county.nextElectionDay;
            if (!countyElectionDue) continue;
            if (world.getTimeOfDay() % DAY < pollCloseTime(county, members)) continue;
            Set<UUID> taken = new HashSet<>();
            for (Village village : members) {
                PoliticalState state = states.get(village.getPolitics().stateId);
                if (state != null) taken.addAll(officeHolders(state));
                if (village.getPolitics().local != null) taken.add(village.getPolitics().local.id());
            }
            Official elected = holdElection(Office.COUNTY_EXECUTIVE, voters, county.executive, taken);
            county.latestElectionResults = lastElectionBallotSummary;
            county.latestIndividualBallots = new ArrayList<>(lastElectionIndividualBallots);
            if (elected != null) {
                county.executive = elected;
                county.latestElectionResults = elected.name() + " won with " + elected.votePercent() + "%; " + lastElectionBallotSummary;
                county.nextElectionDay = day + Math.max(1, Config.getInstance().politicsElectionIntervalDays);
                announceAll("politics.event.county_elected", elected.name(),
                        Text.translatable(elected.party().getTranslationKey()), elected.votePercent(), county.name);
                announceAll("politics.event.news", county.name + " County polls have closed. " + county.latestElectionResults);
            } else {
                county.nextElectionDay = day + 1;
            }
        }
    }

    private void leaveState(PoliticalState state, Village village) {
        state.villageIds.remove(Integer.valueOf(village.getId()));
        state.villageDistricts.remove(village.getId());
        VillagePolitics p = village.getPolitics();
        p.stateId = -1;
        p.stateName = "";
        p.governor = null;
        p.senators = new ArrayList<>();
        p.representative = null;
        p.district = -1;
        village.markDirty();
    }

    /** A village whose centre lies inside a drawn state belongs to that state, whatever else would have happened. */
    private void claimVillagesByTerritory(Map<Integer, Village> active) {
        if (chunkOwner.isEmpty() && states.values().stream().noneMatch(s -> s.drawn)) {
            return;
        }
        for (Village village : active.values()) {
            VillagePolitics p = village.getPolitics();
            Vec3i c = village.getCenter();
            Integer owner = chunkOwner.get(StateMapData.key(c.getX() >> 4, c.getZ() >> 4));
            PoliticalState current = states.get(p.stateId);
            if (owner != null) {
                PoliticalState target = states.get(owner);
                if (target == null || target == current) continue;
                if (current != null) leaveState(current, village);
                joinState(target, village);
            } else if (current != null && current.drawn) {
                // the land under this village was erased from its state
                leaveState(current, village);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Border crossings
    // ------------------------------------------------------------------------------------------------------------

    /** The state a player is standing in: the drawn state owning their chunk, else the state of the town they are in. */
    private int stateAt(ServerPlayerEntity player) {
        Integer owner = chunkOwner.get(StateMapData.key(player.getChunkPos().x, player.getChunkPos().z));
        if (owner != null && states.containsKey(owner)) {
            return owner;
        }
        return VillageManager.get(world).findNearestVillage(player)
                .map(v -> v.getPolitics().stateId)
                .filter(states::containsKey)
                .orElse(-1);
    }

    private void checkBorders() {
        for (ServerPlayerEntity player : world.getPlayers()) {
            List<net.minecraft.text.MutableText> parts = new ArrayList<>();

            int now = stateAt(player);
            Integer before = lastBorderState.put(player.getUuid(), now);
            int was = before == null ? -1 : before;
            if (was != now) {
                PoliticalState from = states.get(was);
                PoliticalState to = states.get(now);
                if (from != null && to != null) {
                    parts.add(Text.translatable("politics.border.cross", from.name, to.name));
                } else if (to != null) {
                    parts.add(Text.translatable("politics.border.enter", to.name));
                } else if (from != null) {
                    parts.add(Text.translatable("politics.border.leave", from.name));
                }
                if (to != null && to.governor != null && was != now) {
                    parts.add(Text.literal("Governor: " + to.governor.name()));
                }
            }

            Integer countyOwned = countyOwner.get(StateMapData.key(player.getChunkPos().x, player.getChunkPos().z));
            int countyNow = countyOwned != null && counties.containsKey(countyOwned) ? countyOwned : -1;
            Integer countyBefore = lastBorderCounty.put(player.getUuid(), countyNow);
            int countyWas = countyBefore == null ? -1 : countyBefore;
            if (countyWas != countyNow) {
                County from = counties.get(countyWas);
                County to = counties.get(countyNow);
                if (from != null && to != null) {
                    parts.add(Text.translatable("politics.border.county.cross", from.name, to.name));
                } else if (to != null) {
                    parts.add(Text.translatable("politics.border.county.enter", to.name));
                } else if (from != null) {
                    parts.add(Text.translatable("politics.border.county.leave", from.name));
                }
            }

            if (parts.isEmpty()) {
                continue;
            }
            net.minecraft.text.MutableText message = Text.literal("");
            for (int i = 0; i < parts.size(); i++) {
                if (i > 0) message.append(Text.literal("  |  "));
                message.append(parts.get(i));
            }
            player.sendMessage(message.formatted(Formatting.GOLD), !Config.getInstance().showNotificationsAsChat);
        }
    }

    private void pruneStates(Map<Integer, Village> active) {
        Iterator<PoliticalState> it = states.values().iterator();
        while (it.hasNext()) {
            PoliticalState state = it.next();
            state.villageIds.removeIf(id -> !active.containsKey(id));
            state.villageDistricts.keySet().removeIf(id -> !state.villageIds.contains(id));
            if (state.villageIds.isEmpty() && !state.drawn) {
                it.remove();
            }
        }
        // villages pointing to a state that no longer exists
        for (Village village : active.values()) {
            VillagePolitics p = village.getPolitics();
            if (p.hasState() && !states.containsKey(p.stateId)) {
                p.stateId = -1;
                p.stateName = "";
                p.governor = null;
                p.senators = new ArrayList<>();
                p.representative = null;
                p.district = -1;
                village.markDirty();
            }
        }
    }

    private static double horizontalDistance(Village a, Village b) {
        Vec3i ca = a.getCenter();
        Vec3i cb = b.getCenter();
        double dx = ca.getX() - cb.getX();
        double dz = ca.getZ() - cb.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private void formStates(Map<Integer, Village> active) {
        if (!Config.getInstance().politicsAutoStates) {
            return;
        }
        int radius = Config.getInstance().politicsStateRadius;
        int minPop = Config.getInstance().politicsMinPopulation;
        int minVillages = Math.max(1, Config.getInstance().politicsMinVillagesPerState);

        List<Village> free = active.values().stream()
                .filter(v -> !v.getPolitics().hasState() && v.getPopulation() >= minPop)
                .sorted(Comparator.comparingInt(Village::getId))
                .collect(Collectors.toCollection(ArrayList::new));

        // join existing states if close enough to any member
        Iterator<Village> it = free.iterator();
        while (it.hasNext()) {
            Village village = it.next();
            PoliticalState best = null;
            double bestDistance = Double.MAX_VALUE;
            for (PoliticalState state : states.values()) {
                if (state.drawn) continue; // drawn states only grow by drawing
                for (int id : state.villageIds) {
                    Village other = active.get(id);
                    if (other != null) {
                        double d = horizontalDistance(village, other);
                        if (d <= radius && d < bestDistance) {
                            bestDistance = d;
                            best = state;
                        }
                    }
                }
            }
            if (best != null) {
                joinState(best, village);
                it.remove();
            }
        }

        // found new states from connected clusters
        Set<Integer> visited = new HashSet<>();
        for (Village start : free) {
            if (visited.contains(start.getId())) {
                continue;
            }
            List<Village> cluster = new ArrayList<>();
            Deque<Village> queue = new ArrayDeque<>();
            queue.add(start);
            visited.add(start.getId());
            while (!queue.isEmpty()) {
                Village current = queue.poll();
                cluster.add(current);
                for (Village other : free) {
                    if (!visited.contains(other.getId()) && horizontalDistance(current, other) <= radius) {
                        visited.add(other.getId());
                        queue.add(other);
                    }
                }
            }

            if (cluster.size() >= minVillages) {
                PoliticalState state = new PoliticalState(++lastStateId, pickStateName());
                state.localStyle = world.random.nextFloat() < Config.getInstance().politicsSupervisorChance
                        ? Office.SUPERVISOR : Office.MAYOR;
                states.put(state.id, state);
                state.activeLaws.add("No Municipal Tax");
                state.proposedLaws.add("Business Licensing");
                state.proposedLaws.add("Community Safety Program");
                state.proposedLaws.add("Public Works Program");
                cluster.forEach(v -> joinState(state, v));
                announceAll("politics.event.state_founded", state.name, cluster.size());
            }
        }
    }

    private void joinState(PoliticalState state, Village village) {
        if (!state.villageIds.contains(village.getId())) {
            state.villageIds.add(village.getId());
        }
        VillagePolitics p = village.getPolitics();
        p.stateId = state.id;
        p.stateName = state.name;
        p.localOffice = state.localStyle;
        // a village switching government style loses its old local official
        if (p.local != null && p.local.office() != state.localStyle) {
            p.local = null;
        }
        village.markDirty();
        // districts are redrawn on the next election pass, because the member list just changed
    }

    private String pickStateName() {
        Set<String> used = states.values().stream().map(s -> s.name).collect(Collectors.toSet());
        List<String> pool = new ArrayList<>(Arrays.asList(STATE_NAMES));
        pool.removeAll(used);
        if (!pool.isEmpty()) {
            return pool.get(world.random.nextInt(pool.size()));
        }
        return STATE_NAMES[world.random.nextInt(STATE_NAMES.length)] + " " + (lastStateId + 1);
    }

    /**
     * Draws the districts. Villages are grouped by where they are on the map (population-weighted k-means), so a
     * district is a real neighbourhood of nearby towns rather than a random pile of them. Each group's centre becomes
     * the district centre; the district on the map is everything closer to that centre than to any other.
     *
     * Every district is guaranteed at least one village, so no district is ever empty.
     */
    private void assignDistricts(PoliticalState state, List<Village> members) {
        state.villageDistricts.clear();
        state.districtCenters.clear();
        state.gridDistricts.clear();
        if (members.isEmpty()) {
            return;
        }

        List<Village> villages = new ArrayList<>(members);
        villages.sort(Comparator.comparingInt(Village::getId));
        int n = villages.size();
        double[] x = new double[n];
        double[] z = new double[n];
        double[] w = new double[n];
        int population = 0;
        for (int i = 0; i < n; i++) {
            Vec3i c = villages.get(i).getCenter();
            x[i] = c.getX();
            z[i] = c.getZ();
            int pop = villages.get(i).getPopulation();
            w[i] = Math.max(1, pop);
            population += pop;
        }

        int k = (population + TARGET_DISTRICT_POPULATION - 1) / TARGET_DISTRICT_POPULATION;
        k = Math.max(Math.min(2, n), k);
        k = Math.min(Math.min(MAX_DISTRICTS, n), k);

        // seed with the biggest village, then repeatedly the village farthest from every seed so far
        double[] cx = new double[k];
        double[] cz = new double[k];
        int first = 0;
        for (int i = 1; i < n; i++) {
            if (w[i] > w[first]) first = i;
        }
        cx[0] = x[first];
        cz[0] = z[first];
        for (int c = 1; c < k; c++) {
            int far = 0;
            double farDistance = -1.0;
            for (int i = 0; i < n; i++) {
                double nearest = Double.MAX_VALUE;
                for (int j = 0; j < c; j++) {
                    double dx = x[i] - cx[j];
                    double dz = z[i] - cz[j];
                    nearest = Math.min(nearest, dx * dx + dz * dz);
                }
                if (nearest > farDistance) {
                    farDistance = nearest;
                    far = i;
                }
            }
            cx[c] = x[far];
            cz[c] = z[far];
        }

        int[] assign = new int[n];
        for (int iteration = 0; iteration < 12; iteration++) {
            assignNearest(x, z, cx, cz, assign);
            double[] sumX = new double[k];
            double[] sumZ = new double[k];
            double[] sumW = new double[k];
            for (int i = 0; i < n; i++) {
                sumX[assign[i]] += x[i] * w[i];
                sumZ[assign[i]] += z[i] * w[i];
                sumW[assign[i]] += w[i];
            }
            for (int c = 0; c < k; c++) {
                if (sumW[c] > 0) {
                    cx[c] = sumX[c] / sumW[c];
                    cz[c] = sumZ[c] / sumW[c];
                }
            }
        }
        // whole-block centres, so the client can redraw exactly the same borders
        for (int c = 0; c < k; c++) {
            cx[c] = Math.round(cx[c]);
            cz[c] = Math.round(cz[c]);
        }
        assignNearest(x, z, cx, cz, assign);

        // keep only districts that contain a village, numbered west to east
        List<Integer> used = new ArrayList<>();
        for (int c = 0; c < k; c++) {
            for (int i = 0; i < n; i++) {
                if (assign[i] == c) {
                    used.add(c);
                    break;
                }
            }
        }
        used.sort(Comparator.<Integer>comparingDouble(c -> cx[c]).thenComparingDouble(c -> cz[c]));
        Map<Integer, Integer> renumber = new HashMap<>();
        for (int i = 0; i < used.size(); i++) {
            int c = used.get(i);
            renumber.put(c, i);
            state.districtCenters.put(i, new int[]{(int) cx[c], (int) cz[c]});
        }
        for (int i = 0; i < n; i++) {
            state.villageDistricts.put(villages.get(i).getId(), renumber.get(assign[i]));
        }
        rebuildDistrictGrid(state);
    }

    private static void assignNearest(double[] x, double[] z, double[] cx, double[] cz, int[] assign) {
        for (int i = 0; i < x.length; i++) {
            int best = 0;
            double bestDistance = Double.MAX_VALUE;
            for (int c = 0; c < cx.length; c++) {
                double dx = x[i] - cx[c];
                double dz = z[i] - cz[c];
                double distance = dx * dx + dz * dz;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = c;
                }
            }
            assign[i] = best;
        }
    }

    /** Which active village (if any) this person lives in. */
    private Integer homeVillage(PoliticalState state, Map<Integer, Village> active, UUID person) {
        for (int villageId : state.villageIds) {
            Village village = active.get(villageId);
            if (village != null && village.getResidentPolitics().containsKey(person)) {
                return villageId;
            }
        }
        return null;
    }

    /**
     * Redraws the districts. Sitting representatives keep their seat if they live in a new district that has no
     * representative yet, so people follow their homes instead of being reshuffled; everyone else's seat goes vacant.
     */
    private void redistrict(PoliticalState state, Map<Integer, Village> active) {
        List<Village> members = state.villageIds.stream().map(active::get).filter(Objects::nonNull).toList();
        Map<Integer, Official> previous = new TreeMap<>(state.representatives);
        assignDistricts(state, members);
        state.representatives.clear();
        for (Official representative : previous.values()) {
            Integer home = homeVillage(state, active, representative.id());
            Integer district = home == null ? null : state.villageDistricts.get(home);
            if (district != null && !state.representatives.containsKey(district)) {
                state.representatives.put(district, representative);
            }
        }
        state.districtLeans.clear();
        state.rallyMomentum.clear();
        state.gridPartyControl.clear();
        state.flippedGridCells.clear();
    }

    // ------------------------------------------------------------------------------------------------------------
    // Elections
    // ------------------------------------------------------------------------------------------------------------

    private record Voter(UUID id, String name, ResidentPolitics politics) {
    }

    private static List<Voter> adults(Collection<Village> villages) {
        List<Voter> result = new ArrayList<>();
        for (Village village : villages) {
            village.getResidentPolitics().forEach((uuid, rp) -> {
                if (rp.adult()) {
                    result.add(new Voter(uuid, village.getResidentNames().getOrDefault(uuid, "?"), rp));
                }
            });
        }
        return result;
    }

    private Set<UUID> officeHolders(PoliticalState state) {
        Set<UUID> result = new HashSet<>();
        if (state.governor != null) {
            result.add(state.governor.id());
        }
        state.senators.forEach(o -> result.add(o.id()));
        state.representatives.values().forEach(o -> result.add(o.id()));
        return result;
    }

    private void syncSenators(PoliticalState state) {
        state.senators.clear();
        state.districtSenators.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> state.senators.add(entry.getValue()));
    }

    private void announceElectionNight(PoliticalState state) {
        PartyTally house = new PartyTally();
        state.representatives.values().forEach(o -> house.add(o.party()));
        PartyTally senate = new PartyTally();
        state.senators.forEach(o -> senate.add(o.party()));
        String ballotSummary = state.latestElectionResults.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + " ballots: " + e.getValue())
                .collect(Collectors.joining("; "));
        String text = state.name + " election night: " + (state.governor == null ? "no governor, " : "Governor " + state.governor.name()
                + " (" + partyWord(state.governor.party()) + "), ") + "House seats " + house.democrats + " D / " + house.republicans
                + " R / " + house.independents + " I, Senate " + senate.democrats + " D / " + senate.republicans
                + " R / " + senate.independents + " I. Actual simulated ballots — " + ballotSummary + ".";
        state.recentPoliticalEvents.add(0, text);
        while (state.recentPoliticalEvents.size() > 8) state.recentPoliticalEvents.remove(state.recentPoliticalEvents.size() - 1);
        announceAll("politics.event.news", text);
    }

    private void electStates(Map<Integer, Village> active, long day) {
        for (PoliticalState state : states.values()) {
            List<Village> members = state.villageIds.stream().map(active::get).filter(Objects::nonNull).toList();
            if (members.isEmpty()) {
                continue;
            }

            // redraw the districts when towns joined or left, or when the 28-day cycle is up
            Set<Integer> memberIds = members.stream().map(Village::getId).collect(Collectors.toSet());
            if (!memberIds.equals(state.villageDistricts.keySet()) || state.districtCenters.isEmpty() || day >= state.nextRedistrictDay) {
                redistrict(state, active);
                state.nextRedistrictDay = day + REDISTRICT_INTERVAL_DAYS;
            }

            List<Voter> everyone = adults(members);
            Set<UUID> present = everyone.stream().map(Voter::id).collect(Collectors.toSet());
            int districts = state.getDistrictCount();

            // who lives in which district
            Map<Integer, List<Voter>> votersByDistrict = new HashMap<>();
            for (int d = 0; d < districts; d++) {
                votersByDistrict.put(d, new ArrayList<>());
            }
            for (Village village : members) {
                int d = state.villageDistricts.getOrDefault(village.getId(), -1);
                if (d >= 0 && votersByDistrict.containsKey(d)) {
                    votersByDistrict.get(d).addAll(adults(List.of(village)));
                }
            }

            // a representative has to LIVE in the district they represent
            state.representatives.entrySet().removeIf(entry -> {
                List<Voter> residents = votersByDistrict.get(entry.getKey());
                return residents == null || residents.stream().noneMatch(v -> v.id().equals(entry.getValue().id()));
            });
            // senators only need to live in the state
            state.districtSenators.keySet().removeIf(seat -> seat >= SENATE_SEATS);
            state.districtSenators.values().removeIf(o -> !present.contains(o.id()));
            syncSenators(state);
            if (state.governor != null && !present.contains(state.governor.id())) {
                state.governor = null;
            }

            boolean vacancy = (state.governor == null && !everyone.isEmpty())
                    || state.districtSenators.size() < Math.min(SENATE_SEATS, everyone.size());
            for (int d = 0; d < districts && !vacancy; d++) {
                vacancy = !votersByDistrict.get(d).isEmpty() && !state.representatives.containsKey(d);
            }

            if (everyone.isEmpty()) continue;
            boolean fullCycle = day >= state.nextElectionDay;
            if (!vacancy && !fullCycle) continue;
            // A vacancy is also filled at poll close; scheduled state-wide elections remain open all day.
            if (world.getTimeOfDay() % DAY < pollCloseTime(state)) continue;

            Set<UUID> taken = new HashSet<>();
            counties.values().forEach(c -> {
                if (c.executive != null) taken.add(c.executive.id());
            });

            // one representative per district, elected only by that district's residents
            for (int district = 0; district < districts; district++) {
                List<Voter> residents = votersByDistrict.get(district);
                Official current = state.representatives.get(district);
                if (!fullCycle && current != null) {
                    taken.add(current.id());
                    continue;
                }
                if (residents.isEmpty()) {
                    state.representatives.remove(district);
                    continue;
                }
                Official representative = holdElection(Office.REPRESENTATIVE, residents, current, taken);
                state.latestElectionResults.put("district-" + (district + 1), lastElectionBallotSummary);
                state.latestIndividualBallots.put("district-" + (district + 1), new ArrayList<>(lastElectionIndividualBallots));
                if (representative != null) {
                    state.representatives.put(district, representative);
                    taken.add(representative.id());
                    announceAll("politics.event.representative_elected", representative.name(),
                            Text.translatable(representative.party().getTranslationKey()), state.name, district + 1);
                } else {
                    state.representatives.remove(district);
                }
            }

            // the governor, elected by the whole state
            if (fullCycle || state.governor == null) {
                additionalElectionVotes = fullCycle ? playerBallotCounts(state, day) : Collections.emptyMap();
                Official governor = holdElection(Office.GOVERNOR, everyone, state.governor, taken);
                additionalElectionVotes = Collections.emptyMap();
                state.latestElectionResults.put("governor", lastElectionBallotSummary);
                state.latestIndividualBallots.put("governor", new ArrayList<>(lastElectionIndividualBallots));
                if (governor != null) {
                    announceState(state, "politics.event.governor_elected", governor, state.name);
                    state.governor = governor;
                }
            }
            if (state.governor != null) {
                taken.add(state.governor.id());
            }

            // two senators, elected by the whole state
            for (int seat = 0; seat < SENATE_SEATS; seat++) {
                Official incumbent = state.districtSenators.get(seat);
                if (!fullCycle && incumbent != null) {
                    taken.add(incumbent.id());
                    continue;
                }
                additionalElectionVotes = fullCycle ? playerBallotCounts(state, day) : Collections.emptyMap();
                Official senator = holdElection(Office.SENATOR, everyone, incumbent, taken);
                additionalElectionVotes = Collections.emptyMap();
                state.latestElectionResults.put("senator-" + (seat + 1), lastElectionBallotSummary);
                state.latestIndividualBallots.put("senator-" + (seat + 1), new ArrayList<>(lastElectionIndividualBallots));
                if (senator != null) {
                    state.districtSenators.put(seat, senator);
                    taken.add(senator.id());
                    announceAll("politics.event.senator_elected", senator.name(),
                            Text.translatable(senator.party().getTranslationKey()), state.name);
                } else {
                    state.districtSenators.remove(seat);
                }
            }
            syncSenators(state);

            if (fullCycle) {
                state.nextElectionDay = day + Math.max(1, Config.getInstance().politicsElectionIntervalDays);
                state.playerBallots.clear();
                state.playerBallotDay = -1L;
                announceElectionNight(state);
            }
        }
    }

    private void electLocals(Map<Integer, Village> active, long day) {
        for (Village village : active.values()) {
            VillagePolitics p = village.getPolitics();
            if (p.localOffice != Office.SUPERVISOR) {
                p.localOffice = Office.MAYOR;
            }

            List<Voter> voters = adults(List.of(village));
            Set<UUID> present = voters.stream().map(Voter::id).collect(Collectors.toSet());
            if (p.local != null && !present.contains(p.local.id())) {
                p.local = null;
                p.nextLocalElectionDay = Math.min(p.nextLocalElectionDay, day);
            }

            if (voters.isEmpty()) continue;
            boolean localElectionDue = day >= p.nextLocalElectionDay;
            if (!localElectionDue) continue;
            if (world.getTimeOfDay() % DAY < pollCloseTimeForX(village.getCenter().getX())) continue;

            Set<UUID> taken = new HashSet<>();
            PoliticalState state = states.get(p.stateId);
            if (state != null) {
                taken.addAll(officeHolders(state));
            }
            counties.values().forEach(c -> {
                if (c.executive != null) taken.add(c.executive.id());
            });

            Official elected = holdElection(p.localOffice, voters, p.local, taken);
            if (elected != null) {
                p.local = elected;
                p.nextLocalElectionDay = day + Math.max(1, Config.getInstance().politicsElectionIntervalDays);
                village.markDirty();
                announceVillage(village, "politics.event.local_elected", elected,
                        Text.translatable(p.localOffice.getTranslationKey()).getString(), village.getName());
            } else {
                p.nextLocalElectionDay = day + 1;
            }
        }
    }

    /**
     * Runs one election. Every party with at least one eligible member fields a candidate. Voters mostly back their
     * own party, with loyalty depending on conviction, and sometimes swing or favor the incumbent.
     */
    private Official holdElection(Office office, List<Voter> voters, Official incumbent, Set<UUID> excluded) {
        lastElectionBallotSummary = "No ballots counted (no eligible candidates).";
        Random random = world.random;

        // candidates, one per party
        Map<Party, Voter> candidates = new EnumMap<>(Party.class);
        for (Party party : Party.VALUES) {
            List<Voter> pool = voters.stream()
                    .filter(v -> v.politics().party() == party && !excluded.contains(v.id()))
                    .toList();
            if (pool.isEmpty()) {
                continue;
            }

            // incumbents tend to run again, otherwise pick weighted by conviction
            Optional<Voter> returning = pool.stream()
                    .filter(v -> incumbent != null && v.id().equals(incumbent.id()))
                    .findAny();
            if (returning.isPresent() && random.nextFloat() < 0.8f) {
                candidates.put(party, returning.get());
                continue;
            }

            int total = pool.stream().mapToInt(v -> v.politics().conviction() + 25).sum();
            int roll = random.nextInt(Math.max(1, total));
            for (Voter voter : pool) {
                roll -= voter.politics().conviction() + 25;
                if (roll < 0) {
                    candidates.put(party, voter);
                    break;
                }
            }
        }

        if (candidates.isEmpty()) {
            return null;
        }

        Map<Party, Integer> votes = new EnumMap<>(Party.class);
        candidates.keySet().forEach(p -> votes.put(p, 0));
        List<Party> running = new ArrayList<>(candidates.keySet());

        List<String> individualBallots = new ArrayList<>();
        for (Voter voter : voters) {
            // Not every eligible resident votes. Conviction modestly increases participation, producing a real turnout rate.
            float participation = 0.52f + 0.0035f * voter.politics().conviction();
            if (random.nextFloat() >= participation) continue;
            Party own = voter.politics().party();
            float loyalty = 0.55f + 0.44f * voter.politics().conviction() / 100.0f;
            if (own == Party.INDEPENDENT) loyalty = 0.12f;

            Party choice;
            if (candidates.containsKey(own) && random.nextFloat() < loyalty) {
                choice = own;
            } else if (incumbent != null && candidates.containsKey(incumbent.party())
                    && random.nextFloat() < (0.05f + 0.25f * getOfficialApproval(incumbent.id()) / 100.0f)) {
                choice = incumbent.party();
            } else {
                choice = running.get(random.nextInt(running.size()));
            }
            votes.merge(choice, 1, Integer::sum);
            individualBallots.add(voter.id() + "=" + choice.name());
        }

        // Human player ballots are additional valid ballots, counted only when a statewide race closes.
        additionalElectionVotes.forEach((party, count) -> {
            if (candidates.containsKey(party) && count > 0) {
                votes.merge(party, count, Integer::sum);
                for (int i = 0; i < count; i++) individualBallots.add("PLAYER=" + party.name());
            }
        });

        // Winner, ties are broken at random.
        int best = votes.values().stream().mapToInt(i -> i).max().orElse(0);
        List<Party> winners = votes.entrySet().stream().filter(e -> e.getValue() == best).map(Map.Entry::getKey).toList();
        Party winner = winners.get(random.nextInt(winners.size()));
        int countedVotes = votes.values().stream().mapToInt(i -> i).sum();
        int eligible = voters.size() + additionalElectionVotes.values().stream().mapToInt(Integer::intValue).sum();
        double turnout = eligible == 0 ? 0.0 : 100.0 * countedVotes / eligible;
        lastElectionIndividualBallots = new ArrayList<>(individualBallots);
        lastElectionBallotSummary = "D " + votes.getOrDefault(Party.DEMOCRAT, 0)
                + " / R " + votes.getOrDefault(Party.REPUBLICAN, 0)
                + " / I " + votes.getOrDefault(Party.INDEPENDENT, 0)
                + " (" + countedVotes + "/" + eligible + " ballots; " + String.format(Locale.ROOT, "%.1f", turnout) + "% turnout)";

        Voter person = candidates.get(winner);
        return new Official(person.id(), person.name(), winner, office, Math.round(100.0f * best / Math.max(1, countedVotes)));
    }

    private int getOfficialApproval(UUID id) {
        for (PoliticalState state : states.values()) {
            Integer approval = state.officialApproval.get(id.toString());
            if (approval != null) return Math.max(0, Math.min(100, approval));
        }
        return 60;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Caches and display
    // ------------------------------------------------------------------------------------------------------------

    private void refreshCaches(Map<Integer, Village> active) {
        PartyTally senate = new PartyTally();
        PartyTally house = new PartyTally();
        Map<UUID, Office> offices = new HashMap<>();

        for (PoliticalState state : states.values()) {
            state.senators.forEach(o -> {
                senate.add(o.party());
                offices.put(o.id(), Office.SENATOR);
            });
            state.representatives.values().forEach(o -> {
                house.add(o.party());
                offices.put(o.id(), Office.REPRESENTATIVE);
            });
            if (state.governor != null) {
                offices.put(state.governor.id(), Office.GOVERNOR);
            }
        }
        for (County county : counties.values()) {
            if (county.executive != null) {
                offices.put(county.executive.id(), Office.COUNTY_EXECUTIVE);
            }
        }

        // tally per state
        Map<Integer, PartyTally> populations = new HashMap<>();
        Map<Integer, Map<Integer, PartyTally>> districtPopulations = new HashMap<>();
        for (PoliticalState state : states.values()) {
            PartyTally tally = new PartyTally();
            Map<Integer, PartyTally> byDistrict = new HashMap<>();
            state.villageIds.stream().map(active::get).filter(Objects::nonNull).forEach(v -> {
                PartyTally residents = v.tallyAll();
                tally.add(residents);
                int district = state.villageDistricts.getOrDefault(v.getId(), -1);
                if (district >= 0) byDistrict.computeIfAbsent(district, ignored -> new PartyTally()).add(residents);
            });
            populations.put(state.id, tally);
            districtPopulations.put(state.id, byDistrict);
        }

        for (Village village : active.values()) {
            VillagePolitics p = village.getPolitics();
            if (p.local != null) {
                offices.put(p.local.id(), p.localOffice);
            }

            County county = counties.get(p.countyId);
            p.countyExecutive = county == null ? null : county.executive;

            PoliticalState state = states.get(p.stateId);
            if (state != null) {
                p.stateName = state.name;
                p.localOffice = state.localStyle;
                p.governor = state.governor;
                p.senators = new ArrayList<>(state.senators);
                p.district = state.villageDistricts.getOrDefault(village.getId(), -1);
                p.representative = state.representatives.get(p.district);
                p.statePopulation = populations.getOrDefault(state.id, new PartyTally());
                p.districtPopulation = districtPopulations.getOrDefault(state.id, Collections.emptyMap()).getOrDefault(p.district, new PartyTally());
                p.districtLean = state.districtLeans.getOrDefault(p.district, 0.0f);
            }
            p.senateSeats = senate;
            p.houseSeats = house;
        }

        // label loaded villagers with their office
        for (Village village : active.values()) {
            for (UUID id : village.getResidentNames().keySet()) {
                Entity entity = world.getEntity(id);
                if (entity instanceof VillagerEntityMCA villager) {
                    villager.getPolitics().setOffice(offices.getOrDefault(id, Office.NONE));
                }
            }
            village.markDirty();
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Messages
    // ------------------------------------------------------------------------------------------------------------

    private void send(ServerPlayerEntity player, String key, Object... args) {
        player.sendMessage(Text.translatable(key, args), !Config.getInstance().showNotificationsAsChat);
    }

    private void announceAll(String key, Object... args) {
        if (!Config.getInstance().politicsAnnouncements) {
            return;
        }
        world.getPlayers().forEach(p -> send(p, key, args));
    }

    private void announceVillage(Village village, String key, Official official, Object... args) {
        if (!Config.getInstance().politicsAnnouncements) {
            return;
        }
        Object[] full = new Object[args.length + 3];
        full[0] = official.name();
        full[1] = Text.translatable(official.party().getTranslationKey());
        full[2] = official.votePercent();
        System.arraycopy(args, 0, full, 3, args.length);
        world.getPlayers().stream()
                .filter(p -> PlayerSaveData.get(p).getLastSeenVillageId().orElse(-2) == village.getId())
                .forEach(p -> send(p, key, full));
    }

    private void announceState(PoliticalState state, String key, Official official, Object... args) {
        if (!Config.getInstance().politicsAnnouncements) {
            return;
        }
        Object[] full = new Object[args.length + 3];
        full[0] = official.name();
        full[1] = Text.translatable(official.party().getTranslationKey());
        full[2] = official.votePercent();
        System.arraycopy(args, 0, full, 3, args.length);
        world.getPlayers().forEach(p -> send(p, key, full));
    }

    // ------------------------------------------------------------------------------------------------------------
    // Initial party assignment
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Picks a party for a villager that does not have one yet. Neighbors influence the choice, which makes
     * regions develop a distinct lean instead of every village being a perfect coin flip.
     */
    public static Party pickParty(Random random, Optional<Village> village) {
        float d = 48.0f;
        float r = 48.0f;
        float i = 4.0f;

        if (village.isPresent()) {
            PartyTally tally = village.get().tallyAll();
            if (tally.total() > 0) {
                float weight = 120.0f / tally.total();
                d += tally.democrats * weight;
                r += tally.republicans * weight;
                i += tally.independents * weight * 0.45f;
            }
        }

        float roll = random.nextFloat() * (d + r + i);
        if (roll < d) {
            return Party.DEMOCRAT;
        } else if (roll < d + r) {
            return Party.REPUBLICAN;
        }
        return Party.INDEPENDENT;
    }
}
