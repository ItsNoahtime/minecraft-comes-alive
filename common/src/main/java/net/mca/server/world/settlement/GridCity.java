package net.mca.server.world.settlement;

import net.mca.entity.VillagerFactory;
import net.mca.server.world.data.VillageManager;
import net.minecraft.block.*;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.DoorHinge;
import net.minecraft.block.enums.DoubleBlockHalf;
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
    static final Layout MEGA = new Layout(4, 4, 88, 88, 2, 3);

    private GridCity() {}

    private static final int BLEND = 24; // width of the slope that joins the site to the land around it
    private static final int SHORE = 8;

    /** The building height and the places where there is water (sampled every four blocks). */
    record Site(int y, Set<Long> water) {
        private static long cell(int x, int z) {
            return BlockPos.asLong(x >> 2, 0, z >> 2);
        }

        /** Distance to the nearest sampled water, or SHORE + 1 if none is close. */
        int shore(int x, int z) {
            double best = SHORE + 1;
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                if (!water.contains(cell(x + dx * 4, z + dz * 4))) continue;
                best = Math.min(best, Math.hypot(((x >> 2) + dx) * 4 + 1.5 - x, ((z >> 2) + dz) * 4 + 1.5 - z));
            }
            return (int) best;
        }

        boolean dry(int x0, int z0, int width, int depth) {
            for (int x = x0 - 2; x <= x0 + width + 5; x += 4) for (int z = z0 - 2; z <= z0 + depth + 5; z += 4) {
                if (shore(x, z) <= SHORE) return false;
            }
            return true;
        }
    }

    /** Picks the grade. Cliffs and hills are fine; only existing builds or open sea stop a settlement. */
    private static Site grade(ServerWorld world, BlockPos corner, Layout g) {
        List<Integer> heights = new ArrayList<>();
        Set<Long> water = new HashSet<>();
        int samples = 0, built = 0;
        for (int x = -BLEND; x <= g.width() + BLEND; x += 4) for (int z = -BLEND; z <= g.depth() + BLEND; z += 4) {
            int wx = corner.getX() + x, wz = corner.getZ() + z;
            SettlementGenerator.Ground ground = SettlementGenerator.ground(world, wx, wz);
            boolean inside = x >= 0 && x <= g.width() && z >= 0 && z <= g.depth();
            if (ground.water()) water.add(Site.cell(wx, wz));
            if (!inside) continue;
            samples++;
            if (ground.built()) built++;
            else if (!ground.water()) heights.add(ground.y());
        }
        if (built > samples * 0.03 || heights.size() < samples * 0.15) return null;
        Collections.sort(heights);
        int y = Math.max(world.getSeaLevel(), heights.get(heights.size() / 2));
        return new Site(Math.min(y, world.getTopY() - 60), water);
    }

    private static boolean isRoad(Layout g, int lx, int lz) {
        return lx >= 0 && lx <= g.width() && lz >= 0 && lz <= g.depth()
                && (offset(lx, g.avenues, g.dx, g.width(), g.half()) <= g.half()
                || offset(lz, g.streets, g.dz, g.depth(), g.half()) <= g.half());
    }

    private static void queueGrading(ServerWorld world, Deque<Runnable> queue, BlockPos corner, Layout g, Site site) {
        int across = g.width() + 1 + 2 * BLEND, columns = across * (g.depth() + 1 + 2 * BLEND);
        for (int start = 0; start < columns; start += 256) {
            int from = start, to = Math.min(columns, start + 256);
            queue.add(() -> {
                for (int i = from; i < to; i++) {
                    gradeColumn(world, corner, g, site, i % across - BLEND, i / across - BLEND);
                }
            });
        }
    }

    /**
     * Flattens one column. Water is left alone, the original surface block (sand, grass, snow...) stays on top,
     * beaches still step down to the water and the edge slopes back into the untouched land.
     */
    private static void gradeColumn(ServerWorld world, BlockPos corner, Layout g, Site site, int lx, int lz) {
        int x = corner.getX() + lx, z = corner.getZ() + lz;
        SettlementGenerator.Ground ground = SettlementGenerator.ground(world, x, z);
        if (ground.built()) return; // never flatten player builds
        boolean road = isRoad(g, lx, lz);
        if (ground.water()) {
            if (road) SettlementGenerator.clearAbove(world, x, z, site.y, 6);
            return;
        }
        int outside = Math.max(Math.max(-lx, lx - g.width()), Math.max(-lz, lz - g.depth()));
        int target = outside > 0 ? site.y + Math.round((ground.y() - site.y) * (outside / (float) BLEND)) : site.y;
        int shore = site.shore(x, z);
        if (!road && shore <= SHORE) target = Math.min(target, world.getSeaLevel() - 1 + Math.max(0, shore - 2) / 2);
        BlockState surface = world.getBlockState(new BlockPos(x, ground.y(), z));
        BlockState filling = surface.isOf(Blocks.SAND) ? Blocks.SANDSTONE.getDefaultState()
                : surface.isOf(Blocks.RED_SAND) ? Blocks.RED_SANDSTONE.getDefaultState() : Blocks.DIRT.getDefaultState();
        SettlementGenerator.clearAbove(world, x, z, target, 6);
        for (int y = Math.max(ground.y(), target - 40); y < target; y++) {
            SettlementGenerator.set(world, new BlockPos(x, y, z), filling);
        }
        SettlementGenerator.set(world, new BlockPos(x, target, z), surface);
    }

    /** Distance from the nearest road centre line along one axis, counting the ring road around the edge. */
    private static int offset(int value, int count, int spacing, int length, int half) {
        int best = Math.min(Math.abs(value - half), Math.abs(value - (length - half)));
        for (int i = 0; i < count; i++) best = Math.min(best, Math.abs(value - (Layout.EXT + i * spacing)));
        return best;
    }

    /** Roads that cross water become bridges on stone piers. */
    private static void pier(ServerWorld world, Site site, BlockPos deck) {
        if ((deck.getX() & 7) != 0 || (deck.getZ() & 7) != 0 || site.shore(deck.getX(), deck.getZ()) > 3) return;
        for (int y = deck.getY() - 1; y > deck.getY() - 32; y--) {
            BlockPos p = new BlockPos(deck.getX(), y, deck.getZ());
            if (!world.getBlockState(p).isAir() && world.getFluidState(p).isEmpty()) break;
            SettlementGenerator.set(world, p, Blocks.STONE_BRICKS.getDefaultState());
        }
    }

    private static void queueRoads(ServerWorld world, Deque<Runnable> queue, BlockPos corner, Layout g, Site site) {
        int columns = (g.width() + 1) * (g.depth() + 1);
        for (int start = 0; start < columns; start += 512) {
            int from = start, to = Math.min(columns, start + 512);
            queue.add(() -> {
                for (int i = from; i < to; i++) {
                    int lx = i % (g.width() + 1), lz = i / (g.width() + 1);
                    BlockPos pos = new BlockPos(corner.getX() + lx, site.y, corner.getZ() + lz);
                    if (isRoad(g, lx, lz)) pier(world, site, pos);
                    pave(world, pos, g, offset(lx, g.avenues, g.dx, g.width(), g.half()),
                            offset(lz, g.streets, g.dz, g.depth(), g.half()), lx, lz);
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
        Site site = grade(world, corner, g);
        if (site == null) return 0;
        int y = site.y;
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
                        if (!site.dry(x, z, width, d.depth)) { // leave shores and water as they are
                            x += 4;
                            continue;
                        }
                        lots.add(new SettlementGenerator.Lot(d, x, z, side == 1, y, setback, home, rundown));
                        waiting.poll();
                        x += width + 3 + random.nextInt(4);
                    }
                }
            }
        }
        if (lots.size() < minimum) return 0;
        Deque<Runnable> queue = SettlementGenerator.queue(world);
        queueGrading(world, queue, corner, g, site);
        queueRoads(world, queue, corner, g, site);
        for (SettlementGenerator.Lot lot : lots) queue.add(() -> SettlementGenerator.build(world, lot));
        // Parking lot entrances run across the sidewalk into the road.
        for (SettlementGenerator.Lot lot : lots) {
            if (!lot.design().type.equals("parking_lot")) continue;
            int street = corner.getZ() + Layout.EXT + Math.round((lot.z0() - corner.getZ() - Layout.EXT) / (float) g.dz) * g.dz;
            int from = lot.mirrored() ? street + g.lane + 1 : lot.z0() + lot.design().depth;
            int to = lot.mirrored() ? lot.z0() - 1 : street - g.lane - 1;
            queue.add(() -> {
                for (int dx = -2; dx <= 2; dx++) for (int z = from; z <= to; z++) {
                    SettlementGenerator.set(world, new BlockPos(lot.x0() + lot.design().width / 2 + dx, y, z),
                            Blocks.STONE_SLAB.getDefaultState());
                }
            });
        }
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

    /** size is always odd, so the four flats are exact rotations of one another. */
    private record Tower(int x, int z, int size, int storeys, Block frame, Block glass, boolean residential) {
        /** Only wide, tall towers step inwards near the top. */
        int inset(int storey) {
            return size >= 31 && storeys > 30 && storey > storeys * 3 / 4 ? 3 : 0;
        }
    }

    private static int height(Random random, int tallest) {
        int roll = random.nextInt(20);
        if (roll < 6) return 3 + random.nextInt(5);
        if (roll < 11) return 10 + random.nextInt(10);
        if (roll < 16) return 24 + random.nextInt(15);
        return tallest;
    }

    static int megatropolis(ServerWorld world, BlockPos corner) {
        Layout g = MEGA;
        Site site = grade(world, corner, g);
        if (site == null) return 0;
        int y = site.y;
        Random random = new Random(world.getSeed() ^ corner.asLong());
        int limit = world.getTopY() - 1;
        List<Tower> towers = new ArrayList<>();
        int tallest = (limit - y - 12) / STOREY; // room for the roof and spire
        int space = g.dx - 2 * g.half() - 5;
        for (int a = 0; a < g.avenues - 1; a++) for (int s = 0; s < g.streets - 1; s++) {
            int bx = corner.getX() + Layout.EXT + a * g.dx + g.half() + 3;
            int bz = corner.getZ() + Layout.EXT + s * g.dz + g.half() + 3;
            if (a == 1 && s == 1) { // the central landmark
                towers.add(new Tower(bx, bz, 49, tallest, Blocks.BLACK_CONCRETE, Blocks.LIGHT_BLUE_STAINED_GLASS, false));
                continue;
            }
            if (s == 2) continue; // the south row is the tourist district
            boolean residential = s == 0 && a != 1 || s == 1 && a == 0;
            List<int[]> plots = new ArrayList<>(); // x, z, size
            int plan = random.nextInt(3);
            if (plan == 0) { // one very wide building
                int size = 37 + 2 * random.nextInt(6);
                plots.add(new int[]{(space - size) / 2, (space - size) / 2, size});
            } else if (plan == 1) { // one large with three slim neighbours
                plots.add(new int[]{0, 0, 31});
                plots.add(new int[]{54, 0, 19});
                plots.add(new int[]{0, 54, 19});
                plots.add(new int[]{54, 54, 19});
            } else {
                for (int i = 0; i < 4; i++) plots.add(new int[]{(i % 2) * 48, (i / 2) * 48, 19 + 2 * random.nextInt(3)});
            }
            for (int[] plot : plots) {
                if (!site.dry(bx + plot[0], bz + plot[1], plot[2], plot[2])) continue;
                towers.add(new Tower(bx + plot[0], bz + plot[1], plot[2], height(random, tallest),
                        FRAMES[random.nextInt(FRAMES.length)], GLASS[random.nextInt(GLASS.length)], residential));
            }
        }
        Deque<Runnable> queue = SettlementGenerator.queue(world);
        queueGrading(world, queue, corner, g, site);
        queueRoads(world, queue, corner, g, site);
        for (Tower t : towers) {
            queue.add(() -> sidewalk(world, t.x, y, t.z, t.size, t.size));
            for (int n = 0; n < t.storeys; n++) {
                int storey = n;
                queue.add(() -> storey(world, t, y, storey));
            }
            queue.add(() -> roof(world, t, y));
        }
        // District name boards at the north edge of each block, and the tourist strip.
        int restaurant = 0;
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
                    int number = restaurant++, x = bx + (i % 3) * (Districts.WIDTH + 11);
                    boolean north = i < 3;
                    int z = north ? bz + 1 : bz + space - Districts.DEPTH - 1;
                    if (site.dry(x, z, Districts.WIDTH, Districts.DEPTH)) queue.add(() -> Districts.restaurant(world, x, y, z, north ? Direction.NORTH : Direction.SOUTH, number));
                }
            }
            // Boards go up last so buildings cannot overwrite them.
            queue.add(() -> Districts.board(world, board, name));
        }
        // Register the lowest flats and offices as MCA buildings, and move residents into the flats.
        for (Tower t : towers) {
            int floors = Math.min(t.storeys, t.residential ? 4 : 3);
            for (int n = 1; n < floors; n++) {
                for (int side = 0; side < 4; side++) {
                    BlockPos inside = rotate(t, 3, 3, side, y + n * STOREY + 1);
                    queue.add(() -> VillageManager.get(world).reportBuilding(inside));
                }
            }
            if (!t.residential) continue;
            queue.add(() -> {
                for (int side = 0; side < 4; side++) {
                    VillagerFactory.newVillager(world).withPosition(rotate(t, 3, 3, side, y + STOREY + 1))
                            .withAge(0).spawn(SpawnReason.STRUCTURE);
                }
            });
        }
        return towers.size();
    }

    static void sidewalk(ServerWorld world, int x0, int y, int z0, int width, int depth) {
        for (int x = -2; x < width + 2; x++) for (int z = -2; z < depth + 2; z++) {
            if (x >= 0 && x < width && z >= 0 && z < depth) continue;
            SettlementGenerator.set(world, new BlockPos(x0 + x, y, z0 + z), Blocks.SMOOTH_STONE.getDefaultState());
        }
    }

    /** Turns a position in the north flat a quarter turn per side around the tower's centre. */
    private static BlockPos rotate(Tower t, int x, int z, int side, int y) {
        for (int i = 0; i < side; i++) {
            int next = t.size - 1 - z;
            z = x;
            x = next;
        }
        return new BlockPos(t.x + x, y, t.z + z);
    }

    private static Direction turn(Direction d, int side) {
        for (int i = 0; i < side; i++) d = d.rotateYClockwise();
        return d;
    }

    private static void door(ServerWorld world, BlockPos pos, Direction facing, boolean rightHinge) {
        BlockState door = Blocks.DARK_OAK_DOOR.getDefaultState().with(DoorBlock.FACING, facing)
                .with(DoorBlock.HINGE, rightHinge ? DoorHinge.RIGHT : DoorHinge.LEFT);
        SettlementGenerator.set(world, pos, door.with(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        SettlementGenerator.set(world, pos.up(), door.with(DoorBlock.HALF, DoubleBlockHalf.UPPER));
    }

    private static void storey(ServerWorld world, Tower t, int ground, int n) {
        int inset = t.inset(n);
        int min = inset, max = t.size - 1 - inset, mid = t.size / 2;
        int floor = ground + n * STOREY;
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int x = min; x <= max; x++) for (int z = min; z <= max; z++) {
            boolean edge = x == min || x == max || z == min || z == max;
            boolean core = Math.max(Math.abs(x - mid), Math.abs(z - mid)) == 4;
            // Four walls running out from the core's corners split the floor into four flats.
            boolean partition = n > 0 && (x == mid + 4 && z < mid - 4 || z == mid + 4 && x > mid + 4
                    || x == mid - 4 && z > mid + 4 || z == mid - 4 && x < mid - 4);
            for (int dy = 0; dy < STOREY; dy++) {
                Block block = Blocks.AIR;
                if (edge) {
                    boolean pillar = (x == min || x == max) && z % 4 == 0 || (z == min || z == max) && x % 4 == 0
                            || (x == min || x == max) && (z == min || z == max);
                    block = dy == 0 || pillar ? t.frame : t.glass;
                } else if (dy == 0) {
                    block = n == 0 ? Blocks.POLISHED_ANDESITE : t.residential ? Blocks.SPRUCE_PLANKS : Blocks.SMOOTH_STONE;
                } else if (core || partition) {
                    block = Blocks.WHITE_TERRACOTTA;
                } else if (dy == 4 && x % 4 == 2 && z % 4 == 2) {
                    block = Blocks.SEA_LANTERN;
                }
                SettlementGenerator.set(world, pos.set(t.x + x, floor + dy, t.z + z), block.getDefaultState());
            }
        }
        stairs(world, t, floor, n, true);
        for (int side = 0; side < 4; side++) {
            door(world, rotate(t, mid, mid - 4, side, floor + 1), turn(Direction.SOUTH, side), false);
            if (n == 0) { // double entrance doors on every face
                door(world, rotate(t, mid, 0, side, floor + 1), turn(Direction.SOUTH, side), true);
                door(world, rotate(t, mid + 1, 0, side, floor + 1), turn(Direction.SOUTH, side), false);
            } else if (t.residential) {
                flat(world, t, floor, side, inset);
            } else {
                office(world, t, floor, side, inset);
            }
        }
    }

    /** Four beds and an iron trapdoor make each flat an MCA apartment. */
    private static void flat(ServerWorld world, Tower t, int floor, int side, int inset) {
        for (int i = 0; i < 4; i++) {
            BlockState bed = Blocks.RED_BED.getDefaultState().with(BedBlock.FACING, turn(Direction.NORTH, side));
            int x = inset + 2 + i * 2;
            SettlementGenerator.set(world, rotate(t, x, inset + 2, side, floor + 1), bed.with(BedBlock.PART, BedPart.FOOT));
            SettlementGenerator.set(world, rotate(t, x, inset + 1, side, floor + 1), bed.with(BedBlock.PART, BedPart.HEAD));
        }
        SettlementGenerator.set(world, rotate(t, inset + 10, inset + 1, side, floor + 1), Blocks.IRON_TRAPDOOR.getDefaultState());
    }

    /** A lectern, two bookshelves and a sign make each suite an MCA office. */
    private static void office(ServerWorld world, Tower t, int floor, int side, int inset) {
        Block[] furniture = {Blocks.LECTERN, Blocks.BOOKSHELF, Blocks.BOOKSHELF, Blocks.OAK_SIGN};
        for (int i = 0; i < furniture.length; i++) {
            SettlementGenerator.set(world, rotate(t, inset + 2 + i * 2, inset + 1, side, floor + 1), furniture[i].getDefaultState());
        }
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

    private static void roof(ServerWorld world, Tower t, int ground) {
        int inset = t.inset(t.storeys - 1);
        int y = ground + t.storeys * STOREY;
        for (int x = inset; x < t.size - inset; x++) for (int z = inset; z < t.size - inset; z++) {
            boolean edge = x == inset || z == inset || x == t.size - 1 - inset || z == t.size - 1 - inset;
            SettlementGenerator.set(world, new BlockPos(t.x + x, y, t.z + z), t.frame.getDefaultState());
            if (edge) SettlementGenerator.set(world, new BlockPos(t.x + x, y + 1, t.z + z), t.frame.getDefaultState());
        }
        stairs(world, t, y, t.storeys, false); // lets the last flight come out onto the roof
        for (int up = y + 1; up <= Math.min(y + 11, world.getTopY() - 1) && t.storeys > 20; up++) {
            SettlementGenerator.set(world, new BlockPos(t.x + t.size / 2, up, t.z + t.size / 2), Blocks.IRON_BLOCK.getDefaultState());
        }
    }
}
