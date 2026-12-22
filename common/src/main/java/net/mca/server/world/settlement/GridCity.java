package net.mca.server.world.settlement;

import net.mca.entity.VillagerFactory;
import net.minecraft.block.*;
import net.minecraft.block.enums.BedPart;
import net.minecraft.entity.SpawnReason;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.*;

/** Settlements on one flat grade with a road grid and intersections, plus the skyscraper megatropolis. */
final class GridCity {
    /** Grid description: avenues run north-south, streets east-west. */
    record Layout(int avenues, int streets, int dx, int dz, int lane, int walk) {
        static final int EXT = 40; // roads carry on past the outer blocks
        int half() { return lane + walk; }
        int width() { return (avenues - 1) * dx + 2 * EXT; }
        int depth() { return (streets - 1) * dz + 2 * EXT; }
    }

    static final Layout TOWN = new Layout(3, 3, 60, 52, 2, 2);
    static final Layout CITY = new Layout(4, 5, 60, 52, 2, 3);
    static final Layout SUBURB = new Layout(3, 3, 60, 52, 1, 1);
    static final Layout RUNDOWN = new Layout(2, 2, 60, 52, 1, 1);
    static final Layout MEGA = new Layout(4, 4, 68, 68, 2, 3);

    private GridCity() {}

    /** Picks one ground height for the whole area, or returns null if it cannot safely be flattened. */
    private static Integer grade(ServerWorld world, BlockPos corner, Layout g) {
        List<Integer> heights = new ArrayList<>();
        int water = 0;
        for (int x = 0; x <= g.width(); x += 6) for (int z = 0; z <= g.depth(); z += 6) {
            SettlementGenerator.Ground ground = SettlementGenerator.ground(world, corner.getX() + x, corner.getZ() + z);
            if (ground.built()) return null;
            if (ground.water()) water++;
            heights.add(ground.water() ? ground.y() + 1 : ground.y());
        }
        Collections.sort(heights);
        int y = heights.get(heights.size() / 2);
        long steep = heights.stream().filter(h -> Math.abs(h - y) > 20).count();
        if (steep > heights.size() * 0.15 || water > heights.size() * 0.35 || y + 40 >= world.getTopY()) return null;
        return y;
    }

    private static void queueGrading(ServerWorld world, Deque<Runnable> queue, BlockPos corner, Layout g, int y) {
        int columns = (g.width() + 1) * (g.depth() + 1);
        for (int start = 0; start < columns; start += 256) {
            int from = start, to = Math.min(columns, start + 256);
            queue.add(() -> {
                for (int i = from; i < to; i++) {
                    int x = corner.getX() + i % (g.width() + 1), z = corner.getZ() + i / (g.width() + 1);
                    if (SettlementGenerator.ground(world, x, z).built()) continue; // never flatten player builds
                    SettlementGenerator.clearAbove(world, x, z, y, 6);
                    SettlementGenerator.fillBelow(world, x, z, y, Blocks.DIRT.getDefaultState());
                    SettlementGenerator.set(world, new BlockPos(x, y, z), Blocks.GRASS_BLOCK.getDefaultState());
                }
            });
        }
    }

    /** Distance from the nearest road centre line along one axis. */
    private static int offset(int value, int count, int spacing) {
        int best = Integer.MAX_VALUE;
        for (int i = 0; i < count; i++) best = Math.min(best, Math.abs(value - (Layout.EXT + i * spacing)));
        return best;
    }

    private static void queueRoads(ServerWorld world, Deque<Runnable> queue, BlockPos corner, Layout g, int y) {
        int columns = (g.width() + 1) * (g.depth() + 1);
        for (int start = 0; start < columns; start += 512) {
            int from = start, to = Math.min(columns, start + 512);
            queue.add(() -> {
                for (int i = from; i < to; i++) {
                    int lx = i % (g.width() + 1), lz = i / (g.width() + 1);
                    pave(world, new BlockPos(corner.getX() + lx, y, corner.getZ() + lz), g,
                            offset(lx, g.avenues, g.dx), offset(lz, g.streets, g.dz), lx, lz);
                }
            });
        }
    }

    private static void pave(ServerWorld world, BlockPos pos, Layout g, int ax, int sz, int lx, int lz) {
        int h = g.half();
        boolean onAvenue = ax <= h, onStreet = sz <= h;
        if (!onAvenue && !onStreet) return;
        Block block;
        boolean intersection = onAvenue && onStreet && (ax <= g.lane || sz <= g.lane);
        boolean lane = onAvenue && ax <= g.lane || onStreet && sz <= g.lane;
        // Zebra crossings sit on each approach, just outside the junction.
        boolean crossingStreet = onStreet && sz <= g.lane && ax > h && ax <= h + 2;
        boolean crossingAvenue = onAvenue && ax <= g.lane && sz > h && sz <= h + 2;
        if (crossingStreet) block = sz % 2 == 0 ? Blocks.SMOOTH_QUARTZ_SLAB : Blocks.STONE_SLAB;
        else if (crossingAvenue) block = ax % 2 == 0 ? Blocks.SMOOTH_QUARTZ_SLAB : Blocks.STONE_SLAB;
        else block = intersection || lane ? Blocks.STONE_SLAB : Blocks.SMOOTH_STONE;
        SettlementGenerator.set(world, pos, block.getDefaultState());
        // Traffic lights on the four corners of every junction.
        if (ax == g.lane + 1 && sz == g.lane + 1) {
            for (int i = 1; i <= 3; i++) SettlementGenerator.set(world, pos.up(i), Blocks.IRON_BARS.getDefaultState());
            SettlementGenerator.set(world, pos.up(4), Blocks.LIME_CONCRETE.getDefaultState());
            SettlementGenerator.set(world, pos.up(5), Blocks.YELLOW_CONCRETE.getDefaultState());
            SettlementGenerator.set(world, pos.up(6), Blocks.RED_CONCRETE.getDefaultState());
        } else if (!lane && g.walk >= 2 && (onAvenue && ax == g.lane + 1 && lz % 12 == 6 && sz > h + 2
                || onStreet && sz == g.lane + 1 && lx % 12 == 6 && ax > h + 2)) {
            for (int i = 1; i <= 3; i++) SettlementGenerator.set(world, pos.up(i), Blocks.IRON_BARS.getDefaultState());
            SettlementGenerator.set(world, pos.up(4), Blocks.LANTERN.getDefaultState());
        }
    }

    /** Town, city, suburb or run-down grid. blight: 1 runs down the far street, 2 everything. */
    static int settlement(ServerWorld world, BlockPos corner, List<String> types, Layout g, boolean suburb, int blight, int minimum) {
        Integer y = grade(world, corner, g);
        if (y == null) return 0;
        Random random = new Random(world.getSeed() ^ corner.asLong() ^ 0x5EEDL);
        Deque<String> waiting = new ArrayDeque<>(types);
        List<SettlementGenerator.Lot> lots = new ArrayList<>();
        int h = g.half();
        for (int s = 0; s < g.streets; s++) {
            int sz = corner.getZ() + Layout.EXT + s * g.dz;
            for (int a = 0; a + 1 < g.avenues; a++) {
                int left = corner.getX() + Layout.EXT + a * g.dx + h + 2;
                int right = corner.getX() + Layout.EXT + (a + 1) * g.dx - h - 2;
                for (int side = 0; side < 2; side++) {
                    int x = left;
                    while (!waiting.isEmpty()) {
                        SettlementBlueprints.Design d = SettlementBlueprints.create(waiting.peek());
                        boolean home = suburb && d.type.endsWith("house");
                        int width = d.width + (home ? 5 : 0);
                        if (x + width > right) break;
                        int setback = d.outdoor ? 0 : home ? 3 : random.nextInt(4);
                        int z = side == 1 ? sz + h + 2 + setback : sz - h - 1 - d.depth - setback;
                        boolean rundown = blight == 2 || blight == 1 && s == g.streets - 1
                                && !d.type.equals("town_hall") && !d.type.equals("state_capitol");
                        lots.add(new SettlementGenerator.Lot(d, x, z, side == 1, y, setback, home, rundown));
                        waiting.poll();
                        x += width + 3 + random.nextInt(4);
                    }
                }
            }
        }
        if (lots.size() < minimum) return 0;
        Deque<Runnable> queue = SettlementGenerator.queue(world);
        queueGrading(world, queue, corner, g, y);
        queueRoads(world, queue, corner, g, y);
        for (SettlementGenerator.Lot lot : lots) queue.add(() -> SettlementGenerator.build(world, lot));
        lots.stream().sorted(Comparator.comparing((SettlementGenerator.Lot l) -> l.design().outdoor))
                .forEach(lot -> queue.add(() -> SettlementGenerator.register(world, lot)));
        for (SettlementGenerator.Lot lot : lots) queue.add(() -> SettlementGenerator.populate(world, lot));
        return lots.size();
    }

    // ---------------------------------------------------------------- megatropolis

    private static final int STOREY = 5;
    private static final Block[] FRAMES = {Blocks.WHITE_CONCRETE, Blocks.GRAY_CONCRETE, Blocks.LIGHT_GRAY_CONCRETE,
            Blocks.BLACK_CONCRETE, Blocks.BRICKS, Blocks.CYAN_TERRACOTTA, Blocks.DEEPSLATE_TILES};
    private static final Block[] GLASS = {Blocks.LIGHT_BLUE_STAINED_GLASS, Blocks.GLASS, Blocks.GRAY_STAINED_GLASS, Blocks.CYAN_STAINED_GLASS};

    private record Tower(int x, int z, int size, int top, Block frame, Block glass, boolean residential) {
        /** Upper thirds step inwards. */
        int inset(int storey, int storeys) {
            return storey > storeys * 3 / 4 ? 4 : storey > storeys / 2 ? 2 : 0;
        }
    }

    static int megatropolis(ServerWorld world, BlockPos corner) {
        Layout g = MEGA;
        Integer y = grade(world, corner, g);
        if (y == null) return 0;
        Random random = new Random(world.getSeed() ^ corner.asLong());
        int limit = world.getTopY() - 1;
        List<Tower> towers = new ArrayList<>();
        for (int a = 0; a < g.avenues - 1; a++) for (int s = 0; s < g.streets - 1; s++) {
            int bx = corner.getX() + Layout.EXT + a * g.dx + g.half() + 3;
            int bz = corner.getZ() + Layout.EXT + s * g.dz + g.half() + 3;
            int space = g.dx - 2 * g.half() - 5;
            if (a == 1 && s == 1) { // the central landmark
                towers.add(new Tower(bx, bz, space, limit, Blocks.BLACK_CONCRETE, Blocks.LIGHT_BLUE_STAINED_GLASS, false));
                continue;
            }
            if (s == 2) continue; // the south row is the tourist district
            boolean residential = s == 0 && a != 1 || s == 1 && a == 0;
            int size = (space - 4) / 2;
            for (int i = 0; i < 4; i++) {
                // Most reach the build limit; a few are shorter to vary the skyline.
                int top = random.nextInt(3) == 0 ? y + (limit - y) * (55 + random.nextInt(30)) / 100 : limit;
                towers.add(new Tower(bx + (i % 2) * (size + 4), bz + (i / 2) * (size + 4), size, top,
                        FRAMES[random.nextInt(FRAMES.length)], GLASS[random.nextInt(GLASS.length)], residential));
            }
        }
        Deque<Runnable> queue = SettlementGenerator.queue(world);
        queueGrading(world, queue, corner, g, y);
        queueRoads(world, queue, corner, g, y);
        for (Tower t : towers) {
            int storeys = (t.top - y - 12) / STOREY; // the last 12 blocks are for the roof and spire
            for (int n = 0; n < storeys; n++) {
                int storey = n;
                queue.add(() -> storey(world, t, y, storey, storeys));
            }
            queue.add(() -> roof(world, t, y, storeys));
        }
        // District name boards at the north edge of each block, and the tourist strip.
        int space = g.dx - 2 * g.half() - 5, restaurant = 0;
        String[][] names = {{"RESIDENTIAL", "FINANCE", "RESIDENTIAL"}, {"RESIDENTIAL", "DOWNTOWN", "FINANCE"},
                {"OLD HARBOR", "TOURIST ROW", "STAR PLAZA"}};
        for (int s = 0; s < 3; s++) for (int a = 0; a < 3; a++) {
            int bx = corner.getX() + Layout.EXT + a * g.dx + g.half() + 3;
            int bz = corner.getZ() + Layout.EXT + s * g.dz + g.half() + 3;
            String name = names[s][a];
            BlockPos board = new BlockPos(bx + space / 2, y, bz - 2);
            if (s == 2) {
                queue.add(() -> Districts.plaza(world, bx, y, bz, space));
                for (int i = 0; i < 6; i++) {
                    int number = restaurant++, x = bx + (i % 3) * (Districts.WIDTH + 1);
                    boolean north = i < 3;
                    int z = north ? bz + 1 : bz + space - Districts.DEPTH - 1;
                    queue.add(() -> Districts.restaurant(world, x, y, z, north ? Direction.NORTH : Direction.SOUTH, number));
                }
            }
            // Boards go up last so buildings cannot overwrite them.
            queue.add(() -> Districts.board(world, board, name));
        }
        for (Tower t : towers) {
            queue.add(() -> {
                for (int i = 0; i < 2; i++) {
                    VillagerFactory.newVillager(world).withPosition(new BlockPos(t.x + 3 + i, y + 1, t.z + 3))
                            .withAge(0).spawn(SpawnReason.STRUCTURE);
                }
            });
        }
        return towers.size();
    }

    private static void storey(ServerWorld world, Tower t, int ground, int n, int storeys) {
        int inset = t.inset(n, storeys);
        int min = inset, max = t.size - 1 - inset, mid = t.size / 2;
        int floor = ground + n * STOREY;
        boolean housing = t.residential && n >= 2;
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int x = min; x <= max; x++) for (int z = min; z <= max; z++) {
            boolean edge = x == min || x == max || z == min || z == max;
            for (int dy = 0; dy < STOREY; dy++) {
                Block block = Blocks.AIR;
                if (edge) {
                    boolean pillar = (x == min || x == max) && z % 4 == 0 || (z == min || z == max) && x % 4 == 0
                            || (x == min || x == max) && (z == min || z == max);
                    block = dy == 0 || pillar ? t.frame : t.glass;
                    boolean doorway = n == 0 && (dy == 1 || dy == 2 || dy == 3) && (Math.abs(x - mid) <= 1 || Math.abs(z - mid) <= 1);
                    if (doorway) block = Blocks.AIR;
                } else if (dy == 0) {
                    block = n < 2 ? Blocks.POLISHED_ANDESITE : housing ? Blocks.SPRUCE_PLANKS : Blocks.SMOOTH_STONE;
                } else if (housing && (x == mid - 4 || x == mid + 4) && Math.abs(z - mid) > 3 && dy < 4) {
                    block = Blocks.WHITE_TERRACOTTA; // flat walls
                } else if (dy == 4 && x % 4 == 2 && z % 4 == 2) {
                    block = Blocks.SEA_LANTERN;
                }
                SettlementGenerator.set(world, pos.set(t.x + x, floor + dy, t.z + z), block.getDefaultState());
            }
        }
        stairs(world, t, floor, n, true);
        if (housing) flats(world, t, floor, min, max);
        else if (n >= 2) offices(world, t, floor, min, max);
    }

    /** One straight flight per storey, alternating lanes, with the matching opening in the floor above. */
    private static void stairs(ServerWorld world, Tower t, int floor, int n, boolean flight) {
        boolean east = n % 2 == 0;
        int x0 = t.x + t.size / 2 - 2, z = t.z + t.size / 2 + (east ? -1 : 1);
        // Re-open this storey's share of the flight below, which the floor slab just covered.
        if (n > 0) {
            boolean lastEast = !east;
            int lastZ = t.z + t.size / 2 + (lastEast ? -1 : 1);
            for (int i = 0; i < 5; i++) {
                BlockPos p = new BlockPos(x0 + (lastEast ? i : 4 - i), floor, lastZ);
                BlockState state = i == 4 ? stair(lastEast) : Blocks.AIR.getDefaultState();
                SettlementGenerator.set(world, p, state);
            }
        }
        for (int i = 0; flight && i < 4; i++) {
            SettlementGenerator.set(world, new BlockPos(x0 + (east ? i : 4 - i), floor + 1 + i, z), stair(east));
        }
    }

    private static BlockState stair(boolean east) {
        return Blocks.STONE_BRICK_STAIRS.getDefaultState().with(StairsBlock.FACING, east ? Direction.EAST : Direction.WEST);
    }

    private static void flats(ServerWorld world, Tower t, int floor, int min, int max) {
        for (int corner = 0; corner < 4; corner++) {
            int x = corner % 2 == 0 ? min + 2 : max - 2;
            int z = corner < 2 ? min + 2 : max - 3;
            BlockState bed = Blocks.RED_BED.getDefaultState().with(BedBlock.FACING, Direction.SOUTH);
            SettlementGenerator.set(world, new BlockPos(t.x + x, floor + 1, t.z + z), bed.with(BedBlock.PART, BedPart.FOOT));
            SettlementGenerator.set(world, new BlockPos(t.x + x, floor + 1, t.z + z + 1), bed.with(BedBlock.PART, BedPart.HEAD));
            int inward = corner % 2 == 0 ? 2 : -2;
            SettlementGenerator.set(world, new BlockPos(t.x + x + inward, floor + 1, t.z + z), Blocks.BOOKSHELF.getDefaultState());
            SettlementGenerator.set(world, new BlockPos(t.x + x + inward, floor + 1, t.z + z + 1), Blocks.CRAFTING_TABLE.getDefaultState());
        }
    }

    private static void offices(ServerWorld world, Tower t, int floor, int min, int max) {
        for (int x = min + 2; x <= max - 2; x += 3) for (int z : new int[]{min + 2, max - 2}) {
            SettlementGenerator.set(world, new BlockPos(t.x + x, floor + 1, t.z + z), Blocks.SMOOTH_QUARTZ_SLAB.getDefaultState()
                    .with(SlabBlock.TYPE, net.minecraft.block.enums.SlabType.TOP));
            SettlementGenerator.set(world, new BlockPos(t.x + x, floor + 2, t.z + z), Blocks.FLOWER_POT.getDefaultState());
        }
    }

    private static void roof(ServerWorld world, Tower t, int ground, int storeys) {
        int inset = t.inset(storeys - 1, storeys);
        int y = ground + storeys * STOREY;
        for (int x = inset; x < t.size - inset; x++) for (int z = inset; z < t.size - inset; z++) {
            boolean edge = x == inset || z == inset || x == t.size - 1 - inset || z == t.size - 1 - inset;
            SettlementGenerator.set(world, new BlockPos(t.x + x, y, t.z + z), t.frame.getDefaultState());
            if (edge) SettlementGenerator.set(world, new BlockPos(t.x + x, y + 1, t.z + z), t.frame.getDefaultState());
        }
        stairs(world, t, y, storeys, false); // lets the last flight come out onto the roof
        for (int up = y + 6; up <= Math.min(t.top, world.getTopY() - 1); up++) {
            SettlementGenerator.set(world, new BlockPos(t.x + t.size / 2, up, t.z + t.size / 2), Blocks.IRON_BLOCK.getDefaultState());
        }
    }
}
