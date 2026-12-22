package net.mca.server.world.settlement;

import net.mca.MCA;
import net.mca.entity.VillagerFactory;
import net.mca.server.world.data.Building;
import net.mca.server.world.data.VillageManager;
import net.minecraft.block.*;
import net.minecraft.entity.SpawnReason;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.Heightmap;

import java.util.*;

/**
 * Lays out towns and cities on real terrain: roads follow the hills (never more than one block per step),
 * every building gets its own level foundation, water under roads is bridged and unsuitable lots are skipped.
 * Placement is spread over several ticks.
 */
public final class SettlementGenerator {
    private static final int STREET_SPACING = 52;
    private static final int MAX_LOT_SLOPE = 8;
    private static final int MAX_ROAD_CUT = 12;
    private static final int FLAGS = Block.NOTIFY_LISTENERS | Block.FORCE_STATE;
    private static final Map<ServerWorld, Deque<Runnable>> JOBS = new WeakHashMap<>();

    private SettlementGenerator() {}

    record Lot(SettlementBlueprints.Design design, int x0, int z0, boolean mirrored, int floorY, int setback, boolean yard, boolean abandoned) {
        BlockPos toWorld(SettlementBlueprints.Cell c) {
            int z = mirrored ? z0 + design.depth - 1 - c.z() : z0 + c.z();
            return new BlockPos(x0 + c.x(), floorY + c.y(), z);
        }
    }

    private record Road(int x, int z, int y, boolean bridge, boolean alongX, boolean lane, boolean lamp) {}

    /** lane = half the carriageway (2 gives five slabs, 1 gives three); walk = sidewalk width. */
    private record Profile(int lane, int walk) {
        int half() { return lane + walk; }
    }

    private static Profile avenueProfile(boolean city) {
        return city ? new Profile(2, 3) : new Profile(2, 2);
    }

    /** Main streets alternate with narrower side streets. */
    private static Profile streetProfile(boolean city, int index) {
        if (index % 2 == 0) return city ? new Profile(2, 2) : new Profile(2, 1);
        return new Profile(1, 1);
    }

    private record Plan(List<Lot> lots, Map<Long, Road> roads, boolean city) {}

    public static void tick(ServerWorld world) {
        Deque<Runnable> queue = JOBS.get(world);
        if (queue != null && !queue.isEmpty()) queue.poll().run();
    }

    public static boolean isBusy(ServerWorld world) {
        Deque<Runnable> queue = JOBS.get(world);
        return queue != null && !queue.isEmpty();
    }

    /** Approximate footprint {width, depth}, used to put a commanded settlement in front of the player. */
    public static int[] footprint(boolean city) {
        GridCity.Layout layout = city ? GridCity.CITY : GridCity.TOWN;
        return new int[]{layout.width(), layout.depth()};
    }

    /**
     * @param corner north-west corner of the settlement
     * @return the number of buildings that will be built, or 0 if the terrain cannot take a settlement
     */
    public static int generate(ServerWorld world, BlockPos corner, boolean city) {
        Random random = new Random(world.getSeed() ^ corner.asLong());
        List<String> list = city ? cityList(random) : townList(random);
        int blight = city || random.nextBoolean() ? 1 : 0; // 1: the far street is run down
        return GridCity.settlement(world, corner, list, city ? GridCity.CITY : GridCity.TOWN, false, blight, city ? 8 : 4);
    }

    /** Skyscraper district on a flat grid. Returns the number of towers, or 0 if the ground cannot be used. */
    public static int generateMegatropolis(ServerWorld world, BlockPos corner) {
        return GridCity.megatropolis(world, corner);
    }

    public static boolean neonSigns() {
        return Districts.neonAvailable();
    }

    static Deque<Runnable> queue(ServerWorld world) {
        return JOBS.computeIfAbsent(world, w -> new ArrayDeque<>());
    }

    /** A residential neighbourhood: houses with yards and driveways, plus a school and corner shops. */
    public static int generateSuburb(ServerWorld world, BlockPos corner) {
        Random random = new Random(world.getSeed() ^ corner.asLong());
        List<String> list = new ArrayList<>();
        for (int i = 0; i < 22; i++) list.add(i % 4 == 3 ? "big_house" : "house");
        list.addAll(List.of("school", "bakery", "commercial_space", "chapel", "parking_lot"));
        Collections.shuffle(list, random);
        return GridCity.settlement(world, corner, list, GridCity.SUBURB, true, 0, 6);
    }

    /** A wholly run-down neighbourhood. */
    public static int generateRundown(ServerWorld world, BlockPos corner) {
        Random random = new Random(world.getSeed() ^ corner.asLong());
        List<String> list = new ArrayList<>();
        for (String type : new String[]{"house", "commercial_space", "house", "warehouse", "apartment", "factory"}) {
            list.add(type);
            list.add("house");
        }
        Collections.shuffle(list, random);
        return GridCity.settlement(world, corner, list, GridCity.RUNDOWN, false, 2, 4);
    }

    /** Adds a short street with the given buildings; used when an existing village grows. */
    public static boolean expand(ServerWorld world, BlockPos corner, String... types) {
        return start(world, corner, new ArrayList<>(List.of(types)), false, false, 0, 45, 1, types.length) == types.length;
    }

    /** Places one catalogue building with its floor at the given height and registers it. */
    public static void placeSingle(ServerWorld world, String type, BlockPos northWestFloor) {
        Lot lot = new Lot(SettlementBlueprints.create(type), northWestFloor.getX(), northWestFloor.getZ(), false, northWestFloor.getY(), 0, false, false);
        build(world, lot);
        // Queued, not scanned immediately: this can be called while the village list is being iterated.
        lot.design.sources.forEach(source -> VillageManager.get(world).reportBuilding(lot.toWorld(source)));
    }

    private static List<String> townList(Random random) {
        List<String> list = new ArrayList<>(List.of("town_center", "town_hall", "house", "bakery", "house", "blacksmith",
                "inn", "house", "chapel", "commercial_space", "house",
                "gas_station", "fast_food", "parking_lot", "shopping_center"));
        List<String> extras = new ArrayList<>(SettlementBlueprints.types());
        extras.removeAll(list);
        extras.remove("state_capitol");
        Collections.shuffle(extras, random);
        list.addAll(extras.subList(0, 5));
        list.addAll(List.of("house", "commercial_space", "music_store", "house", "pizzeria", "butcher"));
        Collections.shuffle(list.subList(3, list.size()), random);
        return withParking(list);
    }

    private static List<String> cityList(Random random) {
        List<String> list = new ArrayList<>(SettlementBlueprints.types());
        list.removeAll(List.of("town_center", "state_capitol", "town_hall"));
        list.addAll(List.of("house", "house", "house", "house", "house", "house", "big_house", "big_house", "office_space", "office_space",
                "apartment", "apartment", "apartment", "gas_station", "fast_food", "fast_food",
                "shopping_center", "parking_lot", "parking_lot", "parking_lot"));
        Collections.shuffle(list, random);
        list.addAll(0, List.of("town_center", "state_capitol", "town_hall"));
        return withParking(list);
    }

    /** Puts a parking lot after every few buildings so they line the roads. */
    private static List<String> withParking(List<String> list) {
        for (int i = 5; i < list.size(); i += 6) list.add(i, "parking_lot");
        return list;
    }

    private static int start(ServerWorld world, BlockPos corner, List<String> types, boolean city, boolean suburb, int blight, int length, int streets, int minimum) {
        Plan plan = plan(world, corner, types, city, suburb, blight, length, streets);
        if (plan == null || plan.lots.size() < minimum) return 0;

        Deque<Runnable> queue = JOBS.computeIfAbsent(world, w -> new ArrayDeque<>());
        List<Road> roads = new ArrayList<>(plan.roads.values());
        for (int i = 0; i < roads.size(); i += 160) {
            List<Road> batch = roads.subList(i, Math.min(roads.size(), i + 160));
            queue.add(() -> batch.forEach(road -> pave(world, plan, road)));
        }
        for (Lot lot : plan.lots) queue.add(() -> build(world, lot));
        // Outdoor "grouped" places are registered last: their merge radius would otherwise swallow neighbours.
        plan.lots.stream()
                .sorted(Comparator.comparing((Lot l) -> l.design.outdoor))
                .forEach(lot -> queue.add(() -> register(world, lot)));
        for (Lot lot : plan.lots) queue.add(() -> populate(world, lot));
        return plan.lots.size();
    }

    // ---------------------------------------------------------------- planning

    private static Plan plan(ServerWorld world, BlockPos corner, List<String> types, boolean city, boolean suburb, int blight, int length, int streets) {
        Random random = new Random(world.getSeed() ^ corner.asLong() ^ 0x5EEDL);
        int extra = length > 60 ? 60 : 0; // the avenue carries on past the last street
        int ax = corner.getX();
        int firstZ = corner.getZ() + STREET_SPACING / 2;
        Profile avenueShape = avenueProfile(city);
        int ah = avenueShape.half();
        Map<Long, Road> roads = new LinkedHashMap<>();
        Deque<String> waiting = new ArrayDeque<>(types);
        List<Lot> lots = new ArrayList<>();

        // North-south avenue that joins every street
        int firstHalf = streetProfile(city, 0).half();
        int zStart = firstZ - firstHalf;
        int zEnd = firstZ + (streets - 1) * STREET_SPACING + ah + extra;
        int[] avenueRaw = new int[zEnd - zStart + 1];
        boolean[] avenueWater = new boolean[avenueRaw.length];
        int usable = 0;
        for (int i = 0; i < avenueRaw.length; i++, usable++) {
            boolean blocked = false;
            for (int dx = -ah; dx <= ah; dx++) {
                Ground g = ground(world, ax + dx, zStart + i);
                if (g.built) { blocked = true; break; }
                if (dx == 0) { avenueRaw[i] = g.y; avenueWater[i] = g.water; }
                avenueWater[i] |= g.water;
                if (g.water) avenueRaw[i] = Math.max(avenueRaw[i], g.y + 1);
            }
            if (blocked) break;
        }
        if (usable <= ah * 2) return null;
        int[] avenue = smooth(Arrays.copyOf(avenueRaw, usable));

        int lastStreetZ = zStart;
        for (int s = 0; s < streets && !waiting.isEmpty(); s++) {
            int sz = firstZ + s * STREET_SPACING;
            Profile shape = suburb ? (s == 0 ? new Profile(2, 2) : new Profile(1, 1)) : streetProfile(city, s);
            int half = shape.half();
            if (sz + half - zStart >= avenue.length) break;
            int anchor = avenue[sz - zStart];
            int x0 = ax + ah + 1;

            int[] raw = new int[length];
            boolean[] water = new boolean[length];
            int end = 0;
            for (; end < length; end++) {
                boolean blocked = false;
                raw[end] = Integer.MIN_VALUE;
                for (int dz = -half; dz <= half; dz++) {
                    Ground g = ground(world, x0 + end, sz + dz);
                    if (g.built) { blocked = true; break; }
                    water[end] |= g.water;
                    int y = g.water ? g.y + 1 : g.y;
                    if (dz == 0 || g.water) raw[end] = Math.max(raw[end], y);
                }
                if (blocked) break;
            }
            if (end < 10) continue;
            int[] height = smooth(Arrays.copyOf(raw, end));
            for (int i = 0; i < end; i++) {
                height[i] = Math.max(anchor - (i + 1), Math.min(anchor + (i + 1), height[i]));
                // Stop the street at cliffs instead of digging a canyon through them.
                if (Math.abs(height[i] - raw[i]) > MAX_ROAD_CUT && !water[i]) { end = i; break; }
            }
            int furthest = 0;
            for (int side = 0; side < 2 && !waiting.isEmpty(); side++) {
                boolean south = side == 1;
                int cursor = 2;
                while (!waiting.isEmpty()) {
                    SettlementBlueprints.Design design = SettlementBlueprints.create(waiting.peek());
                    boolean home = suburb && design.type.endsWith("house");
                    int side5 = home ? 5 : 0; // room for the driveway
                    if (cursor + design.width + side5 >= end) break;
                    int setback = design.outdoor ? 0 : home ? 3 + random.nextInt(2) : random.nextInt(5);
                    int lx = x0 + cursor;
                    int lz = south ? sz + half + 2 + setback : sz - half - 1 - design.depth - setback;
                    int floor = height[cursor + design.width / 2];
                    if (lotFits(world, lx, south ? lz - setback : lz, design.width + side5, design.depth + setback, floor)) {
                        boolean rundown = blight == 2 || blight == 1 && s == streets - 1
                                && !design.type.equals("town_hall") && !design.type.equals("state_capitol");
                        lots.add(new Lot(design, lx, lz, south, floor, setback, home, rundown));
                        waiting.poll();
                        furthest = Math.max(furthest, cursor + design.width + 1);
                        cursor += design.width + side5 + 3 + random.nextInt(6);
                    } else {
                        cursor += 3; // slide along to find flatter or drier ground
                    }
                }
            }
            if (furthest == 0) continue;
            for (int i = 0; i < end; i++)
                for (int dz = -half; dz <= half; dz++)
                    addRoad(roads, road(x0 + i, sz + dz, height[i], water[i], true, shape, dz, i));
            lastStreetZ = sz + half;
        }
        lastStreetZ += extra;

        for (int i = 0; zStart + i <= lastStreetZ && i < avenue.length; i++)
            for (int dx = -ah; dx <= ah; dx++)
                addRoad(roads, road(ax + dx, zStart + i, avenue[i], avenueWater[i], false, avenueShape, dx, i));
        return new Plan(lots, roads, city);
    }

    private static Road road(int x, int z, int y, boolean bridge, boolean alongX, Profile shape, int offset, int along) {
        boolean lane = Math.abs(offset) <= shape.lane;
        // Street lamps stand by the kerb on sidewalks wide enough to walk past them.
        boolean lamp = shape.walk >= 2 && Math.abs(offset) == shape.lane + 1 && along % 10 == 5;
        return new Road(x, z, y, bridge, alongX, lane, lamp);
    }

    /** Where roads cross, the carriageway always wins over a sidewalk. */
    private static void addRoad(Map<Long, Road> roads, Road road) {
        roads.merge(BlockPos.asLong(road.x, 0, road.z), road, (old, next) -> old.lane && !next.lane ? old : next);
    }

    /** Balances cut and fill while guaranteeing neighbouring values differ by at most one. */
    private static int[] smooth(int[] raw) {
        int n = raw.length;
        int[] low = raw.clone(), high = raw.clone();
        for (int i = 1; i < n; i++) { low[i] = Math.min(low[i], low[i - 1] + 1); high[i] = Math.max(high[i], high[i - 1] - 1); }
        for (int i = n - 2; i >= 0; i--) { low[i] = Math.min(low[i], low[i + 1] + 1); high[i] = Math.max(high[i], high[i + 1] - 1); }
        int[] result = new int[n];
        for (int i = 0; i < n; i++) result[i] = Math.floorDiv(low[i] + high[i], 2);
        return result;
    }

    static boolean lotFits(ServerWorld world, int x0, int z0, int width, int depth, int floor) {
        if (floor + 30 >= world.getTopY() || floor - 2 <= world.getBottomY()) return false;
        for (int x = x0 - 1; x <= x0 + width; x++) for (int z = z0 - 1; z <= z0 + depth; z++) {
            Ground g = ground(world, x, z);
            if (g.built || g.water || Math.abs(g.y - floor) > MAX_LOT_SLOPE) return false;
        }
        return true;
    }

    record Ground(int y, boolean water, boolean built) {}

    /** Finds the real ground of a column, looking through trees and plants. Loads the chunk if necessary. */
    static Ground ground(ServerWorld world, int x, int z) {
        world.getChunk(x >> 4, z >> 4);
        int top = world.getTopY(Heightmap.Type.WORLD_SURFACE, x, z) - 1;
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int y = top; y > world.getBottomY(); y--) {
            BlockState state = world.getBlockState(pos.set(x, y, z));
            if (state.getFluidState().isIn(FluidTags.WATER)) return new Ground(y, true, false);
            if (!state.getFluidState().isEmpty()) return new Ground(y, false, true); // never build on lava
            if (state.isAir() || state.isReplaceable() || isVegetation(state)) continue;
            return new Ground(y, false, !isTerrain(state));
        }
        return new Ground(world.getBottomY(), false, true);
    }

    private static boolean isVegetation(BlockState s) {
        return s.isIn(BlockTags.LOGS) || s.isIn(BlockTags.LEAVES) || s.isIn(BlockTags.FLOWERS) || s.isIn(BlockTags.SAPLINGS)
                || s.isOf(Blocks.SUGAR_CANE) || s.isOf(Blocks.CACTUS) || s.isOf(Blocks.BAMBOO) || s.isOf(Blocks.PUMPKIN)
                || s.isOf(Blocks.MELON) || s.isOf(Blocks.BROWN_MUSHROOM) || s.isOf(Blocks.RED_MUSHROOM)
                || s.isOf(Blocks.BROWN_MUSHROOM_BLOCK) || s.isOf(Blocks.RED_MUSHROOM_BLOCK) || s.isOf(Blocks.MUSHROOM_STEM)
                || s.isOf(Blocks.SWEET_BERRY_BUSH) || s.isOf(Blocks.BEE_NEST) || s.isOf(Blocks.MOSS_CARPET);
    }

    /** Only natural ground may be reshaped, so existing player builds are left alone. */
    private static boolean isTerrain(BlockState s) {
        return s.isIn(BlockTags.DIRT) || s.isIn(BlockTags.SAND) || s.isIn(BlockTags.BASE_STONE_OVERWORLD)
                || s.isIn(BlockTags.COAL_ORES) || s.isIn(BlockTags.IRON_ORES) || s.isIn(BlockTags.COPPER_ORES)
                || s.isOf(Blocks.GRAVEL) || s.isOf(Blocks.CLAY) || s.isOf(Blocks.SANDSTONE) || s.isOf(Blocks.RED_SANDSTONE)
                || s.isOf(Blocks.SNOW_BLOCK) || s.isOf(Blocks.SNOW) || s.isOf(Blocks.ICE) || s.isOf(Blocks.PACKED_ICE)
                || s.isOf(Blocks.CALCITE);
    }

    private static boolean isSoft(BlockState s) {
        return s.isAir() || s.isReplaceable() || isVegetation(s) || !s.getFluidState().isEmpty();
    }

    // ---------------------------------------------------------------- placement

    static void set(ServerWorld world, BlockPos pos, BlockState state) {
        world.setBlockState(pos, state, FLAGS);
    }

    static void clearAbove(ServerWorld world, int x, int z, int floor, int minimumHeight) {
        int top = Math.max(world.getTopY(Heightmap.Type.WORLD_SURFACE, x, z), floor + minimumHeight);
        for (int y = Math.min(top, world.getTopY() - 1); y > floor; y--) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!world.getBlockState(pos).isAir()) set(world, pos, Blocks.AIR.getDefaultState());
        }
    }

    static void fillBelow(ServerWorld world, int x, int z, int floor, BlockState filling) {
        for (int y = floor - 1; y > Math.max(world.getBottomY(), floor - 24); y--) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!isSoft(world.getBlockState(pos))) break;
            set(world, pos, filling);
        }
    }

    private static void pave(ServerWorld world, Plan plan, Road road) {
        clearAbove(world, road.x, road.z, road.y, 6);
        BlockPos pos = new BlockPos(road.x, road.y, road.z);
        boolean climbs = false;
        for (Direction d : Direction.Type.HORIZONTAL) {
            Road next = plan.roads.get(BlockPos.asLong(road.x + d.getOffsetX(), 0, road.z + d.getOffsetZ()));
            if (next != null && next.y == road.y + 1) { climbs = true; break; }
        }
        if (road.lane) {
            // Stone slab carriageway, half a block below the kerb; doubled where it climbs.
            BlockState slab = Blocks.STONE_SLAB.getDefaultState();
            set(world, pos, climbs ? with(slab, slab.getBlock().getStateManager().getProperty("type"), "double") : slab);
        } else {
            set(world, pos, Blocks.SMOOTH_STONE.getDefaultState());
            if (climbs) set(world, pos.up(), Blocks.SMOOTH_STONE_SLAB.getDefaultState());
        }
        if (!road.bridge) {
            fillBelow(world, road.x, road.z, road.y, Blocks.STONE.getDefaultState());
        } else if ((road.alongX ? road.x : road.z) % 4 == 0) {
            fillBelow(world, road.x, road.z, road.y, Blocks.STONE_BRICKS.getDefaultState());
        }
        if (road.lamp && !climbs) {
            for (int i = 1; i <= 3; i++) set(world, pos.up(i), Blocks.IRON_BARS.getDefaultState());
            set(world, pos.up(4), Blocks.LANTERN.getDefaultState());
        }
    }

    static void build(ServerWorld world, Lot lot) {
        prepare(world, lot);
        placeCells(world, lot, 0, Integer.MAX_VALUE);
        finish(world, lot);
    }

    /** Clears and levels the site. */
    static void prepare(ServerWorld world, Lot lot) {
        SettlementBlueprints.Design design = lot.design;
        for (int x = lot.x0 - 1; x <= lot.x0 + design.width; x++) {
            for (int z = lot.z0 - 1; z <= lot.z0 + design.depth; z++) {
                boolean margin = x < lot.x0 || x >= lot.x0 + design.width || z < lot.z0 || z >= lot.z0 + design.depth;
                clearAbove(world, x, z, lot.floorY, design.height + 1);
                if (margin) {
                    boolean front = lot.mirrored ? z < lot.z0 : z >= lot.z0 + design.depth;
                    set(world, new BlockPos(x, lot.floorY, z), (front ? Blocks.SMOOTH_STONE : Blocks.GRASS_BLOCK).getDefaultState());
                }
                fillBelow(world, x, z, lot.floorY, (margin ? Blocks.DIRT : Blocks.STONE).getDefaultState());
            }
        }
        frontYard(world, lot);
    }

    private static List<Map.Entry<SettlementBlueprints.Cell, String>> ordered(SettlementBlueprints.Design design) {
        // Bottom-up, so supports exist before the things that stand on them.
        List<Map.Entry<SettlementBlueprints.Cell, String>> cells = new ArrayList<>(design.blocks.entrySet());
        cells.sort(Comparator.comparingInt(e -> e.getKey().y()));
        return cells;
    }

    /** Places up to count blocks starting at from, and returns the new position in the list. */
    static int placeCells(ServerWorld world, Lot lot, int from, int count) {
        List<Map.Entry<SettlementBlueprints.Cell, String>> cells = ordered(lot.design);
        int to = (int) Math.min(cells.size(), (long) from + count);
        Random random = new Random(lot.x0 * 341873128712L ^ lot.z0);
        for (int i = from; i < to; i++) {
            String spec = cells.get(i).getValue();
            if (lot.abandoned) spec = blight(spec, cells.get(i).getKey(), random);
            set(world, lot.toWorld(cells.get(i).getKey()), parse(spec, lot.mirrored));
        }
        return to;
    }

    /** Connects panes, bars, fences and stair corners. */
    static void finish(ServerWorld world, Lot lot) {
        for (Map.Entry<SettlementBlueprints.Cell, String> e : ordered(lot.design)) {
            BlockPos pos = lot.toWorld(e.getKey());
            BlockState state = world.getBlockState(pos);
            Block block = state.getBlock();
            if (block instanceof PaneBlock || block instanceof FenceBlock || block instanceof StairsBlock || block instanceof WallBlock) {
                BlockState connected = Block.postProcessState(state, world, pos);
                if (connected != state && !connected.isAir()) set(world, pos, connected);
            }
        }
        if (lot.abandoned) overgrow(world, lot);
    }

    /** Broken and boarded windows, stained walls, graffiti, holes in the roof and no usable furniture. */
    private static String blight(String spec, SettlementBlueprints.Cell c, Random random) {
        double r = random.nextDouble();
        if (spec.contains("_door") && !spec.contains("trapdoor")) return "minecraft:air";
        if (spec.contains("_bed") || spec.contains("lantern")) return r < 0.3 ? "minecraft:cobweb" : "minecraft:air";
        if (spec.contains("glass")) return r < 0.45 ? "minecraft:air" : r < 0.75 ? "minecraft:spruce_planks" : spec;
        if (spec.contains("potted") || spec.contains("carpet") || spec.contains("candle")) return "minecraft:air";
        if (c.y() >= 4 && r < 0.07) return "minecraft:air";
        boolean wall = spec.endsWith("concrete") || spec.endsWith(":bricks");
        if (wall && c.y() >= 1) {
            if (c.y() <= 2 && r < 0.06) return "minecraft:" + new String[]{"magenta", "lime", "cyan", "orange"}[random.nextInt(4)] + "_concrete";
            if (r < 0.16) return "minecraft:mossy_stone_bricks";
            if (r < 0.26) return "minecraft:cracked_stone_bricks";
            if (r < 0.32) return "minecraft:brown_terracotta";
        }
        return spec;
    }

    /** Weeds and rubbish around a run-down building. */
    private static void overgrow(ServerWorld world, Lot lot) {
        Random random = new Random(lot.x0 * 31L + lot.z0);
        for (int k = 1; k <= lot.setback + 1; k++) {
            for (int dx = -1; dx <= lot.design.width; dx++) {
                if (dx == Math.max(0, lot.design.doorX)) continue;
                BlockPos ground = front(lot, dx, k);
                if (!world.getBlockState(ground.up()).isAir()) continue;
                double r = random.nextDouble();
                set(world, ground, (r < 0.6 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK).getDefaultState());
                if (r < 0.2) set(world, ground.up(), Blocks.DEAD_BUSH.getDefaultState());
                else if (r > 0.75) set(world, ground.up(), Blocks.GRASS.getDefaultState());
                else if (r > 0.71) set(world, ground.up(), (r > 0.73 ? Blocks.CAULDRON : Blocks.COMPOSTER).getDefaultState());
            }
        }
    }

    /** Ground between the building and the sidewalk; suburban homes also get a driveway, car, mailbox and tree. */
    private static void frontYard(ServerWorld world, Lot lot) {
        SettlementBlueprints.Design design = lot.design;
        int width = design.width + (lot.yard ? 5 : 0);
        int door = design.doorX >= 0 ? design.doorX : design.width / 2;
        for (int k = 1; k <= lot.setback + 1; k++) {
            for (int dx = -1; dx <= width; dx++) {
                boolean drive = lot.yard && dx >= design.width + 1 && dx <= design.width + 3;
                BlockPos pos = front(lot, dx, k);
                if (k > 1) clearAbove(world, pos.getX(), pos.getZ(), lot.floorY, 6);
                Block ground = drive ? Blocks.GRAY_CONCRETE : dx == door ? Blocks.SMOOTH_STONE : Blocks.GRASS_BLOCK;
                set(world, pos, ground.getDefaultState());
                fillBelow(world, pos.getX(), pos.getZ(), lot.floorY, Blocks.DIRT.getDefaultState());
            }
        }
        if (!lot.yard) return;
        // The driveway runs on past the front wall, beside the house.
        for (int k = 0; k >= -4; k--) for (int dx = design.width + 1; dx <= design.width + 3; dx++) {
            BlockPos pos = front(lot, dx, k);
            clearAbove(world, pos.getX(), pos.getZ(), lot.floorY, 6);
            set(world, pos, Blocks.GRAY_CONCRETE.getDefaultState());
            fillBelow(world, pos.getX(), pos.getZ(), lot.floorY, Blocks.DIRT.getDefaultState());
        }
        Block[] paints = {Blocks.RED_CONCRETE, Blocks.BLUE_CONCRETE, Blocks.WHITE_CONCRETE, Blocks.BLACK_CONCRETE, Blocks.LIME_CONCRETE};
        Block paint = paints[Math.floorMod(lot.x0 * 31 + lot.z0, paints.length)];
        for (int k = -3; k <= -1; k++) for (int dx = design.width + 1; dx <= design.width + 2; dx++) {
            set(world, front(lot, dx, k).up(), (k == -2 ? paint : Blocks.BLACK_CONCRETE).getDefaultState());
        }
        for (int dx = design.width + 1; dx <= design.width + 2; dx++) {
            set(world, front(lot, dx, -2).up(2), Blocks.LIGHT_BLUE_STAINED_GLASS.getDefaultState());
        }
        // Front fence with gaps for the path and driveway, mailbox and a garden tree.
        for (int dx = -1; dx < design.width; dx++) {
            if (Math.abs(dx - door) > 1) set(world, front(lot, dx, lot.setback + 1).up(), Blocks.OAK_FENCE.getDefaultState());
        }
        BlockPos mailbox = front(lot, door + 2, lot.setback + 1);
        set(world, mailbox.up(2), Blocks.RED_CONCRETE.getDefaultState());
        BlockPos tree = front(lot, 0, 2);
        BlockState leaves = Blocks.OAK_LEAVES.getDefaultState();
        leaves = with(leaves, leaves.getBlock().getStateManager().getProperty("persistent"), "true");
        for (int y = 4; y <= 5; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) set(world, tree.add(x, y, z), leaves);
        for (int y = 1; y <= 4; y++) set(world, tree.up(y), Blocks.OAK_LOG.getDefaultState());
    }

    /** The column k blocks in front of a lot's front wall (negative values run back alongside it). */
    private static BlockPos front(Lot lot, int dx, int k) {
        int z = lot.mirrored ? lot.z0 - k : lot.z0 + lot.design.depth - 1 + k;
        return new BlockPos(lot.x0 + dx, lot.floorY, z);
    }

    private static BlockState parse(String spec, boolean mirrored) {
        int bracket = spec.indexOf('[');
        String id = bracket < 0 ? spec : spec.substring(0, bracket);
        BlockState state = Registries.BLOCK.get(new Identifier(id)).getDefaultState();
        if (bracket < 0) return state;
        for (String pair : spec.substring(bracket + 1, spec.length() - 1).split(",")) {
            String[] kv = pair.split("=");
            String value = kv[1];
            if (mirrored) {
                if (kv[0].equals("facing") && value.equals("north")) value = "south";
                else if (kv[0].equals("facing") && value.equals("south")) value = "north";
                else if (kv[0].equals("rotation") && value.equals("0")) value = "8";
            }
            Property<?> property = state.getBlock().getStateManager().getProperty(kv[0]);
            if (property != null) state = with(state, property, value);
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, String value) {
        return property.parse(value).map(v -> state.with(property, v)).orElse(state);
    }

    static void register(ServerWorld world, Lot lot) {
        if (lot.abandoned) {
            CrewManager.get(world).addAbandoned(lot);
            return;
        }
        VillageManager manager = VillageManager.get(world);
        for (SettlementBlueprints.Cell source : lot.design.sources) {
            Building.validationResult result = manager.processBuilding(lot.toWorld(source), false, true);
            if (result != Building.validationResult.SUCCESS) {
                MCA.LOGGER.warn("Generated {} at {} was not registered: {}", lot.design.type, lot.toWorld(source), result);
            }
        }
    }

    static void populate(ServerWorld world, Lot lot) {
        if (lot.abandoned) return;
        int count = switch (lot.design.type) {
            case "big_house", "apartment" -> 4;
            case "house", "inn", "town_center" -> 2;
            default -> 0;
        };
        for (int i = 0; i < count && !lot.design.residents.isEmpty(); i++) {
            VillagerFactory.newVillager(world)
                    .withPosition(lot.toWorld(lot.design.residents.get(0)))
                    .withAge(0)
                    .spawn(SpawnReason.STRUCTURE);
        }
        if (lot.yard && !lot.design.residents.isEmpty()) { // suburban families have a child
            VillagerFactory.newVillager(world)
                    .withPosition(lot.toWorld(lot.design.residents.get(0)))
                    .withAge(-24000)
                    .spawn(SpawnReason.STRUCTURE);
        }
    }
}
