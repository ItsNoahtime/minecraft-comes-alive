package net.mca.server.world.settlement;

import net.mca.Config;
import net.mca.MCA;
import net.mca.server.world.data.VillageManager;
import net.mca.util.WorldUtils;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.PersistentState;
import net.minecraft.world.World;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/**
 * Makes towns and cities appear in newly explored country. The map is divided into square regions;
 * the world seed decides which regions hold a settlement, and each region is only ever tried once.
 */
public final class SettlementSpawner extends PersistentState {
    private static final double TOWN_CHANCE = 0.30;
    private static final double CITY_CHANCE = 0.15;
    private static final double SUBURB_CHANCE = 0.35;
    private static final int MIN_DISTANCE = 90;
    private static final int MAX_DISTANCE = 230;

    private final Set<Long> handled = new HashSet<>();

    private SettlementSpawner() {}

    private static SettlementSpawner load(NbtCompound nbt) {
        SettlementSpawner state = new SettlementSpawner();
        for (long region : nbt.getLongArray("handled")) state.handled.add(region);
        return state;
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        nbt.putLongArray("handled", handled.stream().mapToLong(Long::longValue).toArray());
        return nbt;
    }

    public static void tick(ServerWorld world) {
        if (!Config.getInstance().naturalSettlements || world.getRegistryKey() != World.OVERWORLD) return;
        if (world.getTime() % 100 != 0 || SettlementGenerator.isBusy(world)) return;
        SettlementSpawner state = WorldUtils.loadData(world, SettlementSpawner::load, w -> new SettlementSpawner(), "mca_settlements");
        int spacing = Math.max(320, Config.getInstance().settlementSpacing);

        for (ServerPlayerEntity player : world.getPlayers()) {
            if (player.isSpectator()) continue;
            int rx = Math.floorDiv(player.getBlockX(), spacing);
            int rz = Math.floorDiv(player.getBlockZ(), spacing);
            for (int x = rx - 1; x <= rx + 1; x++) for (int z = rz - 1; z <= rz + 1; z++) {
                if (state.attempt(world, player, x, z, spacing)) return; // at most one per pass
            }
        }
    }

    private boolean attempt(ServerWorld world, ServerPlayerEntity player, int rx, int rz, int spacing) {
        long region = ((long)rx << 32) ^ (rz & 0xffffffffL);
        if (handled.contains(region)) return false;

        Random random = new Random(world.getSeed() ^ (rx * 341873128712L) ^ (rz * 132897987541L));
        double roll = random.nextDouble();
        int x = rx * spacing + 80 + random.nextInt(spacing - 160);
        int z = rz * spacing + 80 + random.nextInt(spacing - 160);
        double distance = Math.hypot(player.getX() - x, player.getZ() - z);
        if (distance < MIN_DISTANCE || distance > MAX_DISTANCE) return false;
        // Don't raise buildings right next to anyone else either.
        for (ServerPlayerEntity other : world.getPlayers()) {
            if (Math.hypot(other.getX() - x, other.getZ() - z) < MIN_DISTANCE) return false;
        }

        handled.add(region);
        markDirty();
        if (roll >= TOWN_CHANCE + CITY_CHANCE + SUBURB_CHANCE) return false;
        boolean suburb = roll >= TOWN_CHANCE + CITY_CHANCE;
        boolean city = !suburb && roll >= TOWN_CHANCE;

        // Leave lived-in land and existing villages alone.
        if (world.getChunk(x >> 4, z >> 4).getInhabitedTime() > 12_000L) return false;
        if (VillageManager.get(world).findNearestVillage(new BlockPos(x, world.getSeaLevel(), z), 192).isPresent()) return false;
        if (Math.hypot(world.getSpawnPos().getX() - x, world.getSpawnPos().getZ() - z) < 96) return false;

        int[] size = SettlementGenerator.footprint(city);
        BlockPos corner = new BlockPos(x - size[0] / 2, 0, z - size[1] / 2);
        int built = suburb ? SettlementGenerator.generateSuburb(world, corner) : SettlementGenerator.generate(world, corner, city);
        if (built > 0) MCA.LOGGER.info("A new {} with {} buildings appeared near {}, {}", suburb ? "suburb" : city ? "city" : "town", built, x, z);
        return built > 0;
    }
}
