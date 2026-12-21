package net.mca.server.world.settlement;

import net.mca.entity.VillagerEntityMCA;
import net.mca.entity.VillagerFactory;
import net.mca.server.world.data.Building;
import net.mca.server.world.data.Village;
import net.mca.server.world.data.VillageManager;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.inventory.Inventory;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.Identifier;
import net.minecraft.util.ItemScatterer;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.ai.brain.MemoryModuleType;
import net.minecraft.entity.ai.brain.WalkTarget;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.Heightmap;
import net.minecraft.world.PersistentState;

import java.util.*;

/** Villager work crews: block-by-block construction, abandoned sites and building inspections. */
public final class CrewManager extends PersistentState {
    private static final class Site {
        String type;
        int x, y, z, progress;
        boolean mirrored;

        SettlementGenerator.Lot lot() {
            return new SettlementGenerator.Lot(SettlementBlueprints.create(type), x, z, mirrored, y, 0, false, false);
        }

        BlockPos center() {
            SettlementBlueprints.Design d = SettlementBlueprints.create(type);
            return new BlockPos(x + d.width / 2, y, z + d.depth / 2);
        }

        NbtCompound write() {
            NbtCompound n = new NbtCompound();
            n.putString("type", type);
            n.putInt("x", x); n.putInt("y", y); n.putInt("z", z);
            n.putInt("progress", progress);
            n.putBoolean("mirrored", mirrored);
            return n;
        }

        static Site read(NbtCompound n) {
            Site s = new Site();
            s.type = n.getString("type");
            s.x = n.getInt("x"); s.y = n.getInt("y"); s.z = n.getInt("z");
            s.progress = n.getInt("progress");
            s.mirrored = n.getBoolean("mirrored");
            return s;
        }
    }

    private static final class Check {
        BlockPos target;
        String label;
        boolean abandoned;
        UUID player, worker;
        long deadline;
    }

    /** A listed building; min is on the floor layer. */
    public record Target(String type, BlockPos min, BlockPos max, boolean abandoned, int villageId, int buildingId) {
        BlockPos visit() {
            return new BlockPos((min.getX() + max.getX()) / 2, min.getY() + 1, (min.getZ() + max.getZ()) / 2);
        }
    }

    /** Demolition (block is null) or repainting, done position by position. */
    private static final class Work {
        BlockPos center;
        String block;
        long[] positions;
        int progress;
    }

    private final List<Work> works = new ArrayList<>();
    private final List<Site> jobs = new ArrayList<>();
    private final List<Site> abandoned = new ArrayList<>();
    private final Deque<Check> waiting = new ArrayDeque<>();
    private final List<Check> active = new ArrayList<>();

    public static CrewManager get(ServerWorld world) {
        return world.getPersistentStateManager().getOrCreate(CrewManager::load, CrewManager::new, "mca_crews");
    }

    private static CrewManager load(NbtCompound nbt) {
        CrewManager m = new CrewManager();
        for (NbtElement e : nbt.getList("jobs", NbtElement.COMPOUND_TYPE)) m.jobs.add(Site.read((NbtCompound) e));
        for (NbtElement e : nbt.getList("abandoned", NbtElement.COMPOUND_TYPE)) m.abandoned.add(Site.read((NbtCompound) e));
        for (NbtElement e : nbt.getList("works", NbtElement.COMPOUND_TYPE)) {
            NbtCompound n = (NbtCompound) e;
            Work w = new Work();
            w.center = BlockPos.fromLong(n.getLong("center"));
            w.block = n.contains("block") ? n.getString("block") : null;
            w.positions = n.getLongArray("positions");
            w.progress = n.getInt("progress");
            m.works.add(w);
        }
        return m;
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        NbtList a = new NbtList(), b = new NbtList();
        jobs.forEach(s -> a.add(s.write()));
        abandoned.forEach(s -> b.add(s.write()));
        NbtList list = new NbtList();
        for (Work w : works) {
            NbtCompound n = new NbtCompound();
            n.putLong("center", w.center.asLong());
            if (w.block != null) n.putString("block", w.block);
            n.putLongArray("positions", w.positions);
            n.putInt("progress", w.progress);
            list.add(n);
        }
        nbt.put("works", list);
        nbt.put("jobs", a);
        nbt.put("abandoned", b);
        return nbt;
    }

    void addAbandoned(SettlementGenerator.Lot lot) {
        Site s = new Site();
        s.type = lot.design().type;
        s.x = lot.x0(); s.y = lot.floorY(); s.z = lot.z0();
        s.mirrored = lot.mirrored();
        abandoned.add(s);
        markDirty();
    }

    /** Starts a crew building; the floor's north-west corner is given. */
    public boolean construct(ServerWorld world, String type, BlockPos corner) {
        if (!SettlementBlueprints.types().contains(type)) return false;
        Site s = new Site();
        s.type = type;
        s.x = corner.getX(); s.y = corner.getY(); s.z = corner.getZ();
        SettlementBlueprints.Design d = SettlementBlueprints.create(type);
        if (!SettlementGenerator.lotFits(world, s.x, s.z, d.width, d.depth, s.y)) return false;
        SettlementGenerator.prepare(world, s.lot());
        jobs.add(s);
        markDirty();
        return true;
    }

    /** Rebuilds the nearest abandoned building. */
    public boolean renovate(ServerWorld world, BlockPos near) {
        Site best = abandoned.stream()
                .filter(s -> s.center().getSquaredDistance(near.getX(), s.y, near.getZ()) < 64 * 64)
                .min(Comparator.comparingDouble(s -> s.center().getSquaredDistance(near.getX(), s.y, near.getZ())))
                .orElse(null);
        if (best == null) return false;
        abandoned.remove(best);
        best.progress = 0;
        SettlementGenerator.prepare(world, best.lot());
        jobs.add(best);
        markDirty();
        return true;
    }

    private static List<VillagerEntityMCA> adults(ServerWorld world, BlockPos center, int radius) {
        List<VillagerEntityMCA> list = new ArrayList<>(world.getEntitiesByClass(VillagerEntityMCA.class,
                new Box(center).expand(radius), v -> v.isAlive() && !v.isBaby() && !v.isSleeping()));
        list.sort(Comparator.comparingDouble(v -> v.getBlockPos().getSquaredDistance(center)));
        return list;
    }

    private static void walk(VillagerEntityMCA v, BlockPos to) {
        v.getBrain().remember(MemoryModuleType.WALK_TARGET, new WalkTarget(to, 0.7f, 2));
    }

    /** Sends up to four villagers to the edge of a site; returns how many have arrived and are working. */
    public static int sendWorkers(ServerWorld world, BlockPos center, int radius) {
        int working = 0, sent = 0;
        for (VillagerEntityMCA v : adults(world, center, 64)) {
            if (sent >= 4) break;
            int side = sent++;
            BlockPos spot = center.add(side == 0 ? radius + 2 : side == 1 ? -radius - 2 : 0, 1,
                    side == 2 ? radius + 2 : side == 3 ? -radius - 2 : 0);
            if (v.getBlockPos().isWithinDistance(center, radius + 6)) {
                if (v.getMainHandStack().isEmpty()) v.setStackInHand(Hand.MAIN_HAND, Items.IRON_SHOVEL.getDefaultStack());
                v.swingHand(Hand.MAIN_HAND);
                working++;
            } else {
                walk(v, spot);
            }
        }
        return working;
    }

    private static void putToolsAway(ServerWorld world, BlockPos center) {
        for (VillagerEntityMCA v : adults(world, center, 64)) {
            if (v.getMainHandStack().isOf(Items.IRON_SHOVEL)) v.setStackInHand(Hand.MAIN_HAND, net.minecraft.item.ItemStack.EMPTY);
        }
    }

    private static List<Target> buildings(ServerWorld world, BlockPos at, int radius, boolean onlyUnused) {
        List<Target> list = new ArrayList<>();
        for (Site s : get(world).abandoned) {
            if (!s.center().isWithinDistance(at, radius)) continue;
            SettlementBlueprints.Design d = SettlementBlueprints.create(s.type);
            BlockPos min = new BlockPos(s.x, s.y, s.z);
            list.add(new Target(s.type, min, min.add(d.width - 1, d.height, d.depth - 1), true, -1, -1));
        }
        for (Village village : VillageManager.get(world)) {
            for (Building b : village.getBuildings().values()) {
                if (b.getType().equals("town_center") || b.getType().equals("graveyard") || b.getType().equals("blocked")) continue;
                if (!b.getCenter().isWithinDistance(at, radius)) continue;
                if (onlyUnused) {
                    if (!village.getResidents(b.getId()).isEmpty()) continue;
                    Box inside = new Box(b.getPos0(), b.getPos1().add(1, 1, 1));
                    if (!world.getEntitiesByClass(VillagerEntityMCA.class, inside, v -> true).isEmpty()) continue;
                }
                int margin = b.getBuildingType().getMargin();
                list.add(new Target(b.getType(), b.getPos0().add(margin, margin, margin),
                        b.getPos1().add(-margin, -margin, -margin), false, village.getId(), b.getId()));
            }
        }
        list.sort(Comparator.comparingDouble(t -> t.visit().getSquaredDistance(at)));
        return list;
    }

    /** The listed building at this column, or the nearest one within 16 blocks. */
    public static Target find(ServerWorld world, BlockPos at, boolean onlyUnused) {
        return buildings(world, at, 200, onlyUnused).stream()
                .filter(t -> at.getX() >= t.min().getX() - 16 && at.getX() <= t.max().getX() + 16
                        && at.getZ() >= t.min().getZ() - 16 && at.getZ() <= t.max().getZ() + 16)
                .min(Comparator.comparingDouble(t -> Math.pow(t.visit().getX() - at.getX(), 2) + Math.pow(t.visit().getZ() - at.getZ(), 2)))
                .orElse(null);
    }

    private static Text button(String label, String command, Formatting color) {
        return Text.literal(" [" + label + "]").setStyle(Style.EMPTY.withColor(color)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command)));
    }

    /** Lists every empty or abandoned building nearby and sends villagers to look. Returns the number found. */
    public int inspect(ServerWorld world, ServerPlayerEntity player) {
        waiting.clear();
        active.clear();
        List<Target> found = buildings(world, player.getBlockPos(), 160, true);
        if (found.isEmpty()) {
            player.sendMessage(Text.literal("All Buildings are up to date, no need to demolish anything yet!").formatted(Formatting.GREEN), false);
            return 0;
        }
        player.sendMessage(Text.literal("Unused buildings (" + found.size() + "):").formatted(Formatting.GOLD), false);
        int number = 1;
        for (Target t : found) {
            BlockPos p = t.visit();
            String column = p.getX() + " " + p.getZ();
            player.sendMessage(Text.literal(number++ + ". " + t.type().replace('_', ' ') + (t.abandoned() ? " (abandoned)" : " (empty)")
                            + " at " + p.getX() + " " + p.getY() + " " + p.getZ())
                    .append(button("TP", "/tp @s " + p.getX() + " " + p.getY() + " " + p.getZ(), Formatting.AQUA))
                    .append(button("DEMOLISH", "/mca-admin demolition " + column, Formatting.RED))
                    .append(button("REPAINT", "/mca-admin repaint " + column, Formatting.YELLOW))
                    .append(t.abandoned() ? button("RENOVATE", "/mca-admin renovate " + column, Formatting.GREEN) : Text.empty()), false);
            queue(player, p, t.type(), t.abandoned());
        }
        return found.size();
    }

    /** Takes down everything above the floor, top first. The floor stays as a bare slab. */
    public void demolish(ServerWorld world, Target t) {
        List<Long> positions = new ArrayList<>();
        int floor = t.min().getY();
        for (int y = Math.min(floor + 30, world.getTopY() - 1); y > floor; y--) {
            for (int x = t.min().getX() - 1; x <= t.max().getX() + 1; x++) {
                for (int z = t.min().getZ() - 1; z <= t.max().getZ() + 1; z++) {
                    BlockPos p = new BlockPos(x, y, z);
                    BlockState state = world.getBlockState(p);
                    if (state.isAir() || state.isIn(BlockTags.DIRT) || state.isIn(BlockTags.BASE_STONE_OVERWORLD)) continue;
                    positions.add(p.asLong());
                }
            }
        }
        unlist(world, t);
        addWork(t, null, positions);
    }

    /** Swaps the solid outer walls for the chosen block. */
    public void repaint(ServerWorld world, Target t, Block block) {
        List<Long> positions = new ArrayList<>();
        for (int y = t.min().getY() + 1; y <= t.max().getY(); y++) {
            for (int x = t.min().getX(); x <= t.max().getX(); x++) {
                for (int z = t.min().getZ(); z <= t.max().getZ(); z++) {
                    if (x != t.min().getX() && x != t.max().getX() && z != t.min().getZ() && z != t.max().getZ()) continue;
                    BlockPos p = new BlockPos(x, y, z);
                    BlockState state = world.getBlockState(p);
                    if (state.hasBlockEntity() || Registries.BLOCK.getId(state.getBlock()).getPath().contains("glass")
                            || !Block.isShapeFullCube(state.getCollisionShape(world, p))) continue;
                    positions.add(p.asLong());
                }
            }
        }
        addWork(t, Registries.BLOCK.getId(block).toString(), positions);
    }

    private void addWork(Target t, String block, List<Long> positions) {
        Work w = new Work();
        w.center = t.visit();
        w.block = block;
        w.positions = positions.stream().mapToLong(Long::longValue).toArray();
        works.add(w);
        markDirty();
    }

    /** A demolished building no longer counts as a building. */
    private void unlist(ServerWorld world, Target t) {
        if (t.abandoned()) {
            abandoned.removeIf(s -> s.x == t.min().getX() && s.z == t.min().getZ() && s.y == t.min().getY());
        } else {
            VillageManager.get(world).getOrEmpty(t.villageId()).ifPresent(v -> {
                v.removeBuilding(t.buildingId());
                VillageManager.get(world).markDirty();
            });
        }
        markDirty();
    }

    private void tickWorks(ServerWorld world) {
        for (Iterator<Work> it = works.iterator(); it.hasNext(); ) {
            Work w = it.next();
            if (!world.isChunkLoaded(w.center.getX() >> 4, w.center.getZ() >> 4)) continue;
            int workers = sendWorkers(world, w.center, 6);
            if (workers == 0) continue;
            int end = Math.min(w.positions.length, w.progress + workers * (w.block == null ? 6 : 4));
            for (; w.progress < end; w.progress++) {
                BlockPos p = BlockPos.fromLong(w.positions[w.progress]);
                if (w.block != null) {
                    world.setBlockState(p, Registries.BLOCK.get(new Identifier(w.block)).getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
                    continue;
                }
                if (world.getBlockEntity(p) instanceof Inventory inventory) {
                    ItemScatterer.spawn(world, p, inventory); // keep whatever was stored inside
                    inventory.clear();
                }
                world.setBlockState(p, Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
            }
            markDirty();
            if (w.progress >= w.positions.length) {
                putToolsAway(world, w.center);
                for (ServerPlayerEntity p : world.getPlayers()) {
                    if (p.getBlockPos().isWithinDistance(w.center, 160)) {
                        p.sendMessage(Text.literal(w.block == null ? "Demolition finished. The floor is left in place." : "Repainting finished."), false);
                    }
                }
                it.remove();
            }
        }
    }

    private void queue(ServerPlayerEntity player, BlockPos target, String type, boolean wasAbandoned) {
        Check c = new Check();
        c.target = target;
        c.label = type.replace('_', ' ');
        c.abandoned = wasAbandoned;
        c.player = player.getUuid();
        waiting.add(c);
    }

    public void tick(ServerWorld world) {
        if (world.getTime() % 20 != 0) return;
        tickChecks(world);
        tickWorks(world);
        for (Iterator<Site> it = jobs.iterator(); it.hasNext(); ) {
            Site s = it.next();
            BlockPos center = s.center();
            if (!world.isChunkLoaded(center.getX() >> 4, center.getZ() >> 4)) continue;
            SettlementGenerator.Lot lot = s.lot();
            int radius = Math.max(lot.design().width, lot.design().depth) / 2;
            int workers = sendWorkers(world, center, radius);
            if (workers == 0) continue; // nothing is built without a crew on site
            s.progress = SettlementGenerator.placeCells(world, lot, s.progress, workers * 4);
            markDirty();
            if (s.progress >= lot.design().blocks.size()) {
                SettlementGenerator.finish(world, lot);
                putToolsAway(world, center);
                it.remove();
                for (ServerPlayerEntity p : world.getPlayers()) {
                    if (p.getBlockPos().isWithinDistance(center, 160)) p.sendMessage(Text.literal("The crew finished the " + s.type.replace('_', ' ') + "."), false);
                }
            }
        }
    }

    private void tickChecks(ServerWorld world) {
        Set<UUID> busy = new HashSet<>();
        active.forEach(c -> busy.add(c.worker));
        while (!waiting.isEmpty() && active.size() < 8) {
            Check c = waiting.peek();
            VillagerEntityMCA worker = adults(world, c.target, 96).stream()
                    .filter(v -> !busy.contains(v.getUuid())).findFirst().orElse(null);
            if (worker == null) {
                if (!active.isEmpty()) break;
                waiting.poll();
                report(world, c, "No villager is close enough to check the " + c.label);
                continue;
            }
            waiting.poll();
            c.worker = worker.getUuid();
            c.deadline = world.getTime() + 1200;
            busy.add(c.worker);
            active.add(c);
        }
        for (Iterator<Check> it = active.iterator(); it.hasNext(); ) {
            Check c = it.next();
            if (!(world.getEntity(c.worker) instanceof VillagerEntityMCA v) || !v.isAlive() || world.getTime() > c.deadline) {
                report(world, c, "A villager could not reach the " + c.label);
                it.remove();
            } else if (v.getBlockPos().isWithinDistance(c.target, 9)) {
                report(world, c, v.getName().getString() + " checked the " + c.label + ": "
                        + (c.abandoned ? "abandoned and run down" : "empty, nobody lives or is working there"));
                it.remove();
            } else {
                walk(v, c.target);
            }
        }
    }

    private void report(ServerWorld world, Check c, String message) {
        if (!(world.getPlayerByUuid(c.player) instanceof ServerPlayerEntity player)) return;
        String spot = c.target.getX() + " " + c.target.getZ();
        String command = c.abandoned ? "/mca-admin renovate " + spot : "/mca-admin movein " + spot;
        String label = c.abandoned ? " [RENOVATE]" : isHome(c.label) ? " [MOVE IN A FAMILY]" : "";
        Text button = Text.literal(label).setStyle(Style.EMPTY.withColor(Formatting.GREEN)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command)));
        player.sendMessage(Text.literal(message + " (" + spot + ")").append(button), false);
    }

    private static boolean isHome(String label) {
        return label.equals("house") || label.equals("big house") || label.equals("apartment");
    }

    /** Moves two new adults into the empty home nearest to the given column. */
    public static boolean moveIn(ServerWorld world, int x, int z) {
        for (Village village : VillageManager.get(world)) {
            for (Building b : village.getBuildings().values()) {
                BlockPos c = b.getCenter();
                if (!isHome(b.getType().replace('_', ' ')) || Math.abs(c.getX() - x) > 3 || Math.abs(c.getZ() - z) > 3) continue;
                if (!village.getResidents(b.getId()).isEmpty()) return false;
                BlockPos floor = new BlockPos(c.getX(), b.getPos0().getY(), c.getZ());
                while (!world.getBlockState(floor).isAir() && floor.getY() < b.getPos1().getY()) floor = floor.up();
                for (int i = 0; i < 2; i++) {
                    VillagerFactory.newVillager(world).withPosition(floor).withAge(0).spawn(SpawnReason.STRUCTURE);
                }
                return true;
            }
        }
        return false;
    }
}
