package net.mca.server.world.data;

import net.mca.server.world.settlement.SettlementGenerator;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;

/** Server-owned settlement growth and staged, player-approved redevelopment. */
public final class VillageDevelopmentManager {
    private static final long RETRY_INTERVAL = 24_000L;
    private static final long PROJECT_INTERVAL = 168_000L;
    private static final int TOWN_POPULATION = 8;
    private static final int CITY_POPULATION = 30;

    private VillageDevelopmentManager() {}

    static void tick(Village village, ServerWorld world, long time) {
        tickRedevelopment(village, world, time);
        if (village.getPopulation() < TOWN_POPULATION) return;
        if (village.getRedevelopmentStage() == 0 && village.getGeneratedDevelopmentLevel() >= 3
                && time - village.getLastRedevelopmentProposal() >= PROJECT_INTERVAL) {
            proposeRedevelopment(village, world, time);
        }
        if (village.getRedevelopmentStage() != 0) return;
        if (time - village.getLastDevelopmentAttempt() < RETRY_INTERVAL) return;
        BlockPos villageCenter = new BlockPos(village.getCenter());
        BlockPos center = new BlockPos(village.getBox().getMaxX() + 12, villageCenter.getY(), villageCenter.getZ());
        if (!isLoaded(world, center.getX(), center.getZ())) return;
        village.setLastDevelopmentAttempt(time);
        if (SettlementGenerator.isBusy(world)) return;
        int level = village.getGeneratedDevelopmentLevel();
        if (level == 0 && SettlementGenerator.expand(world, center, "house", "pizzeria")) {
            village.setGeneratedDevelopmentLevel(1);
        } else if (level == 1 && SettlementGenerator.expand(world, center, "commercial_space", "bakery")) {
            village.setGeneratedDevelopmentLevel(2);
        } else if (level == 2 && village.getPopulation() >= CITY_POPULATION
                && SettlementGenerator.expand(world, center, "office_space", "courthouse")) {
            village.setGeneratedDevelopmentLevel(3);
        }
    }

    private static void proposeRedevelopment(Village village, ServerWorld world, long time) {
        village.setLastRedevelopmentProposal(time);
        int x = village.getBox().getMaxX() + 38;
        int z = village.getCenter().getZ();
        BlockPos center = new BlockPos(x, world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, x, z) - 1, z);
        if (!isVacantParcel(world, center, 9)) return;
        village.setRedevelopment(1, center, time, 0);
        Text message = Text.literal("A space is awaiting development in " + village.getName() + ". A vacant parcel has been identified for a new commercial building. Approve the project?")
                .formatted(Formatting.GOLD);
        Text yes = Text.literal(" [APPROVE] ").setStyle(Style.EMPTY.withColor(Formatting.GREEN)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/mca development approve " + village.getId())));
        Text no = Text.literal(" [REJECT]").setStyle(Style.EMPTY.withColor(Formatting.RED)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/mca development reject " + village.getId())));
        for (ServerPlayerEntity player : world.getPlayers()) {
            if (player.getBlockPos().isWithinDistance(center, 160)) player.sendMessage(Text.empty().append(message).append(yes).append(no), false);
        }
    }

    public static boolean decide(Village village, ServerPlayerEntity player, boolean approve, boolean rezoning) {
        int expected = rezoning ? 3 : 1;
        if (village.getRedevelopmentStage() != expected) return false;
        if (!approve) {
            if (rezoning) removeFence(village.getWorld(), village.getRedevelopmentCenter(), 5);
            village.setRedevelopment(0, BlockPos.ORIGIN, 0L, 0);
            player.sendMessage(Text.literal("The redevelopment proposal was rejected. The site will be left untouched."), false);
            return true;
        }
        village.setRedevelopment(rezoning ? 4 : 2, village.getRedevelopmentCenter(), village.getWorld().getTime() + village.getId(), village.getRedevelopmentBuildProgress());
        player.sendMessage(Text.literal(rezoning ? "Rezoning approved. The expanded site will now be prepared." : "Development approved. The site will be fenced off before demolition begins."), false);
        return true;
    }

    private static void tickRedevelopment(Village village, ServerWorld world, long time) {
        int stage = village.getRedevelopmentStage();
        if (stage == 0 || stage == 1 || stage == 3) return;
        BlockPos center = village.getRedevelopmentCenter();
        if (!isLoaded(world, center.getX(), center.getZ())) return;
        long elapsed = time - village.getRedevelopmentStarted();
        if (stage == 2) {
            fenceSite(world, center, 5);
            if (elapsed >= 1_200L) {
                clearParcel(world, center, 5);
                village.setRedevelopment(3, center, time, 0);
                notifyRezoning(world, center, village.getId());
            }
        } else if (stage == 4) {
            removeFence(world, center, 5);
            fenceSite(world, center, 13);
            if (elapsed >= 1_200L) {
                clearParcel(world, center, 13);
                village.setRedevelopment(5, center, time, 0);
                notifyNearby(world, center, Text.literal("Rezoned land has been cleared. Construction crews are beginning the new building."), null, null, null);
            }
        } else if (stage == 5 && elapsed >= 1_200L) {
            int progress = village.getRedevelopmentBuildProgress() + 1;
            buildNextStage(world, center, progress);
            if (progress >= 5) {
                removeFence(world, center, 13);
                village.setRedevelopment(0, BlockPos.ORIGIN, 0L, 0);
                notifyNearby(world, center, Text.literal("The new development is complete in " + village.getName() + "."), null, null, null);
            } else {
                village.setRedevelopment(5, center, time, progress);
                notifyNearby(world, center, Text.literal("Construction progress: " + (progress * 20) + "% complete."), null, null, null);
            }
        }
    }


    private static void notifyRezoning(ServerWorld world, BlockPos center, int villageId) {
        Text prompt = Text.literal("The first site has been cleared. The planning office requests approval to rezone the surrounding area before construction.").formatted(Formatting.GOLD);
        Text yes = Text.literal(" [APPROVE REZONING] ").setStyle(Style.EMPTY.withColor(Formatting.GREEN)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/mca development rezone " + villageId)));
        Text no = Text.literal(" [REJECT]").setStyle(Style.EMPTY.withColor(Formatting.RED)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/mca development rejectRezone " + villageId)));
        for (ServerPlayerEntity player : world.getPlayers()) if (player.getBlockPos().isWithinDistance(center, 160)) {
            player.sendMessage(Text.empty().append(prompt).append(yes).append(no), false);
        }
    }

    private static void removeFence(ServerWorld world, BlockPos center, int radius) {
        int y = center.getY() + 1;
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
            if (Math.abs(x) != radius && Math.abs(z) != radius) continue;
            BlockPos p = new BlockPos(center.getX() + x, y, center.getZ() + z);
            if (world.getBlockState(p).isOf(Blocks.OAK_FENCE)) world.setBlockState(p, Blocks.AIR.getDefaultState(), 3);
        }
    }

    private static void notifyNearby(ServerWorld world, BlockPos center, Text message, String command, String label, Formatting color) {
        Text out = message;
        if (command != null) out = out.copy().append(Text.literal(label).setStyle(Style.EMPTY.withColor(color).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))));
        for (ServerPlayerEntity player : world.getPlayers()) if (player.getBlockPos().isWithinDistance(center, 160)) player.sendMessage(out, false);
    }

    private static void fenceSite(ServerWorld world, BlockPos center, int radius) {
        int y = center.getY() + 1;
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
            if (Math.abs(x) != radius && Math.abs(z) != radius) continue;
            BlockPos p = new BlockPos(center.getX() + x, y, center.getZ() + z);
            if (isLoaded(world, p.getX(), p.getZ())) world.setBlockState(p, Blocks.OAK_FENCE.getDefaultState(), 3);
        }
    }

    private static void clearParcel(ServerWorld world, BlockPos center, int radius) {
        int baseY = center.getY();
        for (int x = -radius + 1; x < radius; x++) for (int z = -radius + 1; z < radius; z++) {
            int wx = center.getX() + x, wz = center.getZ() + z;
            if (!isLoaded(world, wx, wz)) continue;
            int y = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, wx, wz) - 1;
            if (Math.abs(y - baseY) > 1) continue;
            BlockPos ground = new BlockPos(wx, y, wz);
            if (isNaturalSurface(world, wx, wz, y)) {
                world.setBlockState(ground, Blocks.DIRT.getDefaultState(), 3);
                for (int h = 1; h <= 5; h++) if (world.getBlockState(ground.up(h)).isReplaceable()) world.setBlockState(ground.up(h), Blocks.AIR.getDefaultState(), 3);
            }
        }
    }

    private static void buildNextStage(ServerWorld world, BlockPos center, int progress) {
        int y = center.getY();
        if (progress == 1) {
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) world.setBlockState(new BlockPos(center.getX()+x,y+1,center.getZ()+z), Blocks.STONE_BRICKS.getDefaultState(), 3);
        } else if (progress == 2 || progress == 3) {
            int height = progress == 2 ? 3 : 6;
            for (int yy = 1; yy <= height; yy++) for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                boolean wall = x == -4 || x == 4 || z == -4 || z == 4;
                if (wall && yy <= height) world.setBlockState(new BlockPos(center.getX()+x,y+yy,center.getZ()+z), (yy % 2 == 0 ? Blocks.BRICKS : Blocks.TERRACOTTA).getDefaultState(), 3);
            }
        } else if (progress == 4) {
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) world.setBlockState(new BlockPos(center.getX()+x,y+7,center.getZ()+z), Blocks.STONE_BRICK_SLAB.getDefaultState(), 3);
            world.setBlockState(new BlockPos(center.getX(),y+1,center.getZ()), Blocks.CRAFTING_TABLE.getDefaultState(), 3);
        } else if (progress == 5) {
            // Finish as a proper, registrable commercial building in place of the construction shell.
            SettlementGenerator.placeSingle(world, "commercial_space", new BlockPos(center.getX() - 4, y, center.getZ() - 4));
        }
    }

    private static boolean isVacantParcel(ServerWorld world, BlockPos center, int radius) {
        int baseY = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, center.getX(), center.getZ()) - 1;
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
            int wx = center.getX()+x, wz = center.getZ()+z;
            if (!isLoaded(world, wx, wz)) return false;
            int y = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, wx, wz)-1;
            if (Math.abs(y-baseY)>1 || !isNaturalSurface(world,wx,wz,y)) return false;
        }
        return true;
    }

    /** Test command entry point: lays out a settlement starting at the given north-west corner. */
    public static int spawnTestSettlement(ServerWorld world, BlockPos corner, boolean city) {
        return SettlementGenerator.generate(world, corner, city);
    }

    /** isChunkLoaded takes chunk coordinates, not block coordinates. */
    private static boolean isLoaded(ServerWorld world, int x, int z) {
        return world.isChunkLoaded(x >> 4, z >> 4);
    }

    private static boolean isNaturalSurface(ServerWorld world,int x,int z,int y){Block b=world.getBlockState(new BlockPos(x,y,z)).getBlock();return b==Blocks.GRASS_BLOCK||b==Blocks.DIRT||b==Blocks.COARSE_DIRT||b==Blocks.PODZOL||b==Blocks.MYCELIUM||b==Blocks.ROOTED_DIRT;}
}
