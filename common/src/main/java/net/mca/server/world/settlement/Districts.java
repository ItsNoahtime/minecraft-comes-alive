package net.mca.server.world.settlement;

import net.mca.entity.VillagerFactory;
import net.mca.server.world.data.VillageManager;
import net.minecraft.block.enums.DoorHinge;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.*;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.DirectionProperty;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.DyeColor;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.*;

/** Named megatropolis districts: signage and the themed restaurants of the tourist strip. */
final class Districts {
    static final int WIDTH = 17, DEPTH = 12;

    private record Theme(Block wall, Block trim, Block floor, Block glass, Block feature, Block accent, DyeColor color) {}

    private static final Theme[] THEMES = {
            new Theme(Blocks.DARK_OAK_PLANKS, Blocks.STRIPPED_SPRUCE_LOG, Blocks.SPRUCE_PLANKS, Blocks.GLASS, Blocks.BARREL, Blocks.GOLD_BLOCK, DyeColor.YELLOW), // pirate
            new Theme(Blocks.MOSSY_STONE_BRICKS, Blocks.JUNGLE_LOG, Blocks.JUNGLE_PLANKS, Blocks.GREEN_STAINED_GLASS, Blocks.MELON, Blocks.MOSS_BLOCK, DyeColor.LIME), // jungle
            new Theme(Blocks.BLACK_CONCRETE, Blocks.IRON_BLOCK, Blocks.GRAY_CONCRETE, Blocks.PURPLE_STAINED_GLASS, Blocks.SEA_LANTERN, Blocks.PURPLE_CONCRETE, DyeColor.MAGENTA), // space
            new Theme(Blocks.WHITE_CONCRETE, Blocks.STRIPPED_CHERRY_LOG, Blocks.CHERRY_PLANKS, Blocks.PINK_STAINED_GLASS, Blocks.PINK_WOOL, Blocks.RED_CONCRETE, DyeColor.PINK), // sakura
            new Theme(Blocks.RED_CONCRETE, Blocks.QUARTZ_BLOCK, Blocks.QUARTZ_BLOCK, Blocks.LIGHT_BLUE_STAINED_GLASS, Blocks.JUKEBOX, Blocks.CYAN_CONCRETE, DyeColor.LIGHT_BLUE), // diner
            new Theme(Blocks.ORANGE_TERRACOTTA, Blocks.YELLOW_TERRACOTTA, Blocks.ACACIA_PLANKS, Blocks.ORANGE_STAINED_GLASS, Blocks.PUMPKIN, Blocks.LIME_WOOL, DyeColor.ORANGE), // cantina
            new Theme(Blocks.BRICKS, Blocks.SMOOTH_SANDSTONE, Blocks.POLISHED_GRANITE, Blocks.GLASS, Blocks.BOOKSHELF, Blocks.GREEN_CONCRETE, DyeColor.GREEN), // italian
            new Theme(Blocks.STRIPPED_OAK_LOG, Blocks.SPRUCE_LOG, Blocks.OAK_PLANKS, Blocks.BROWN_STAINED_GLASS, Blocks.HAY_BLOCK, Blocks.BROWN_TERRACOTTA, DyeColor.ORANGE), // saloon
            new Theme(Blocks.PRISMARINE_BRICKS, Blocks.DARK_PRISMARINE, Blocks.PRISMARINE, Blocks.BLUE_STAINED_GLASS, Blocks.LAPIS_BLOCK, Blocks.BLUE_CONCRETE, DyeColor.CYAN), // underwater
    };

    /** Two names per theme, in theme order; each fits across the front. */
    static final String[] NAMES = {"THE BLACK SAIL", "JUNGLE BITES", "ORBIT GRILL", "SAKURA HOUSE", "ROCKET DINER", "CASA CACTUS",
            "BELLA NAPOLI", "DUSTY SPUR", "CORAL COVE", "RUM HARBOR", "TIKI TEMPLE", "MOON NOODLES", "BLOSSOM TEA", "SODA STAR",
            "EL SOMBRERO", "PASTA PIAZZA", "GOLD RUSH BBQ", "DEEP BLUE"};

    private Districts() {}

    // ---------------------------------------------------------------- signs

    private static List<Identifier> neonBlocks() {
        return Registries.BLOCK.getIds().stream().filter(id -> id.getNamespace().startsWith("neoncraft")).sorted().toList();
    }

    /** Finds a NeonCraft block for one letter, preferring the wanted color. Null if the mod has none. */
    private static Block neon(List<Identifier> ids, char letter, DyeColor color) {
        String c = String.valueOf(Character.toLowerCase(letter));
        Identifier best = null;
        int bestScore = -1;
        for (Identifier id : ids) {
            String path = id.getPath();
            List<String> words = Arrays.asList(path.split("_"));
            if (!words.contains(c) && !path.matches(".*(neon|letter|light)_?" + c)) continue;
            int score = path.contains(color.getName()) ? 2 : path.contains("white") ? 1 : 0;
            if (score > bestScore) { best = id; bestScore = score; }
        }
        return best == null ? null : Registries.BLOCK.get(best);
    }

    static boolean neonAvailable() {
        List<Identifier> ids = neonBlocks();
        return "ABCDEFGHIJKLMNOPQRSTUVWXYZ".chars().allMatch(c -> neon(ids, (char) c, DyeColor.WHITE) != null);
    }

    private static BlockState facing(BlockState state, Direction face) {
        for (DirectionProperty p : new DirectionProperty[]{Properties.HORIZONTAL_FACING, Properties.FACING}) {
            if (state.contains(p)) return state.with(p, face);
        }
        return state;
    }

    /** Writes text on a wall: neon letters if available, else a glowing sign. middle is the air block in front of the wall. */
    static void sign(ServerWorld world, BlockPos middle, Direction face, String text, DyeColor color) {
        List<Identifier> ids = neonBlocks();
        Direction reading = face.rotateYCounterclockwise(); // the viewer's left-to-right
        boolean spellable = text.replace(" ", "").chars().allMatch(c -> neon(ids, (char) c, color) != null);
        if (spellable) {
            BlockPos start = middle.offset(reading, -(text.length() / 2));
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) == ' ') continue;
                SettlementGenerator.set(world, start.offset(reading, i), facing(neon(ids, text.charAt(i), color).getDefaultState(), face));
            }
            return;
        }
        SettlementGenerator.set(world, middle, facing(Blocks.DARK_OAK_WALL_SIGN.getDefaultState(), face));
        if (world.getBlockEntity(middle) instanceof SignBlockEntity entity) {
            int split = text.length() > 14 ? text.lastIndexOf(' ') : -1;
            var written = entity.getFrontText().withGlowing(true).withColor(color)
                    .withMessage(1, Text.literal(split < 0 ? text : text.substring(0, split)));
            if (split >= 0) written = written.withMessage(2, Text.literal(text.substring(split + 1)));
            entity.setText(written, true);
            entity.markDirty();
            world.updateListeners(middle, entity.getCachedState(), entity.getCachedState(), Block.NOTIFY_ALL);
        }
    }

    /** A free-standing board naming a district, readable from the north. */
    static void board(ServerWorld world, BlockPos base, String name) {
        int half = name.length() / 2 + 1;
        for (int dx = -half; dx <= half; dx++) {
            for (int y = 1; y <= 5; y++) {
                boolean solid = y >= 4 || Math.abs(dx) == half;
                if (solid) SettlementGenerator.set(world, base.add(dx, y, 0), Blocks.BLACK_CONCRETE.getDefaultState());
            }
        }
        sign(world, base.add(0, 4, -1), Direction.NORTH, name, DyeColor.WHITE);
    }

    // ---------------------------------------------------------------- restaurants

    /** x, z are the north-west corner; front is NORTH or SOUTH. */
    static void restaurant(ServerWorld world, int x0, int y, int z0, Direction front, int index) {
        Theme t = THEMES[index % THEMES.length];
        boolean north = front == Direction.NORTH;
        for (int dx = 0; dx < WIDTH; dx++) for (int d = 0; d < DEPTH; d++) {
            // d counts from the front wall towards the back.
            int z = north ? z0 + d : z0 + DEPTH - 1 - d;
            boolean side = dx == 0 || dx == WIDTH - 1, face = d == 0, back = d == DEPTH - 1;
            for (int h = 0; h <= 7; h++) {
                Block block = Blocks.AIR;
                if (h == 0) block = t.floor;
                else if (h == 7) block = side || face || back ? t.accent : Blocks.AIR;
                else if (h == 6) block = t.trim;
                else if (side || face || back) {
                    boolean window = h >= 2 && h <= 3 && (face || side) && dx % 4 != 0 && d % 4 != 0;
                    block = (side || back) && (face || back) ? t.trim : window ? t.glass : h == 5 && face ? Blocks.BLACK_CONCRETE : t.wall;
                    if (face && h <= 3 && (dx == 7 || dx == 8)) block = Blocks.AIR;
                }
                SettlementGenerator.set(world, new BlockPos(x0 + dx, y + h, z), block.getDefaultState());
            }
        }
        GridCity.sidewalk(world, x0, y, z0, WIDTH, DEPTH);
        for (int dx = 7; dx <= 8; dx++) {
            BlockState door = Blocks.DARK_OAK_DOOR.getDefaultState()
                    .with(DoorBlock.FACING, north ? Direction.SOUTH : Direction.NORTH)
                    .with(DoorBlock.HINGE, (dx == 7) == north ? DoorHinge.RIGHT : DoorHinge.LEFT);
            put(world, x0, y, z0, north, dx, 1, 0, door.with(DoorBlock.HALF, DoubleBlockHalf.LOWER));
            put(world, x0, y, z0, north, dx, 2, 0, door.with(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        }
        // With the barrel, a chest and a sign register the restaurant as a commercial building.
        put(world, x0, y, z0, north, 6, 1, DEPTH - 2, Blocks.CHEST.getDefaultState());
        put(world, x0, y, z0, north, 10, 1, DEPTH - 2, Blocks.OAK_SIGN.getDefaultState());
        BlockState chairFacing = Blocks.SPRUCE_STAIRS.getDefaultState();
        for (int dx : new int[]{3, 13}) for (int d = 2; d <= 6; d += 4) {
            put(world, x0, y, z0, north, dx, 1, d, Blocks.OAK_FENCE.getDefaultState());
            put(world, x0, y, z0, north, dx, 2, d, Blocks.RED_CARPET.getDefaultState());
            put(world, x0, y, z0, north, dx - 1, 1, d, chairFacing.with(StairsBlock.FACING, Direction.WEST));
            put(world, x0, y, z0, north, dx + 1, 1, d, chairFacing.with(StairsBlock.FACING, Direction.EAST));
        }
        for (int dx = 3; dx <= 13; dx++) if (dx != 8) put(world, x0, y, z0, north, dx, 1, 8, t.trim.getDefaultState());
        put(world, x0, y, z0, north, 4, 1, DEPTH - 2, Blocks.SMOKER.getDefaultState());
        put(world, x0, y, z0, north, 5, 1, DEPTH - 2, Blocks.BARREL.getDefaultState());
        put(world, x0, y, z0, north, 12, 1, DEPTH - 2, Blocks.CAULDRON.getDefaultState());
        for (int dx : new int[]{1, WIDTH - 2}) for (int d : new int[]{1, DEPTH - 2}) {
            put(world, x0, y, z0, north, dx, 1, d, t.feature.getDefaultState());
        }
        for (int dx = 4; dx <= 12; dx += 4) put(world, x0, y, z0, north, dx, 5, 5, Blocks.LANTERN.getDefaultState().with(Properties.HANGING, true));
        for (int dx = 2; dx < WIDTH - 2; dx += 3) put(world, x0, y, z0, north, dx, 7, 0, t.feature.getDefaultState());
        sign(world, new BlockPos(x0 + WIDTH / 2, y + 5, north ? z0 - 1 : z0 + DEPTH), front, NAMES[index % NAMES.length], t.color);
        VillageManager.get(world).reportBuilding(new BlockPos(x0 + 8, y + 1, north ? z0 + 4 : z0 + DEPTH - 5));
        VillagerFactory.newVillager(world).withPosition(new BlockPos(x0 + 8, y + 1, north ? z0 + DEPTH - 3 : z0 + 2))
                .withAge(0).spawn(SpawnReason.STRUCTURE);
    }

    private static void put(ServerWorld world, int x0, int y, int z0, boolean north, int dx, int h, int d, BlockState state) {
        SettlementGenerator.set(world, new BlockPos(x0 + dx, y + h, north ? z0 + d : z0 + DEPTH - 1 - d), state);
    }

    /** Fountain, benches and lamps between the two rows of restaurants. */
    static void plaza(ServerWorld world, int x0, int y, int z0, int size) {
        for (int x = 0; x < size; x++) for (int z = DEPTH + 2; z < size - DEPTH - 2; z++) {
            SettlementGenerator.set(world, new BlockPos(x0 + x, y, z0 + z), ((x + z) % 2 == 0 ? Blocks.SMOOTH_STONE : Blocks.POLISHED_ANDESITE).getDefaultState());
        }
        BlockPos middle = new BlockPos(x0 + size / 2, y, z0 + size / 2);
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
            boolean rim = Math.abs(x) == 4 || Math.abs(z) == 4;
            SettlementGenerator.set(world, middle.add(x, 1, z), (rim ? Blocks.STONE_BRICKS : Blocks.WATER).getDefaultState());
        }
        for (int h = 1; h <= 3; h++) SettlementGenerator.set(world, middle.up(h), Blocks.QUARTZ_PILLAR.getDefaultState());
        SettlementGenerator.set(world, middle.up(4), Blocks.SEA_LANTERN.getDefaultState());
        for (int side : new int[]{-1, 1}) {
            for (int x = -3; x <= 3; x++) {
                SettlementGenerator.set(world, middle.add(x, 1, side * 7), Blocks.OAK_STAIRS.getDefaultState()
                        .with(StairsBlock.FACING, side < 0 ? Direction.NORTH : Direction.SOUTH));
            }
            BlockPos lamp = middle.add(side * 12, 0, 0);
            for (int h = 1; h <= 3; h++) SettlementGenerator.set(world, lamp.up(h), Blocks.IRON_BARS.getDefaultState());
            SettlementGenerator.set(world, lamp.up(4), Blocks.LANTERN.getDefaultState());
        }
    }
}
