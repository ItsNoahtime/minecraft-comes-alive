package net.mca.server.world.data;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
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
        if (!world.isChunkLoaded(new ChunkPos(center).toLong())) return;
        village.setLastDevelopmentAttempt(time);
        int level = village.getGeneratedDevelopmentLevel();
        if (level == 0 && buildTownStreet(world, center)) {
            village.setGeneratedDevelopmentLevel(1);
        } else if (level == 1) {
            BlockPos anchor = buildCommercialBuilding(world, center);
            if (anchor != null) { village.setGeneratedDevelopmentLevel(2); VillageManager.get(world).reportBuilding(anchor); }
        } else if (level == 2 && village.getPopulation() >= CITY_POPULATION) {
            BlockPos anchor = buildOfficeTower(world, center);
            if (anchor != null) { village.setGeneratedDevelopmentLevel(3); VillageManager.get(world).reportBuilding(anchor); }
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
        if (!world.isChunkLoaded(new ChunkPos(center).toLong())) return;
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
            if (world.isChunkLoaded(new ChunkPos(p).toLong())) world.setBlockState(p, Blocks.OAK_FENCE.getDefaultState(), 3);
        }
    }

    private static void clearParcel(ServerWorld world, BlockPos center, int radius) {
        int baseY = center.getY();
        for (int x = -radius + 1; x < radius; x++) for (int z = -radius + 1; z < radius; z++) {
            int wx = center.getX() + x, wz = center.getZ() + z;
            if (!world.isChunkLoaded(new ChunkPos(wx, wz).toLong())) continue;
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
            for (int x : new int[]{-4, 4}) for (int z : new int[]{-1, 2})
                world.setBlockState(new BlockPos(center.getX()+x,y+2,center.getZ()+z), Blocks.GLASS_PANE.getDefaultState(), 3);
            for (int z : new int[]{-4, 4}) for (int x : new int[]{-1, 2})
                world.setBlockState(new BlockPos(center.getX()+x,y+2,center.getZ()+z), Blocks.GLASS_PANE.getDefaultState(), 3);
        }
    }

    private static boolean isVacantParcel(ServerWorld world, BlockPos center, int radius) {
        int baseY = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, center.getX(), center.getZ()) - 1;
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
            int wx = center.getX()+x, wz = center.getZ()+z;
            if (!world.isChunkLoaded(new ChunkPos(wx,wz).toLong())) return false;
            int y = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, wx, wz)-1;
            if (Math.abs(y-baseY)>1 || !isNaturalSurface(world,wx,wz,y)) return false;
        }
        return true;
    }

    /** Builds an 11-block-wide road corridor. Water crossings become raised, supported bridges. */
    private static boolean buildTownStreet(ServerWorld world, BlockPos center) {
        final int minZ = -12, maxZ = 20;
        int baseY = world.getTopY(Heightmap.Type.WORLD_SURFACE, center.getX(), center.getZ()) - 1;
        if (!isNaturalSurface(world, center.getX(), center.getZ(), baseY)) return false;
        boolean[] bridgeRows = new boolean[maxZ - minZ + 1];
        int waterRows = 0;
        for (int z = minZ; z <= maxZ; z++) {
            boolean rowHasWater = false;
            for (int x = -5; x <= 5; x++) {
                int wx = center.getX() + x, wz = center.getZ() + z;
                if (!world.isChunkLoaded(new ChunkPos(wx, wz).toLong())) return false;
                int surfaceY = world.getTopY(Heightmap.Type.WORLD_SURFACE, wx, wz) - 1;
                boolean water = world.getBlockState(new BlockPos(wx, surfaceY, wz)).getFluidState().isIn(FluidTags.WATER);
                if (water) {
                    rowHasWater = true;
                    int depth = 0;
                    for (int y = surfaceY; y >= baseY - 16; y--) {
                        if (!world.getBlockState(new BlockPos(wx, y, wz)).getFluidState().isIn(FluidTags.WATER)) break;
                        depth++;
                    }
                    if (depth > 16) return false;
                } else if (!isNaturalSurface(world, wx, wz, surfaceY)
                        || (rowHasWater && surfaceY != baseY)
                        || (!rowHasWater && Math.abs(surfaceY - baseY) > 1)) {
                    return false;
                }
            }
            bridgeRows[z - minZ] = rowHasWater;
            if (rowHasWater) waterRows++;
        }
        // A bridge must connect to land at both ends and cannot become an accidental causeway.
        if (waterRows > 0 && (bridgeRows[0] || bridgeRows[bridgeRows.length - 1])) return false;
        if (waterRows > 24) return false;

        for (int z = minZ; z <= maxZ; z++) {
            boolean bridge = bridgeRows[z - minZ];
            for (int x = -5; x <= 5; x++) {
                int wx = center.getX() + x, wz = center.getZ() + z;
                int surfaceY = world.getTopY(Heightmap.Type.WORLD_SURFACE, wx, wz) - 1;
                int deckY = bridge ? baseY : surfaceY;
                if (bridge) {
                    // Clear only the water column above the riverbed; leave the riverbed intact.
                    for (int y = surfaceY; y > deckY; y--) {
                        BlockPos waterPos = new BlockPos(wx, y, wz);
                        if (world.getBlockState(waterPos).getFluidState().isIn(FluidTags.WATER))
                            world.setBlockState(waterPos, Blocks.AIR.getDefaultState(), 3);
                    }
                    // Stone piers at the outside edges and center support the crossing.
                    if ((z % 4 == 0) && (x == -5 || x == 0 || x == 5)) {
                        for (int y = deckY - 1; y > Math.max(world.getBottomY(), deckY - 17); y--) {
                            BlockPos support = new BlockPos(wx, y, wz);
                            if (!world.getBlockState(support).getFluidState().isIn(FluidTags.WATER)) break;
                            world.setBlockState(support, Blocks.STONE_BRICKS.getDefaultState(), 3);
                        }
                    }
                }
                BlockPos road = new BlockPos(wx, deckY, wz);
                world.setBlockState(road, (x >= -2 && x <= 2 ? Blocks.STONE_SLAB : Blocks.SMOOTH_STONE).getDefaultState(), 3);
            }
        }
        return true;
    }

    /** Test command entry point: creates the same road and registered buildings used by automatic growth. */
    public static boolean spawnTestSettlement(ServerWorld world, BlockPos origin, boolean city) {
        BlockPos center = origin.add(0, 0, 0);
        // Validate all building footprints before placing the road or any structure.
        if (!isBuildableFootprint(world, center.getX() + 10, center.getZ() + 7, 5)) return false;
        if (city && !isBuildableFootprint(world, center.getX() + 20, center.getZ() + 7, 7)) return false;
        if (!buildTownStreet(world, center)) return false;
        BlockPos commercial = buildCommercialBuilding(world, center);
        if (commercial == null) return false;
        VillageManager.get(world).reportBuilding(commercial);
        if (city) {
            BlockPos tower = buildOfficeTower(world, center);
            if (tower == null) return false;
            VillageManager.get(world).reportBuilding(tower);
        }
        return true;
    }

    private static boolean isBuildableFootprint(ServerWorld world, int x0, int z0, int size) {
        int ground = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, x0, z0) - 1;
        for (int x = 0; x < size; x++) for (int z = 0; z < size; z++) {
            int wx = x0 + x, wz = z0 + z;
            if (!world.isChunkLoaded(new ChunkPos(wx, wz).toLong())) return false;
            int y = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, wx, wz) - 1;
            if (y != ground || !isNaturalSurface(world, wx, wz, y)) return false;
        }
        return true;
    }

    private static BlockPos buildCommercialBuilding(ServerWorld world, BlockPos center) {
        int x0=center.getX()+10,z0=center.getZ()+7,ground=world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES,x0,z0)-1;
        for(int x=0;x<5;x++)for(int z=0;z<5;z++){int wx=x0+x,wz=z0+z;if(!world.isChunkLoaded(new ChunkPos(wx,wz).toLong())||world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES,wx,wz)-1!=ground||!isNaturalSurface(world,wx,wz,ground))return null;}
        boolean platform=(Math.abs(villageSeed(center))&1)==0;int floorY=ground+(platform?1:0);
        for(int x=0;x<5;x++)for(int z=0;z<5;z++)world.setBlockState(new BlockPos(x0+x,floorY,z0+z),(platform?Blocks.SMOOTH_STONE:Blocks.STONE_BRICKS).getDefaultState(),3);
        for(int y=1;y<=3;y++)for(int x=0;x<5;x++)for(int z=0;z<5;z++){boolean wall=x==0||x==4||z==0||z==4;if(wall)world.setBlockState(new BlockPos(x0+x,floorY+y,z0+z),(y==1?Blocks.BRICKS:y==2?Blocks.TERRACOTTA:Blocks.SMOOTH_STONE).getDefaultState(),3);else world.setBlockState(new BlockPos(x0+x,floorY+y,z0+z),Blocks.AIR.getDefaultState(),3);}
        for(int x=0;x<5;x++)for(int z=0;z<5;z++)world.setBlockState(new BlockPos(x0+x,floorY+4,z0+z),Blocks.STONE_BRICK_SLAB.getDefaultState(),3);
        world.setBlockState(new BlockPos(x0+1,floorY+1,z0+1),Blocks.SMOKER.getDefaultState(),3);world.setBlockState(new BlockPos(x0+2,floorY+1,z0+1),Blocks.BARREL.getDefaultState(),3);world.setBlockState(new BlockPos(x0+3,floorY+1,z0+1),Blocks.CRAFTING_TABLE.getDefaultState(),3);world.setBlockState(new BlockPos(x0+2,floorY+1,z0+3),Blocks.CAMPFIRE.getDefaultState(),3);
        return new BlockPos(x0+1,floorY+1,z0+1);
    }

    private static BlockPos buildOfficeTower(ServerWorld world, BlockPos center) {
        int x0=center.getX()+20,z0=center.getZ()+7,ground=world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES,x0,z0)-1;
        for(int x=0;x<7;x++)for(int z=0;z<7;z++){int wx=x0+x,wz=z0+z;if(!world.isChunkLoaded(new ChunkPos(wx,wz).toLong())||world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES,wx,wz)-1!=ground||!isNaturalSurface(world,wx,wz,ground))return null;}
        for(int x=0;x<7;x++)for(int z=0;z<7;z++)world.setBlockState(new BlockPos(x0+x,ground,z0+z),Blocks.SMOOTH_STONE.getDefaultState(),3);
        for(int floor=0;floor<5;floor++){int y0=ground+1+floor*4;for(int y=0;y<4;y++)for(int x=0;x<7;x++)for(int z=0;z<7;z++){boolean wall=x==0||x==6||z==0||z==6;if(wall&&y<3)world.setBlockState(new BlockPos(x0+x,y0+y,z0+z),(floor%2==0?Blocks.BRICKS:Blocks.TERRACOTTA).getDefaultState(),3);else if(y<3)world.setBlockState(new BlockPos(x0+x,y0+y,z0+z),Blocks.AIR.getDefaultState(),3);}for(int x=0;x<7;x++)for(int z=0;z<7;z++)world.setBlockState(new BlockPos(x0+x,y0+3,z0+z),(floor==4?Blocks.SMOOTH_STONE:Blocks.STONE_BRICK_SLAB).getDefaultState(),3);}
        world.setBlockState(new BlockPos(x0+3,ground+1,z0+3),Blocks.LECTERN.getDefaultState(),3);world.setBlockState(new BlockPos(x0+2,ground+1,z0+3),Blocks.BOOKSHELF.getDefaultState(),3);world.setBlockState(new BlockPos(x0+4,ground+1,z0+3),Blocks.BOOKSHELF.getDefaultState(),3);world.setBlockState(new BlockPos(x0+3,ground+2,z0+3),Blocks.OAK_SIGN.getDefaultState(),3);return new BlockPos(x0+3,ground+1,z0+3);
    }

    private static boolean isNaturalSurface(ServerWorld world,int x,int z,int y){Block b=world.getBlockState(new BlockPos(x,y,z)).getBlock();return b==Blocks.GRASS_BLOCK||b==Blocks.DIRT||b==Blocks.COARSE_DIRT||b==Blocks.PODZOL||b==Blocks.MYCELIUM||b==Blocks.ROOTED_DIRT;}
    private static long villageSeed(BlockPos p){return ((long)p.getX()*341873128712L)^((long)p.getZ()*132897987541L);}
}
