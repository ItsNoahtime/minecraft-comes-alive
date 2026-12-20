package net.mca.politics;

import net.mca.Config;
import net.mca.entity.VillagerEntityMCA;
import net.mca.server.world.data.PlayerSaveData;
import net.mca.server.world.data.Village;
import net.mca.server.world.data.VillageManager;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3i;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.PersistentState;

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
    private static final int MIN_DISTRICTS = 5;
    private static final int MAX_DISTRICTS = 100;
    private static final long REDISTRICT_INTERVAL_DAYS = 28;

    private static final String[] STATE_NAMES = {
            "Aldermere", "Brightwater", "Cinderfall", "Dunmere", "Eastvale", "Frostmoor", "Greenhollow", "Highcrest",
            "Ironvale", "Juniper Reach", "Kestrel", "Longmeadow", "Mistral", "Northreach", "Oakhaven", "Pinecrest",
            "Quarry Bend", "Redstone", "Stonebridge", "Thornfield", "Umberfall", "Verdant", "Westmarch", "Yarrow"
    };

    private final Map<Integer, PoliticalState> states = new HashMap<>();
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
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        nbt.putInt("lastStateId", lastStateId);
        NbtList list = new NbtList();
        states.values().forEach(s -> list.add(s.save()));
        nbt.put("states", list);
        return nbt;
    }

    public Collection<PoliticalState> getStates() {
        return states.values();
    }

    /** Administrator-triggered election. Uses the same candidate and voter rules as scheduled elections. */
    public void runAdministratorElection() {
        VillageManager manager = VillageManager.get(world);
        Map<Integer, Village> active = new HashMap<>();
        for (Village village : manager) if (village.isVillage()) active.put(village.getId(), village);
        long day = world.getTimeOfDay() / DAY;
        for (PoliticalState state : states.values()) state.nextElectionDay = day;
        for (Village village : active.values()) village.getPolitics().nextLocalElectionDay = day;
        electStates(active, day);
        electLocals(active, day);
        refreshDistrictLeans(active);
        refreshCaches(active);
        implementStateLaws(active);
        implementLocalLaws(active);
        refreshGridPartyControl();
        markDirty();
    }


    /** Re-evaluate each painted grid cell against its elected district representative.
     * Cells whose controlling party changed since the previous election are retained as flip lines. */
    private void refreshGridPartyControl() {
        for (PoliticalState state : states.values()) {
            for (Map.Entry<String, Integer> cell : state.gridDistricts.entrySet()) {
                Official representative = state.representatives.get(cell.getValue());
                if (representative == null) representative = state.districtSenators.get(cell.getValue());
                if (representative == null) continue;
                String party = representative.party().name();
                String previous = state.gridPartyControl.put(cell.getKey(), party);
                if (previous != null && !previous.equals(party)) state.flippedGridCells.add(cell.getKey());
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

    /** Assign a fixed 16x16-block world grid cell to a district. Coordinates are chunk coordinates. */
    public boolean setGridDistrict(int stateId, int chunkX, int chunkZ, int district) {
        PoliticalState state = states.get(stateId);
        if (state == null || district < 0 || district >= MAX_DISTRICTS) return false;
        String key = chunkX + "," + chunkZ;
        Integer previous = state.gridDistricts.put(key, district);
        if (previous != null && previous != district) state.flippedGridCells.add(key);
        markDirty();
        return true;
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
        for (PoliticalState state : states.values()) {
            assignDistricts(state);
            state.nextRedistrictDay = world.getTimeOfDay() / DAY + REDISTRICT_INTERVAL_DAYS;
        }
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

    /** Periodic political news. Events are deliberately abstract and non-graphic. */
    private void processPoliticalEvents(Map<Integer, Village> active, long day) {
        for (PoliticalState state : states.values()) {
            if (state.nextPoliticalEventDay == 0) state.nextPoliticalEventDay = day + 3 + world.random.nextInt(5);
            if (day < state.nextPoliticalEventDay) continue;
            state.nextPoliticalEventDay = day + 3 + world.random.nextInt(6);
            int roll = world.random.nextInt(100);
            String event;
            if (roll < 28) {
                event = state.name + ": a public corruption allegation has become a political scandal.";
                if (state.governor != null) state.officialApproval.compute(state.governor.id().toString(), (id, a) -> Math.max(5, (a == null ? 60 : a) - 12));
                state.rallyMomentum.replaceAll((d, v) -> v - Math.signum(v) * 2.0f);
            } else if (roll < 53) {
                event = state.name + ": residents are reporting a rise in local crime; public safety is now a major issue.";
                if (state.governor != null) state.officialApproval.compute(state.governor.id().toString(), (id, a) -> Math.max(5, (a == null ? 60 : a) - 6));
            } else if (roll < 75) {
                event = state.name + ": the governor has announced a statewide public rally, drawing residents from nearby communities.";
                for (int district = 0; district < state.getDistrictCount(); district++) state.rallyMomentum.merge(district, 2.0f, Float::sum);
                if (state.governor != null) state.officialApproval.compute(state.governor.id().toString(), (id, a) -> Math.min(100, (a == null ? 60 : a) + 4));
            } else if (roll < 94) {
                event = state.name + ": a major public-works controversy is dominating local news.";
                if (state.governor != null) state.officialApproval.compute(state.governor.id().toString(), (id, a) -> Math.max(5, (a == null ? 60 : a) - 8));
            } else if (state.governor != null) {
                String name = state.governor.name();
                // Abstract off-screen political killing: no method, weapon, or depiction is represented.
                event = state.name + ": Governor " + name + " has died following a political security incident. A succession election is required.";
                state.officialApproval.remove(state.governor.id().toString());
                state.governor = null;
                state.nextElectionDay = day;
            } else {
                event = state.name + ": an attempted attack on a public official has been reported; security is increased.";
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
        if (!Config.getInstance().enablePolitics || world.getTime() % REFRESH_INTERVAL != 0) {
            return;
        }

        long day = world.getTimeOfDay() / DAY;
        Map<Integer, Village> active = new HashMap<>();
        for (Village village : villages) {
            if (village.isVillage()) {
                active.put(village.getId(), village);
            }
        }

        pruneStates(active);
        formStates(active);
        electStates(active, day);
        electLocals(active, day);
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

    private void implementStateLaws(Map<Integer, Village> active) {
        for (PoliticalState state : states.values()) {
            if (state.governor == null || state.representatives.isEmpty()) continue;
            if (state.proposedLaws.remove("Business Licensing")) state.activeLaws.add("Business Licensing");
            if (state.proposedLaws.remove("Community Safety Program")) state.activeLaws.add("Community Safety Program");
            if (state.proposedLaws.remove("Public Works Program")) state.activeLaws.add("Public Works Program");
            for (int villageId : state.villageIds) {
                Village village = active.get(villageId);
                if (village == null) continue;
                if (state.activeLaws.contains("No Municipal Tax")) village.setTaxes(0.0f);
                if (state.activeLaws.contains("Municipal Tax: 5%")) village.setTaxes(0.05f);
                village.markDirty();
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // States
    // ------------------------------------------------------------------------------------------------------------

    private void pruneStates(Map<Integer, Village> active) {
        Iterator<PoliticalState> it = states.values().iterator();
        while (it.hasNext()) {
            PoliticalState state = it.next();
            state.villageIds.removeIf(id -> !active.containsKey(id));
            state.villageDistricts.keySet().removeIf(id -> !state.villageIds.contains(id));
            if (state.villageIds.isEmpty()) {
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
        if (state.nextRedistrictDay == 0) {
            assignDistricts(state);
        }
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
     * Initial / scheduled district allocation. A state starts with at least five districts;
     * after its population passes each additional 1,000-resident threshold, another district is added.
     * District assignment is deterministic so it does not reshuffle on every politics refresh.
     */
    private void assignDistricts(PoliticalState state) {
        List<Integer> ids = new ArrayList<>(state.villageIds);
        Collections.sort(ids);
        int population = 0;
        VillageManager manager = VillageManager.get(world);
        for (int id : ids) {
            population += manager.getOrEmpty(id).map(Village::getPopulation).orElse(0);
        }
        int districtCount = Math.max(MIN_DISTRICTS, (population + 999) / 1000);
        districtCount = Math.min(MAX_DISTRICTS, districtCount);
        state.villageDistricts.clear();
        for (int i = 0; i < ids.size(); i++) {
            state.villageDistricts.put(ids.get(i), i % districtCount);
        }
        if (state.nextRedistrictDay == 0) {
            state.nextRedistrictDay = world.getTimeOfDay() / DAY + REDISTRICT_INTERVAL_DAYS;
        }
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

    private void electStates(Map<Integer, Village> active, long day) {
        for (PoliticalState state : states.values()) {
            List<Village> members = state.villageIds.stream().map(active::get).filter(Objects::nonNull).toList();
            List<Voter> everyone = adults(members);

            // drop officials who no longer live in the state
            Set<UUID> present = everyone.stream().map(Voter::id).collect(Collectors.toSet());
            boolean vacancy = false;
            if (state.governor != null && !present.contains(state.governor.id())) {
                state.governor = null;
            }
            state.senators.removeIf(o -> !present.contains(o.id()));
            state.districtSenators.values().removeIf(o -> !present.contains(o.id()));
            state.representatives.values().removeIf(o -> !present.contains(o.id()));

            int districts = state.getDistrictCount();
            vacancy |= state.governor == null || state.districtSenators.size() < districts || state.representatives.size() < districts;

            if (everyone.isEmpty() || (!vacancy && day < state.nextElectionDay)) {
                continue;
            }
            boolean fullCycle = day >= state.nextElectionDay;

            if (day >= state.nextRedistrictDay) {
                assignDistricts(state);
                state.nextRedistrictDay = day + REDISTRICT_INTERVAL_DAYS;
            }
            districts = state.getDistrictCount();
            final int activeDistrictCount = districts;
            state.representatives.keySet().removeIf(d -> d >= activeDistrictCount);
            state.districtSenators.keySet().removeIf(d -> d >= activeDistrictCount);

            Set<UUID> taken = new HashSet<>();

            // governor
            if (fullCycle || state.governor == null) {
                Official governor = holdElection(Office.GOVERNOR, everyone, state.governor, taken);
                if (governor != null) {
                    announceState(state, "politics.event.governor_elected", governor, state.name);
                    state.governor = governor;
                }
            }
            if (state.governor != null) {
                taken.add(state.governor.id());
            }

            // One state senator per congressional district. Each seat is elected by that district's voters.
            state.districtSenators.keySet().removeIf(d -> d >= activeDistrictCount);
            for (int district = 0; district < districts; district++) {
                final int d = district;
                List<Village> inDistrict = members.stream()
                        .filter(v -> state.villageDistricts.getOrDefault(v.getId(), -1) == d)
                        .toList();
                List<Voter> districtVoters = adults(inDistrict);
                Official incumbent = state.districtSenators.get(d);
                if (!fullCycle && incumbent != null && present.contains(incumbent.id())) {
                    taken.add(incumbent.id());
                    continue;
                }
                Official senator = holdElection(Office.SENATOR, districtVoters, incumbent, taken);
                if (senator != null) {
                    state.districtSenators.put(d, senator);
                    taken.add(senator.id());
                    announceAll("politics.event.senator_elected", senator.name(),
                            Text.translatable(senator.party().getTranslationKey()), state.name);
                } else {
                    state.districtSenators.remove(d);
                }
            }
            state.senators.clear();
            state.districtSenators.entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> state.senators.add(entry.getValue()));

            // one representative per district, elected by that district's villages
            for (int district = 0; district < districts; district++) {
                final int d = district;
                Official current = state.representatives.get(d);
                if (!fullCycle && current != null) {
                    taken.add(current.id());
                    continue;
                }
                List<Village> inDistrict = members.stream()
                        .filter(v -> state.villageDistricts.getOrDefault(v.getId(), -1) == d)
                        .toList();
                Official rep = holdElection(Office.REPRESENTATIVE, adults(inDistrict), current, taken);
                if (rep != null) {
                    state.representatives.put(d, rep);
                    taken.add(rep.id());
                    announceAll("politics.event.representative_elected", rep.name(),
                            Text.translatable(rep.party().getTranslationKey()), state.name, d + 1);
                } else {
                    state.representatives.remove(d);
                }
            }

            if (fullCycle) {
                state.nextElectionDay = day + Math.max(1, Config.getInstance().politicsElectionIntervalDays);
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
            }

            if (voters.isEmpty() || (p.local != null && day < p.nextLocalElectionDay)) {
                continue;
            }

            Set<UUID> taken = new HashSet<>();
            PoliticalState state = states.get(p.stateId);
            if (state != null) {
                taken.addAll(officeHolders(state));
            }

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

        for (Voter voter : voters) {
            Party own = voter.politics().party();
            float loyalty = 0.55f + 0.44f * voter.politics().conviction() / 100.0f;
            if (own == Party.INDEPENDENT) {
                loyalty = 0.12f;
            }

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
        }

        // winner, ties are broken at random
        int best = votes.values().stream().mapToInt(i -> i).max().orElse(0);
        List<Party> winners = votes.entrySet().stream().filter(e -> e.getValue() == best).map(Map.Entry::getKey).toList();
        Party winner = winners.get(random.nextInt(winners.size()));
        int totalVotes = Math.max(1, votes.values().stream().mapToInt(i -> i).sum());

        Voter person = candidates.get(winner);
        return new Official(person.id(), person.name(), winner, office, Math.round(100.0f * best / totalVotes));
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
