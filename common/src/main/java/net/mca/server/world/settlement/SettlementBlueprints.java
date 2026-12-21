package net.mca.server.world.settlement;

import java.util.*;

/**
 * Block-by-block designs for every placeable building type in data/mca/building_types.
 * Deliberately free of Minecraft imports so the designs can be tested on their own.
 * Local axes: x = width, z = depth, the front door is on the z = depth-1 wall; y = 0 is the floor.
 */
public final class SettlementBlueprints {
    private SettlementBlueprints() {}

    public record Cell(int x, int y, int z) {}

    public static final class Design {
        public final String type;
        public final int width, depth;
        public int height;
        /** Outdoor, "grouped" building types (graveyard, town center) are registered through marker blocks. */
        public boolean outdoor;
        public final Map<Cell, String> blocks = new LinkedHashMap<>();
        /** Positions reported to the building scanner. */
        public final List<Cell> sources = new ArrayList<>();
        /** Where residents may be spawned (floor level). */
        public final List<Cell> residents = new ArrayList<>();

        Design(String type, int width, int depth) { this.type = type; this.width = width; this.depth = depth; }

        /** Block spec is "namespace:id" or "namespace:id[key=value,...]"; "minecraft:" may be omitted. */
        void set(int x, int y, int z, String spec) {
            if (!spec.contains(":") || (spec.indexOf('[') >= 0 && spec.indexOf(':') > spec.indexOf('['))) spec = "minecraft:" + spec;
            blocks.put(new Cell(x, y, z), spec);
            height = Math.max(height, y + 1);
        }

        void fill(int x0, int y0, int z0, int x1, int y1, int z1, String spec) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) set(x, y, z, spec);
        }
    }

    private enum Roof { GABLE, FLAT, GLASS }

    private static Design shell(String type, int w, int d, int h, String floor, String wall, String corner, Roof roof, String roofBlock) {
        Design b = new Design(type, w, d);
        b.fill(0, 0, 0, w - 1, 0, d - 1, floor);
        b.fill(1, 1, 1, w - 2, h, d - 2, "air");
        for (int y = 1; y <= h; y++) {
            for (int x = 0; x < w; x++) { b.set(x, y, 0, wall); b.set(x, y, d - 1, wall); }
            for (int z = 0; z < d; z++) { b.set(0, y, z, wall); b.set(w - 1, y, z, wall); }
            b.set(0, y, 0, corner); b.set(w - 1, y, 0, corner); b.set(0, y, d - 1, corner); b.set(w - 1, y, d - 1, corner);
        }
        // Windows
        int door = w / 2;
        for (int x = 2; x < w - 2; x += 2) {
            b.set(x, 2, 0, "glass_pane");
            if (Math.abs(x - door) > 1) b.set(x, 2, d - 1, "glass_pane");
        }
        for (int z = 2; z < d - 2; z += 2) { b.set(0, 2, z, "glass_pane"); b.set(w - 1, 2, z, "glass_pane"); }
        // Door and porch light
        b.set(door, 1, d - 1, "oak_door[facing=north,half=lower]");
        b.set(door, 2, d - 1, "oak_door[facing=north,half=upper]");
        // Roof
        if (roof == Roof.GABLE) {
            String planks = roofBlock + "_planks";
            b.fill(0, h + 1, 0, w - 1, h + 1, d - 1, planks);
            for (int i = 0; i <= (d - 1) / 2; i++) {
                int y = h + 1 + i, north = i, south = d - 1 - i;
                for (int x = 0; x < w; x++) {
                    if (north == south) b.set(x, y, north, roofBlock + "_slab");
                    else {
                        b.set(x, y, north, roofBlock + "_stairs[facing=south]");
                        b.set(x, y, south, roofBlock + "_stairs[facing=north]");
                    }
                }
                if (i > 0) for (int z = north + 1; z < south; z++) { b.set(0, y, z, wall); b.set(w - 1, y, z, wall); }
            }
        } else if (roof == Roof.FLAT) {
            b.fill(0, h + 1, 0, w - 1, h + 1, d - 1, roofBlock);
            for (int x = 0; x < w; x++) { b.set(x, h + 2, 0, wall); b.set(x, h + 2, d - 1, wall); }
            for (int z = 0; z < d; z++) { b.set(0, h + 2, z, wall); b.set(w - 1, h + 2, z, wall); }
        } else {
            b.fill(0, h + 1, 0, w - 1, h + 1, d - 1, roofBlock);
        }
        // Hanging lanterns keep the interior lit
        for (int x = 2; x < w - 2; x += 4) for (int z = 2; z < d - 2; z += 4) b.set(x, h, z, "lantern[hanging=true]");
        b.residents.add(new Cell(door, 0, d - 3));
        return b;
    }

    /** Places items along the back wall, one empty block apart, and remembers the first as the scan source. */
    private static void back(Design b, String... items) {
        int x = 1, z = 1;
        for (String item : items) {
            if (x > b.width - 2) { x = 1; z += 2; }
            b.set(x, 1, z, item);
            if (b.sources.isEmpty()) b.sources.add(new Cell(x, 1, z));
            x += 2;
        }
    }

    private static void bed(Design b, int x, int z, String color) {
        b.set(x, 1, z, color + "_bed[facing=north,part=head]");
        b.set(x, 1, z + 1, color + "_bed[facing=north,part=foot]");
    }

    /** A free-standing shelf stack or column against a side wall. */
    private static void stack(Design b, int x, int z0, int z1, int levels, String block) {
        b.fill(x, 1, z0, x, levels, z1, block);
    }

    private static void awning(Design b, String color) {
        for (int x = 1; x < b.width - 1; x++) b.set(x, 3, b.depth, color + (x % 2 == 0 ? "_wool" : "_terracotta"));
    }

    /** Brick chimney running up the outside of the back-right corner. */
    private static void chimney(Design b) {
        int x = b.width - 2, top = b.height;
        for (int y = 1; y <= top; y++) b.set(x, y, -1, "bricks");
        b.set(x, top + 1, -1, "brick_wall");
    }

    public static List<String> types() {
        return List.of("town_center", "town_hall", "house", "big_house", "inn", "bakery", "blacksmith", "chapel", "butcher",
                "fletcher", "toolsmith", "weaponsmith", "armorer", "armory", "mason", "cartographer", "leatherworker",
                "weaving_mill", "fishermans_hut", "pizzeria", "brewery", "commercial_space", "music_store", "storage",
                "library", "school", "infirmary", "courthouse", "museum", "observatory", "office_space", "prison",
                "stable", "greenhouse", "graveyard", "state_capitol");
    }

    public static Design create(String type) {
        Design b;
        switch (type) {
            case "house" -> {
                b = shell(type, 7, 7, 3, "oak_planks", "white_terracotta", "oak_log", Roof.GABLE, "spruce");
                bed(b, 1, 1, "red"); b.sources.add(new Cell(1, 1, 1));
                b.set(5, 1, 1, "chest[facing=south]"); b.set(5, 1, 3, "flower_pot");
            }
            case "big_house" -> {
                b = shell(type, 11, 9, 4, "spruce_planks", "bricks", "stripped_oak_log", Roof.GABLE, "dark_oak");
                for (int x : new int[]{1, 3, 7, 9}) bed(b, x, 1, "blue");
                b.sources.add(new Cell(1, 1, 1));
                b.set(5, 1, 1, "chest[facing=south]"); b.set(1, 1, 5, "flower_pot");
            }
            case "inn" -> {
                b = shell(type, 13, 10, 4, "spruce_planks", "stripped_spruce_wood", "dark_oak_log", Roof.GABLE, "oak");
                for (int x : new int[]{1, 3, 9, 11}) bed(b, x, 1, "yellow");
                b.sources.add(new Cell(1, 1, 1));
                b.set(5, 1, 1, "jukebox"); b.set(7, 1, 1, "smoker[facing=south]");
                b.set(1, 1, 6, "barrel[facing=up]"); b.set(11, 1, 6, "crafting_table");
                chimney(b); awning(b, "yellow");
            }
            case "bakery" -> {
                b = shell(type, 9, 8, 3, "smooth_sandstone", "bricks", "stripped_oak_log", Roof.GABLE, "oak");
                back(b, "smoker[facing=south]", "oak_planks", "barrel[facing=up]", "crafting_table");
                b.set(3, 2, 1, "cake"); awning(b, "pink"); chimney(b);
            }
            case "blacksmith" -> {
                b = shell(type, 11, 9, 4, "polished_andesite", "stone_bricks", "spruce_log", Roof.GABLE, "dark_oak");
                back(b, "grindstone[face=floor]", "blast_furnace[facing=south]", "blast_furnace[facing=south]", "anvil", "cauldron");
                chimney(b);
            }
            case "armory" -> {
                b = shell(type, 9, 9, 4, "stone_bricks", "cobblestone", "stone_bricks", Roof.FLAT, "stone_bricks");
                back(b, "smithing_table", "grindstone[face=floor]", "anvil", "chest[facing=south]");
                stack(b, 1, 4, 5, 1, "hay_block"); stack(b, 7, 4, 5, 1, "target");
            }
            case "armorer" -> {
                b = shell(type, 7, 7, 3, "stone", "cobblestone", "oak_log", Roof.GABLE, "spruce");
                back(b, "blast_furnace[facing=south]", "chest[facing=south]"); chimney(b);
            }
            case "butcher" -> {
                b = shell(type, 7, 7, 3, "smooth_stone", "white_terracotta", "stripped_oak_log", Roof.GABLE, "spruce");
                back(b, "smoker[facing=south]", "smooth_stone_slab", "smooth_stone_slab"); awning(b, "red");
            }
            case "cartographer" -> {
                b = shell(type, 7, 7, 3, "birch_planks", "yellow_terracotta", "birch_log", Roof.GABLE, "birch");
                back(b, "cartography_table", "chest[facing=south]"); awning(b, "white");
            }
            case "fishermans_hut" -> {
                b = shell(type, 7, 7, 3, "spruce_planks", "stripped_spruce_wood", "spruce_log", Roof.GABLE, "oak");
                back(b, "barrel[facing=up]"); b.set(5, 1, 1, "water_cauldron[level=3]");
            }
            case "fletcher" -> {
                b = shell(type, 7, 7, 3, "oak_planks", "oak_planks", "stripped_birch_log", Roof.GABLE, "birch");
                back(b, "fletching_table", "target", "chest[facing=south]");
            }
            case "leatherworker" -> {
                b = shell(type, 7, 7, 3, "cobblestone", "brown_terracotta", "oak_log", Roof.GABLE, "acacia");
                back(b, "water_cauldron[level=3]", "cauldron", "chest[facing=south]"); awning(b, "brown");
            }
            case "mason" -> {
                b = shell(type, 7, 7, 3, "polished_diorite", "stone_bricks", "polished_andesite", Roof.FLAT, "smooth_stone");
                back(b, "stonecutter[facing=south]", "chiseled_stone_bricks", "polished_granite");
            }
            case "toolsmith" -> {
                b = shell(type, 7, 7, 3, "stone", "oak_planks", "cobblestone", Roof.GABLE, "dark_oak");
                back(b, "smithing_table", "chest[facing=south]"); chimney(b);
            }
            case "weaponsmith" -> {
                b = shell(type, 7, 7, 3, "cobblestone", "stone_bricks", "dark_oak_log", Roof.GABLE, "spruce");
                back(b, "grindstone[face=floor]", "chest[facing=south]"); chimney(b);
            }
            case "weaving_mill" -> {
                b = shell(type, 9, 8, 3, "oak_planks", "light_blue_terracotta", "stripped_oak_log", Roof.GABLE, "oak");
                back(b, "loom[facing=south]", "white_wool", "red_wool", "blue_wool"); awning(b, "cyan");
            }
            case "pizzeria" -> {
                b = shell(type, 9, 8, 3, "polished_granite", "terracotta", "bricks", Roof.FLAT, "smooth_stone");
                back(b, "smoker[facing=south]", "barrel[facing=up]", "crafting_table", "campfire[lit=false]");
                stack(b, 1, 4, 4, 1, "oak_fence"); b.set(1, 2, 4, "oak_pressure_plate"); awning(b, "red");
            }
            case "brewery" -> {
                b = shell(type, 11, 9, 4, "stone_bricks", "stripped_dark_oak_wood", "stone_bricks", Roof.GABLE, "spruce");
                back(b, "brewing_stand", "brewing_stand", "barrel[facing=up]", "barrel[facing=up]", "barrel[facing=up]");
                b.set(1, 1, 4, "cauldron");
            }
            case "chapel" -> {
                b = shell(type, 9, 11, 5, "polished_diorite", "smooth_quartz", "stone_bricks", Roof.GABLE, "dark_oak");
                back(b, "candle[candles=3,lit=true]", "candle[candles=3,lit=true]", "candle[candles=3,lit=true]", "lectern[facing=south]");
                b.sources.set(0, new Cell(7, 1, 1));
                b.set(2, 1, 1, "bell[attachment=floor,facing=south]");
                for (int z = 4; z <= 7; z += 2) for (int x : new int[]{2, 6}) b.set(x, 1, z, "spruce_stairs[facing=south]");
                int top = b.height;
                for (int y = top; y < top + 3; y++) b.set(4, y, 9, "smooth_quartz");
                b.set(4, b.height, 9, "lightning_rod");
            }
            case "commercial_space" -> {
                b = shell(type, 9, 9, 3, "smooth_stone", "lime_terracotta", "stone_bricks", Roof.FLAT, "smooth_stone");
                back(b, "barrel[facing=up]", "chest[facing=south]", "oak_sign[rotation=0]");
                stack(b, 1, 4, 5, 1, "oak_planks"); awning(b, "lime");
            }
            case "music_store" -> {
                b = shell(type, 9, 8, 3, "dark_oak_planks", "purple_terracotta", "stripped_dark_oak_log", Roof.FLAT, "dark_oak_planks");
                back(b, "jukebox", "note_block", "chest[facing=south]", "note_block"); awning(b, "magenta");
            }
            case "storage" -> {
                b = shell(type, 11, 9, 4, "cobblestone", "spruce_planks", "spruce_log", Roof.GABLE, "spruce");
                back(b, "lectern[facing=south]", "chest[facing=south]", "chest[facing=south]", "chest[facing=south]", "chest[facing=south]");
                stack(b, 1, 4, 6, 2, "barrel[facing=up]"); stack(b, 9, 4, 6, 2, "barrel[facing=up]");
            }
            case "library" -> {
                b = shell(type, 13, 11, 4, "dark_oak_planks", "bricks", "stripped_spruce_log", Roof.GABLE, "dark_oak");
                stack(b, 1, 1, 8, 3, "bookshelf"); stack(b, 11, 1, 8, 3, "bookshelf");
                b.set(6, 1, 2, "lectern[facing=south]"); b.sources.add(new Cell(6, 1, 2));
            }
            case "school" -> {
                b = shell(type, 13, 11, 4, "oak_planks", "red_terracotta", "smooth_quartz", Roof.GABLE, "spruce");
                back(b, "lectern[facing=south]", "bookshelf", "bookshelf", "bookshelf", "flower_pot");
                for (int z = 4; z <= 7; z += 3) for (int x = 2; x <= 10; x += 2) if (x != 6) b.set(x, 1, z, "oak_stairs[facing=south]");
            }
            case "infirmary" -> {
                b = shell(type, 11, 9, 4, "smooth_quartz", "white_concrete", "red_concrete", Roof.FLAT, "smooth_quartz");
                back(b, "brewing_stand", "water_cauldron[level=3]", "flower_pot");
                bed(b, 7, 1, "white"); bed(b, 9, 1, "white");
            }
            case "courthouse" -> {
                b = shell(type, 13, 11, 5, "polished_diorite", "smooth_sandstone", "quartz_pillar", Roof.FLAT, "smooth_sandstone");
                back(b, "lectern[facing=south]", "bookshelf", "bookshelf", "bookshelf", "bookshelf", "red_banner[rotation=0]");
                for (int z = 4; z <= 7; z += 3) for (int x : new int[]{2, 3, 9, 10}) b.set(x, 1, z, "dark_oak_stairs[facing=south]");
                stack(b, 4, 11, 11, 4, "quartz_pillar"); stack(b, 8, 11, 11, 4, "quartz_pillar");
                b.fill(3, 5, 11, 9, 5, 11, "smooth_sandstone_slab");
            }
            case "museum" -> {
                b = shell(type, 13, 11, 4, "polished_andesite", "cut_sandstone", "chiseled_sandstone", Roof.FLAT, "cut_sandstone");
                back(b, "decorated_pot", "blue_banner[rotation=0]", "decorated_pot", "chiseled_bookshelf[facing=south]", "red_banner[rotation=0]");
                for (int x : new int[]{3, 9}) { b.set(x, 1, 5, "chiseled_stone_bricks"); b.set(x, 2, 5, "amethyst_block"); }
            }
            case "observatory" -> {
                b = shell(type, 9, 9, 5, "deepslate_tiles", "stone_bricks", "polished_deepslate", Roof.FLAT, "stone_bricks");
                back(b, "cartography_table", "daylight_detector", "lightning_rod", "chest[facing=south]");
                // Stepped copper dome with a lens
                for (int i = 0; i < 4; i++) b.fill(1 + i, 7 + i, 1 + i, 7 - i, 7 + i, 7 - i, "waxed_cut_copper");
                b.set(4, 11, 4, "lightning_rod");
            }
            case "office_space" -> {
                b = shell(type, 9, 9, 4, "smooth_stone", "light_gray_concrete", "polished_andesite", Roof.FLAT, "smooth_stone");
                back(b, "lectern[facing=south]", "bookshelf", "bookshelf", "oak_sign[rotation=0]");
                for (int f = 1; f <= 3; f++) {
                    int y0 = f * 5;
                    for (int y = y0 + 1; y <= y0 + 4; y++) {
                        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) {
                            boolean wall = x == 0 || x == 8 || z == 0 || z == 8;
                            boolean corner = (x == 0 || x == 8) && (z == 0 || z == 8);
                            if (wall) b.set(x, y, z, corner || x == 4 || z == 4 ? "light_gray_concrete" : y <= y0 + 3 ? "light_blue_stained_glass" : "smooth_stone");
                        }
                    }
                    b.fill(0, y0 + 5, 0, 8, y0 + 5, 8, "smooth_stone");
                }
                b.set(4, 21, 4, "lightning_rod");
            }
            case "prison" -> {
                b = shell(type, 11, 11, 4, "stone", "stone_bricks", "polished_andesite", Roof.FLAT, "stone_bricks");
                // Bars stop one block short of the ceiling so the cell stays part of the same scanned room.
                for (int x = 1; x <= 9; x++) { b.set(x, 1, 4, "iron_bars"); b.set(x, 2, 4, "iron_bars"); }
                b.set(5, 1, 4, "iron_door[facing=north,half=lower]"); b.set(5, 2, 4, "iron_door[facing=north,half=upper]");
                b.set(4, 1, 5, "lever[face=floor]");
                bed(b, 1, 1, "gray"); bed(b, 9, 1, "gray"); b.sources.add(new Cell(1, 1, 1));
            }
            case "stable" -> {
                b = shell(type, 11, 9, 4, "coarse_dirt", "oak_planks", "oak_log", Roof.GABLE, "spruce");
                back(b, "hay_block", "hay_block", "cauldron", "hay_block");
                for (int x = 1; x <= 9; x++) if (x != 5) b.set(x, 1, 3, "oak_fence");
                b.set(5, 1, 3, "oak_fence_gate[facing=south]");
            }
            case "greenhouse" -> {
                b = shell(type, 11, 11, 4, "moss_block", "glass", "stripped_oak_log", Roof.GLASS, "glass");
                String[] flowers = {"poppy", "dandelion", "cornflower", "allium"};
                for (int x : new int[]{2, 8}) for (int z = 2; z <= 7; z++) {
                    b.set(x, 0, z, "farmland[moisture=7]");
                    // Every other bed stays bare: the scanner only counts farmland that touches open air.
                    if (z % 2 == 0) b.set(x, 1, z, flowers[(x + z) % flowers.length]);
                }
                for (int x : new int[]{3, 7}) for (int z = 2; z <= 7; z++) b.set(x, 0, z, "water");
                back(b, "composter", "composter");
            }
            case "town_hall" -> {
                b = shell(type, 13, 11, 5, "polished_andesite", "bricks", "smooth_quartz", Roof.GABLE, "dark_oak");
                back(b, "lectern[facing=south]", "bookshelf", "bookshelf", "bell[attachment=floor,facing=south]", "red_banner[rotation=0]");
                for (int z = 4; z <= 7; z += 3) for (int x : new int[]{2, 3, 9, 10}) b.set(x, 1, z, "spruce_stairs[facing=south]");
            }
            case "state_capitol" -> {
                b = shell(type, 15, 13, 5, "polished_diorite", "smooth_quartz", "quartz_pillar", Roof.FLAT, "smooth_quartz");
                back(b, "lectern[facing=south]", "lectern[facing=south]", "bell[attachment=floor,facing=south]", "bookshelf", "bookshelf", "bookshelf", "bookshelf");
                for (int x : new int[]{3, 11}) for (int z : new int[]{4, 8}) stack(b, x, z, z, 5, "quartz_pillar");
                for (int x : new int[]{1, 3, 5, 9, 11, 13}) stack(b, x, 13, 13, 5, "quartz_pillar");
                b.fill(0, 6, 13, 14, 6, 13, "smooth_quartz_slab");
                for (int i = 0; i < 4; i++) b.fill(4 + i, 7 + i, 3 + i, 10 - i, 7 + i, 9 - i, "waxed_copper_block");
                b.set(7, 11, 6, "gold_block"); b.set(7, 12, 6, "lightning_rod");
            }
            case "graveyard" -> {
                b = new Design(type, 17, 13);
                b.outdoor = true;
                b.fill(0, 0, 0, 16, 0, 12, "grass_block");
                for (int x = 0; x < 17; x++) { b.set(x, 1, 0, "spruce_fence"); b.set(x, 1, 12, "spruce_fence"); }
                for (int z = 0; z < 13; z++) { b.set(0, 1, z, "spruce_fence"); b.set(16, 1, z, "spruce_fence"); }
                b.fill(8, 0, 1, 8, 0, 12, "gravel");
                b.set(8, 1, 12, "spruce_fence_gate[facing=north]");
                for (int x : new int[]{5, 11}) for (int z : new int[]{3, 6, 9}) {
                    b.set(x, 1, z, "mca:upright_headstone[facing=south]");
                    b.sources.add(new Cell(x, 1, z));
                }
            }
            case "town_center" -> {
                b = new Design(type, 17, 13);
                b.outdoor = true;
                b.fill(0, 0, 0, 16, 0, 12, "stone_bricks");
                b.fill(6, 0, 4, 10, 0, 8, "polished_andesite");
                b.set(8, 1, 6, "bell[attachment=floor,facing=south]");
                b.sources.add(new Cell(8, 1, 6));
                for (int x : new int[]{1, 15}) for (int z : new int[]{1, 11}) {
                    b.set(x, 1, z, "spruce_fence"); b.set(x, 2, z, "spruce_fence"); b.set(x, 3, z, "lantern");
                }
                for (int x = 5; x <= 11; x += 2) b.set(x, 1, 1, "oak_stairs[facing=north]");
                b.residents.add(new Cell(8, 0, 9));
            }
            default -> throw new IllegalArgumentException("No blueprint for building type " + type);
        }
        return b;
    }
}
