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
        /** Front door position, or -1 for places without one. */
        public int doorX = -1, doorZ = -1;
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

    /** Every building shares one modern-industrial palette: concrete, brick, deepslate and wide glazing. */
    private static final Map<String, String> MODERN = Map.ofEntries(
            Map.entry("white_terracotta", "white_concrete"), Map.entry("stripped_spruce_wood", "gray_concrete"),
            Map.entry("stone_bricks", "light_gray_concrete"), Map.entry("cobblestone", "bricks"),
            Map.entry("yellow_terracotta", "yellow_concrete"), Map.entry("oak_planks", "gray_concrete"),
            Map.entry("brown_terracotta", "brown_concrete"), Map.entry("light_blue_terracotta", "light_blue_concrete"),
            Map.entry("terracotta", "bricks"), Map.entry("stripped_dark_oak_wood", "bricks"),
            Map.entry("lime_terracotta", "lime_concrete"), Map.entry("purple_terracotta", "purple_concrete"),
            Map.entry("spruce_planks", "gray_concrete"), Map.entry("red_terracotta", "bricks"),
            Map.entry("smooth_sandstone", "white_concrete"), Map.entry("cut_sandstone", "light_gray_concrete"));

    private static Design shell(String type, int w, int d, int h, String floor, String wall, String corner, Roof roof, String roofBlock) {
        Design b = new Design(type, w, d);
        boolean glasshouse = roof == Roof.GLASS;
        wall = MODERN.getOrDefault(wall, wall);
        if (!glasshouse) floor = "polished_andesite";
        b.fill(0, 0, 0, w - 1, 0, d - 1, floor);
        b.fill(1, 1, 1, w - 2, h, d - 2, "air");
        box(b, 0, 0, w - 1, d - 1, h, wall, "polished_deepslate", w / 2);
        if (glasshouse) {
            b.fill(0, h + 1, 0, w - 1, h + 1, d - 1, "glass");
        } else {
            flatRoof(b, 0, 0, w - 1, d - 1, h);
            if (w >= 9) { // rooftop air handlers
                b.fill(2, h + 2, 2, 3, h + 2, 3, "iron_block");
                b.set(2, h + 3, 2, "iron_trapdoor[half=bottom]");
            }
        }
        lights(b, 0, 0, w - 1, d - 1, h);
        b.residents.add(new Cell(w / 2, 0, d - 3));
        return b;
    }

    /** Walls, ribbon windows and the front door of a rectangular room. */
    private static void box(Design b, int x0, int z0, int x1, int z1, int h, String wall, String corner, int door) {
        for (int y = 1; y <= h; y++) {
            for (int x = x0; x <= x1; x++) { b.set(x, y, z0, wall); b.set(x, y, z1, wall); }
            for (int z = z0; z <= z1; z++) { b.set(x0, y, z, wall); b.set(x1, y, z, wall); }
            for (int x : new int[]{x0, x1}) for (int z : new int[]{z0, z1}) b.set(x, y, z, corner);
        }
        for (int y = 2; y <= (h >= 4 ? 3 : 2); y++) {
            for (int x = x0 + 1; x < x1; x++) {
                if ((x - x0) % 4 == 0) continue;
                b.set(x, y, z0, "light_gray_stained_glass_pane");
                if (Math.abs(x - door) > 1) b.set(x, y, z1, "light_gray_stained_glass_pane");
            }
            for (int z = z0 + 1; z < z1; z++) {
                if ((z - z0) % 4 == 0) continue;
                b.set(x0, y, z, "light_gray_stained_glass_pane");
                b.set(x1, y, z, "light_gray_stained_glass_pane");
            }
        }
        b.set(door, 1, z1, "oak_door[facing=north,half=lower]");
        b.set(door, 2, z1, "oak_door[facing=north,half=upper]");
        b.doorX = door;
        b.doorZ = z1;
    }

    private static void flatRoof(Design b, int x0, int z0, int x1, int z1, int h) {
        b.fill(x0, h + 1, z0, x1, h + 1, z1, "smooth_stone");
        for (int x = x0; x <= x1; x++) { b.set(x, h + 2, z0, "polished_deepslate_slab"); b.set(x, h + 2, z1, "polished_deepslate_slab"); }
        for (int z = z0; z <= z1; z++) { b.set(x0, h + 2, z, "polished_deepslate_slab"); b.set(x1, h + 2, z, "polished_deepslate_slab"); }
    }

    private static void lights(Design b, int x0, int z0, int x1, int z1, int h) {
        for (int x = x0 + 2; x < x1 - 1; x += 4) for (int z = z0 + 2; z < z1 - 1; z += 4) b.set(x, h, z, "lantern[hanging=true]");
    }

    private static void smokestack(Design b, int x, int z, int from, int to) {
        for (int y = from; y <= to; y++) b.set(x, y, z, y % 4 == 0 ? "light_gray_concrete" : "bricks");
        b.set(x, to + 1, z, "campfire[lit=true,signal_fire=true]");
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
        for (int x = 1; x < b.width - 1; x++) b.set(x, 3, b.depth, x % 2 == 0 ? color + "_concrete" : "smooth_stone_slab[type=top]");
    }

    /** Industrial brick smokestack running up the back-right corner. */
    private static void chimney(Design b) {
        int x = b.width - 2, top = b.height + 2;
        for (int y = 1; y <= top; y++) b.set(x, y, -1, "bricks");
        b.set(x, top + 1, -1, "brick_wall");
    }

    /** A small parked car, two blocks wide and three long. */
    private static void car(Design b, int x, int z, String color) {
        b.fill(x, 1, z, x + 1, 1, z + 2, color + "_concrete");
        for (int dz : new int[]{0, 2}) { b.set(x, 1, z + dz, "black_concrete"); b.set(x + 1, 1, z + dz, "black_concrete"); }
        b.fill(x, 2, z + 1, x + 1, 2, z + 1, "light_blue_stained_glass");
    }

    public static List<String> types() {
        return List.of("town_center", "town_hall", "house", "big_house", "inn", "bakery", "blacksmith", "chapel", "butcher",
                "fletcher", "toolsmith", "weaponsmith", "armorer", "armory", "mason", "cartographer", "leatherworker",
                "weaving_mill", "fishermans_hut", "pizzeria", "brewery", "commercial_space", "music_store", "storage",
                "library", "school", "infirmary", "courthouse", "museum", "observatory", "office_space", "prison",
                "stable", "greenhouse", "graveyard", "state_capitol",
                "gas_station", "fast_food", "shopping_center", "warehouse", "factory", "apartment", "parking_lot");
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
                b = shell(type, 7, 7, 3, "stone", "oak_planks", "polished_andesite", Roof.GABLE, "dark_oak");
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
                awning(b, "red");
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
            case "gas_station" -> {
                b = new Design(type, 17, 13);
                b.fill(0, 0, 0, 16, 0, 12, "gray_concrete");
                // Convenience store at the back
                b.fill(1, 0, 0, 15, 0, 5, "polished_andesite");
                b.fill(2, 1, 1, 14, 3, 4, "air");
                box(b, 1, 0, 15, 5, 3, "white_concrete", "red_concrete", 8);
                flatRoof(b, 1, 0, 15, 5, 3);
                lights(b, 1, 0, 15, 5, 3);
                b.set(3, 1, 1, "dispenser[facing=south]"); b.set(5, 1, 1, "redstone_lamp"); b.set(7, 1, 1, "barrel[facing=up]");
                b.set(10, 1, 1, "chest[facing=south]"); b.set(12, 1, 1, "bookshelf");
                b.sources.add(new Cell(3, 1, 1));
                // Forecourt canopy and fuel pumps
                for (int x : new int[]{2, 14}) b.fill(x, 1, 9, x, 4, 9, "iron_bars");
                b.fill(1, 5, 7, 15, 5, 11, "white_concrete");
                for (int x = 1; x <= 15; x++) { b.set(x, 5, 7, "red_concrete"); b.set(x, 5, 11, "red_concrete"); }
                for (int x : new int[]{5, 11}) {
                    b.set(x, 4, 9, "lantern[hanging=true]");
                    b.set(x, 0, 9, "smooth_stone");
                    b.set(x, 1, 9, "red_concrete"); b.set(x, 2, 9, "iron_block"); b.set(x, 3, 9, "smooth_stone_slab");
                    b.set(x - 1, 1, 9, "lever[face=floor]");
                }
                b.residents.add(new Cell(8, 0, 3));
            }
            case "fast_food" -> {
                b = shell(type, 13, 11, 4, "smooth_stone", "red_concrete", "polished_deepslate", Roof.FLAT, "smooth_stone");
                back(b, "smoker[facing=south]", "hopper", "barrel[facing=up]", "smoker[facing=south]", "cauldron");
                for (int x = 1; x <= 11; x++) if (x != 6) b.set(x, 1, 3, "smooth_quartz_slab[type=top]");
                awning(b, "yellow");
                b.fill(2, 7, 9, 2, 9, 9, "iron_bars");
                b.fill(1, 10, 9, 3, 11, 9, "yellow_concrete");
            }
            case "shopping_center" -> {
                b = shell(type, 21, 13, 5, "smooth_stone", "white_concrete", "polished_deepslate", Roof.FLAT, "smooth_stone");
                back(b, "chest[facing=south]", "barrel[facing=up]", "chest[facing=south]", "emerald_block", "chest[facing=south]",
                        "barrel[facing=up]", "chest[facing=south]");
                for (int x : new int[]{3, 6, 14, 17}) {
                    b.fill(x, 1, 5, x, 1, 9, "barrel[facing=up]");
                    b.fill(x, 2, 5, x, 2, 9, "smooth_stone_slab");
                }
                for (int x = 1; x <= 19; x++) b.set(x, 5, 12, "blue_concrete");
                awning(b, "blue");
            }
            case "warehouse" -> {
                b = shell(type, 17, 13, 6, "smooth_stone", "bricks", "polished_deepslate", Roof.FLAT, "smooth_stone");
                back(b, "barrel[facing=up]", "barrel[facing=up]", "barrel[facing=up]", "barrel[facing=up]");
                for (int x : new int[]{1, 3, 13, 15}) b.fill(x, 1, 3, x, 3, 9, "barrel[facing=up]");
                b.set(6, 6, 5, "chain[axis=y]"); b.set(10, 6, 5, "chain[axis=y]");
            }
            case "factory" -> {
                b = shell(type, 17, 13, 5, "stone", "bricks", "polished_deepslate", Roof.FLAT, "smooth_stone");
                back(b, "piston[facing=up]", "blast_furnace[facing=south]", "hopper", "piston[facing=up]", "anvil", "cauldron");
                for (int x = 3; x <= 13; x++) { b.set(x, 1, 6, "smooth_stone_slab"); if (x % 3 == 0) b.set(x, 1, 7, "iron_bars"); }
                for (int x = 1; x <= 13; x += 4) { // sawtooth skylights
                    b.fill(x, 7, 1, x, 7, 11, "smooth_stone_slab");
                    b.fill(x + 1, 7, 1, x + 1, 8, 11, "light_gray_concrete");
                    b.fill(x + 2, 7, 1, x + 2, 8, 11, "glass");
                }
                smokestack(b, 15, -1, 1, 16);
            }
            case "apartment" -> {
                b = shell(type, 11, 9, 4, "smooth_stone", "light_gray_concrete", "polished_deepslate", Roof.FLAT, "smooth_stone");
                for (int x : new int[]{1, 3, 7, 9}) bed(b, x, 1, "light_gray");
                b.sources.add(new Cell(1, 1, 1));
                b.set(5, 1, 1, "iron_trapdoor[half=bottom]");
                for (int f = 1; f <= 3; f++) {
                    int y0 = f * 5;
                    for (int y = y0 + 1; y <= y0 + 4; y++) for (int x = 0; x < 11; x++) for (int z = 0; z < 9; z++) {
                        if (x != 0 && x != 10 && z != 0 && z != 8) continue;
                        boolean window = y > y0 + 1 && y < y0 + 4 && x % 3 != 0 && z % 4 != 0;
                        b.set(x, y, z, window ? "light_gray_stained_glass" : f % 2 == 0 ? "bricks" : "white_concrete");
                    }
                    b.fill(0, y0 + 5, 0, 10, y0 + 5, 8, "smooth_stone");
                }
                b.set(5, 1, 8, "oak_door[facing=north,half=lower]"); b.set(5, 2, 8, "oak_door[facing=north,half=upper]");
                b.doorZ = 8;
            }
            case "parking_lot" -> {
                b = new Design(type, 19, 13);
                b.outdoor = true;
                b.fill(0, 0, 0, 18, 0, 12, "gray_concrete");
                for (int x = 0; x <= 18; x += 3) { b.fill(x, 0, 0, x, 0, 3, "white_concrete"); b.fill(x, 0, 9, x, 0, 12, "white_concrete"); }
                for (int x = 1; x <= 17; x += 3) b.fill(x, 1, 0, x + 1, 1, 0, "smooth_stone_slab");
                car(b, 1, 1, "red"); car(b, 7, 1, "blue"); car(b, 13, 1, "white"); car(b, 4, 9, "black"); car(b, 16, 9, "yellow");
                for (int x : new int[]{0, 18}) { b.fill(x, 1, 6, x, 4, 6, "iron_bars"); b.set(x, 5, 6, "lantern"); }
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
                b.fill(0, 0, 0, 16, 0, 12, "smooth_stone");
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
        furnish(b);
        decorate(b);
        return b;
    }

    /** Outside detail: shutters and planters on the front, a drainpipe and an air unit at the back. */
    private static void decorate(Design b) {
        if (b.outdoor || b.doorX < 0 || b.type.equals("greenhouse") || b.type.equals("gas_station")) return;
        int front = b.doorZ + 1;
        String[] pots = {"potted_red_tulip", "potted_azure_bluet", "potted_flowering_azalea_bush"};
        for (int x = 1; x < b.width - 1; x++) {
            if (Math.abs(x - b.doorX) <= 1) continue;
            if (x % 4 == 0) extra(b, x, 2, front, "spruce_trapdoor[facing=south,open=true]");
            else if (x % 4 == 2) extra(b, x, 1, front, pots[(x / 4) % pots.length]);
        }
        extra(b, b.doorX - 1, 1, front, "lantern");
        for (int y = 1; y <= 4; y++) extra(b, 0, y, -1, "iron_bars");
        extra(b, 2, 1, -1, "iron_block");
        extra(b, 2, 2, -1, "iron_trapdoor[half=bottom]");
    }

    private static void extra(Design b, int x, int y, int z, String spec) {
        if (!b.blocks.containsKey(new Cell(x, y, z))) b.set(x, y, z, spec);
    }

    // ---------------------------------------------------------------- interiors

    /** Furniture only ever goes into empty interior space, so it cannot replace walls, doors or workstations. */
    private static void put(Design b, int x, int y, int z, String spec) {
        if ("minecraft:air".equals(b.blocks.get(new Cell(x, y, z)))) b.set(x, y, z, spec);
    }

    private static void row(Design b, int x0, int x1, int y, int z, String spec) {
        for (int x = x0; x <= x1; x++) put(b, x, y, z, spec);
    }

    /** A table with a chair on each side. */
    private static void dining(Design b, int x, int z) {
        put(b, x, 1, z, "dark_oak_fence");
        put(b, x, 2, z, "dark_oak_pressure_plate");
        put(b, x - 1, 1, z, "spruce_stairs[facing=west]");
        put(b, x + 1, 1, z, "spruce_stairs[facing=east]");
    }

    /** A desk with a screen and a chair facing it. */
    private static void desk(Design b, int x, int z) {
        put(b, x, 1, z, "smooth_quartz_slab[type=top]");
        put(b, x, 2, z, "black_stained_glass_pane");
        put(b, x, 1, z + 1, "dark_oak_stairs[facing=south]");
    }

    private static void sofa(Design b, int x0, int x1, int z, String color) {
        row(b, x0, x1, 1, z, color + "_wool");
    }

    private static void plant(Design b, int x, int z) {
        put(b, x, 1, z, "potted_fern");
    }

    /** Recolours the existing floor in a checker pattern. */
    private static void checker(Design b, String first, String second) {
        for (int x = 1; x < b.width - 1; x++) for (int z = 1; z < b.depth - 1; z++) b.set(x, 0, z, (x + z) % 2 == 0 ? first : second);
    }

    private static void runner(Design b, String color) {
        for (int z = 3; z <= b.doorZ - 1; z++) put(b, b.doorX, 1, z, color + "_carpet");
    }

    /** Stocked shelf rows with walking space between them; the doorway column stays clear. */
    private static void aisles(Design b, int z0, String... goods) {
        for (int x = 2; x <= b.width - 3; x += 4) {
            if (Math.abs(x - b.doorX) <= 1) continue;
            for (int z = z0; z <= b.doorZ - 2; z++) {
                put(b, x, 1, z, goods[(x + z) % goods.length]);
                put(b, x, 2, z, (x + z) % 2 == 0 ? "flower_pot" : "candle[candles=3]");
            }
        }
    }

    /** A glass-fronted cooler standing against the right-hand wall. */
    private static void coolers(Design b, int z0, int z1) {
        for (int z = z0; z <= z1; z++) {
            put(b, b.width - 2, 1, z, "iron_block");
            put(b, b.width - 2, 2, z, "light_blue_stained_glass");
        }
    }

    private static void furnish(Design b) {
        if (b.outdoor || b.doorX < 0) return;
        int right = b.width - 2, front = b.doorZ - 1;
        switch (b.type) {
            case "fast_food" -> {
                checker(b, "white_concrete", "red_concrete");
                // Kitchen line behind the service counter
                put(b, 2, 2, 3, "lantern"); put(b, 4, 2, 3, "flower_pot"); put(b, 8, 2, 3, "cake"); put(b, 10, 2, 3, "lantern");
                put(b, 11, 1, 1, "water_cauldron[level=3]"); put(b, 11, 1, 2, "iron_block"); put(b, 11, 2, 2, "iron_trapdoor[half=bottom]");
                for (int x : new int[]{3, 9}) { dining(b, x, 5); dining(b, x, 7); dining(b, x, 9); }
                plant(b, 5, 9); plant(b, 7, 9);
            }
            case "pizzeria" -> {
                checker(b, "white_concrete", "green_concrete");
                row(b, 1, 3, 1, 3, "smooth_quartz_slab[type=top]"); row(b, 5, 7, 1, 3, "smooth_quartz_slab[type=top]");
                put(b, 2, 2, 3, "cake"); put(b, 6, 2, 3, "lantern");
                dining(b, 2, 5); dining(b, 6, 5);
                plant(b, 1, 6); plant(b, 7, 6); runner(b, "red");
            }
            case "bakery" -> {
                row(b, 1, 3, 1, 3, "smooth_quartz_slab[type=top]"); row(b, 5, 7, 1, 3, "smooth_quartz_slab[type=top]");
                put(b, 1, 2, 3, "cake"); put(b, 3, 2, 3, "potted_dandelion"); put(b, 6, 2, 3, "cake");
                dining(b, 2, 5); dining(b, 6, 5); runner(b, "pink");
            }
            case "inn" -> {
                dining(b, 3, 5); dining(b, 9, 5); dining(b, 3, 7); dining(b, 9, 7);
                row(b, 5, 7, 1, 3, "spruce_slab[type=top]"); put(b, 5, 2, 3, "lantern"); put(b, 7, 2, 3, "flower_pot");
                plant(b, 1, front); plant(b, right, front); runner(b, "red");
            }
            case "gas_station" -> {
                checker(b, "white_concrete", "light_gray_concrete");
                for (int x : new int[]{4, 5, 10, 11}) {
                    put(b, x, 1, 3, "barrel[facing=south]");
                    put(b, x, 2, 3, x % 2 == 0 ? "potted_red_mushroom" : "flower_pot");
                }
                put(b, 13, 1, 3, "smooth_quartz_slab[type=top]"); put(b, 14, 1, 3, "smooth_quartz_slab[type=top]");
                put(b, 14, 2, 3, "lever[face=floor]"); put(b, 2, 1, 4, "water_cauldron[level=3]"); put(b, 14, 1, 1, "iron_block");
                for (int x = 2; x <= 6; x += 2) { put(b, x, 1, 2, "melon"); put(b, x, 2, 2, "candle[candles=3]"); }
                for (int x = 10; x <= 12; x++) { put(b, x, 1, 2, "iron_block"); put(b, x, 2, 2, "light_blue_stained_glass"); }
            }
            case "shopping_center" -> {
                checker(b, "white_concrete", "smooth_stone");
                for (int x : new int[]{3, 6, 14, 17}) for (int z = 5; z <= 9; z += 2) put(b, x, 3, z, z == 7 ? "potted_cactus" : "flower_pot");
                for (int x : new int[]{4, 14}) {
                    row(b, x, x + 2, 1, 11, "smooth_quartz_slab[type=top]");
                    put(b, x + 1, 2, 11, "lever[face=floor]");
                }
                sofa(b, 9, 11, 3, "blue");
                for (int z = 5; z <= 8; z++) {
                    put(b, 8, 1, z, z % 2 == 0 ? "melon" : "pumpkin");
                    put(b, 12, 1, z, z % 2 == 0 ? "cyan_wool" : "pink_wool");
                    put(b, 1, 1, z, "bookshelf"); put(b, 1, 2, z, "flower_pot");
                }
                coolers(b, 4, 9);
                plant(b, 1, front); plant(b, right, front); runner(b, "blue");
            }
            case "house" -> {
                put(b, 2, 1, 1, "bookshelf"); put(b, 2, 2, 1, "lantern");
                put(b, 4, 1, 1, "crafting_table"); put(b, 5, 1, 2, "furnace[facing=west]");
                dining(b, 4, 4); sofa(b, 1, 1, 4, "red"); sofa(b, 1, 1, 5, "red"); runner(b, "red");
            }
            case "big_house", "apartment" -> {
                dining(b, 3, 5); sofa(b, right - 2, right, 5, "cyan");
                put(b, 1, 1, front, "crafting_table"); put(b, 2, 1, front, "furnace[facing=north]");
                put(b, right, 1, front, "bookshelf"); put(b, right, 2, front, "potted_fern");
                plant(b, 2, 1); runner(b, "light_blue");
            }
            case "office_space" -> {
                desk(b, 2, 3); desk(b, 6, 3); desk(b, 2, 5); desk(b, 6, 5);
                plant(b, 1, front); plant(b, right, front); runner(b, "gray");
            }
            case "town_hall", "courthouse", "state_capitol" -> {
                row(b, b.doorX - 1, b.doorX + 1, 1, 3, "smooth_quartz_slab[type=top]");
                put(b, b.doorX, 2, 3, "lantern");
                plant(b, 1, front); plant(b, right, front); plant(b, 1, 2); plant(b, right, 2);
                runner(b, "red");
            }
            case "library" -> {
                dining(b, 4, 5); dining(b, 8, 5); dining(b, 4, 7); dining(b, 8, 7);
                plant(b, 3, front); plant(b, 9, front); runner(b, "green");
            }
            case "school" -> {
                row(b, 5, 7, 1, 3, "smooth_quartz_slab[type=top]"); put(b, 5, 2, 3, "potted_oak_sapling");
                put(b, 1, 1, front, "bookshelf"); put(b, right, 1, front, "bookshelf"); runner(b, "yellow");
            }
            case "infirmary" -> {
                put(b, 8, 1, 1, "iron_bars"); put(b, 8, 2, 1, "iron_bars");
                put(b, 1, 1, 4, "smooth_quartz_slab[type=top]"); put(b, 2, 1, 4, "smooth_quartz_slab[type=top]");
                sofa(b, 7, 9, front, "white"); plant(b, 1, front); runner(b, "red");
            }
            case "warehouse" -> {
                for (int x : new int[]{5, 6, 10, 11}) for (int z : new int[]{5, 8}) {
                    put(b, x, 1, z, "barrel[facing=up]");
                    if (x % 5 == 0) put(b, x, 2, z, "barrel[facing=up]");
                }
                desk(b, 2, front - 2);
            }
            case "factory" -> {
                for (int x = 3; x <= 13; x += 5) { put(b, x, 1, 3, "piston[facing=up]"); put(b, x, 2, 3, "iron_bars"); }
                put(b, 1, 1, 9, "crafting_table"); put(b, 2, 1, 9, "smithing_table");
                put(b, 14, 1, 9, "barrel[facing=up]"); put(b, 15, 1, 9, "barrel[facing=up]"); runner(b, "yellow");
            }
            case "commercial_space", "music_store" -> {
                if (b.type.equals("music_store")) aisles(b, 4, "note_block", "purple_wool");
                else { aisles(b, 4, "melon", "pumpkin", "hay_block"); coolers(b, 5, 5); }
                row(b, 1, 2, 1, 3, "smooth_quartz_slab[type=top]"); put(b, 1, 2, 3, "lever[face=floor]");
                put(b, right, 1, 3, "barrel[facing=up]"); put(b, right, 1, 4, "barrel[facing=up]"); put(b, right, 2, 4, "potted_fern");
                plant(b, 1, front); runner(b, "lime");
            }
            case "butcher" -> {
                row(b, 1, 2, 1, 3, "smooth_quartz_slab[type=top]"); row(b, 4, right, 1, 3, "smooth_quartz_slab[type=top]");
                put(b, 1, 2, 3, "red_carpet"); put(b, right, 2, 3, "lever[face=floor]");
                put(b, right, 1, 4, "iron_block"); put(b, right, 2, 4, "light_blue_stained_glass");
                runner(b, "red");
            }
            case "greenhouse", "prison", "stable" -> { }
            default -> { // homes of a trade: counter, stock and a place to sit
                put(b, 1, 1, 3, "spruce_slab[type=top]"); put(b, 1, 2, 3, "lantern");
                put(b, right, 1, 3, "stripped_oak_log"); // a crate (a barrel would reclassify the shop)
                put(b, right, 1, front, "spruce_stairs[facing=east]");
                plant(b, 1, front); runner(b, "gray");
            }
        }
    }
}
