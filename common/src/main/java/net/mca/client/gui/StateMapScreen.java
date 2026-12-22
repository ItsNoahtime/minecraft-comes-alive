package net.mca.client.gui;

import net.mca.cobalt.network.NetworkHandler;
import net.mca.network.c2s.CreateStateMessage;
import net.mca.network.c2s.DeleteStateMessage;
import net.mca.network.c2s.GetStateMapRequest;
import net.mca.network.c2s.PaintStateChunksMessage;
import net.mca.network.c2s.ToggleStateLockMessage;
import net.mca.politics.PoliticalState;
import net.mca.politics.StateMapData;
import net.mca.util.compat.ButtonWidget;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Full-screen map of the chunks around the player. Two layers: states and counties. Pick a state, pick a brush size and paint chunks into it
 * (left mouse), or erase them (right mouse). Villages whose centre lies inside a state's territory join that state.
 */
public class StateMapScreen extends ExtendedScreen {
    private static final int[] ZOOM_RADII = {8, 12, 16, 24, 32, 48, 64, 96, 128, 192, 256, 512, 1024};
    private static final int[] BRUSH_RADII = {0, 1, 2, 4};
    private static StateMapData latest;

    private int zoom = 3;
    private double panChunkX = 0;
    private double panChunkZ = 0;
    private boolean panning = false;
    private double lastPanMouseX;
    private double lastPanMouseY;
    private int brush = 1;
    private boolean eraseMode = false;
    private boolean countyLayer = false;
    private boolean terrainEnabled = true;
    private int selectedState = -1;
    private int listOffset = 0;
    private boolean awaitingNewState = false;
    private String status = "";

    private TextFieldWidget nameField;
    private String typedName = "";

    // local, not yet confirmed edits: chunk key -> state id (-1 means erased)
    private final Map<Long, Integer> preview = new HashMap<>();
    private final List<Long> pending = new ArrayList<>();
    private final Set<Long> strokeCells = new HashSet<>();
    private boolean painting = false;
    private boolean strokeErase = false;

    // map geometry
    private int mapX;
    private int mapY;
    private int mapSize;

    public StateMapScreen() {
        super(Text.literal("State Map"));
    }

    public static void receive(StateMapData data) {
        latest = data;
        if (MinecraftClient.getInstance().currentScreen instanceof StateMapScreen screen) {
            screen.onData();
        }
    }

    private void onData() {
        preview.clear();
        if (latest == null) return;
        if (awaitingNewState) {
            awaitingNewState = false;
            int newest = -1;
            for (StateMapData.StateInfo info : drawnStates()) {
                if (info.id > newest) newest = info.id;
            }
            if (newest >= 0) selectedState = newest;
        }
        if (selectedState >= 0 && (infoFor(selectedState) == null || !infoFor(selectedState).drawn)) {
            selectedState = -1;
        }
        rebuild();
    }

    @Override
    public boolean shouldPause() {
        return false; // the server must keep running so our brush strokes get applied
    }

    @Override
    public void init() {
        NetworkHandler.sendToServer(new GetStateMapRequest());
        rebuild();
    }

    private StateMapData.StateInfo infoFor(int id) {
        if (latest == null) return null;
        return countyLayer ? latest.getCounty(id) : latest.get(id);
    }

    private List<StateMapData.StateInfo> drawnStates() {
        List<StateMapData.StateInfo> result = new ArrayList<>();
        if (latest != null) {
            for (StateMapData.StateInfo info : (countyLayer ? latest.counties : latest.states)) {
                if (info.drawn) result.add(info);
            }
        }
        return result;
    }

    private void rebuild() {
        if (nameField != null) typedName = nameField.getText();
        clearChildren();

        mapSize = Math.max(60, Math.min(width - 150, height - 34));
        mapX = 8;
        mapY = 24;
        int px = mapX + mapSize + 8;
        int pw = Math.max(90, Math.min(150, width - px - 6));

        addDrawableChild(new ButtonWidget(5, 3, 20, 18, Text.translatable("gui.button.backarrow"), b -> close()));

        int y = 24;
        int half = pw / 2 - 1;
        addDrawableChild(new ButtonWidget(px, y, half, 20, Text.literal("Brush " + (BRUSH_RADII[brush] * 2 + 1) + "x" + (BRUSH_RADII[brush] * 2 + 1)), b -> {
            brush = (brush + 1) % BRUSH_RADII.length;
            rebuild();
        }));
        addDrawableChild(new ButtonWidget(px + half + 2, y, half, 20, Text.literal(eraseMode ? "Erase" : "Paint"), b -> {
            eraseMode = !eraseMode;
            rebuild();
        }));
        y += 22;
        addDrawableChild(new ButtonWidget(px, y, pw, 20, Text.literal("Layer: " + (countyLayer ? "Counties" : "States")), b -> {
            countyLayer = !countyLayer;
            selectedState = -1;
            listOffset = 0;
            preview.clear();
            pending.clear();
            rebuild();
        }));
        y += 22;
        addDrawableChild(new ButtonWidget(px, y, pw, 20, Text.literal("Terrain: " + (terrainEnabled ? "On" : "Off")), b -> {
            terrainEnabled = !terrainEnabled;
            rebuild();
        }));
        y += 22;
        ButtonWidget zoomIn = addDrawableChild(new ButtonWidget(px, y, half, 20, Text.literal("Zoom +"), b -> {
            zoom = Math.max(0, zoom - 1);
            rebuild();
        }));
        ButtonWidget zoomOut = addDrawableChild(new ButtonWidget(px + half + 2, y, half, 20, Text.literal("Zoom -"), b -> {
            zoom = Math.min(ZOOM_RADII.length - 1, zoom + 1);
            rebuild();
        }));
        zoomIn.active = zoom > 0;
        zoomOut.active = zoom < ZOOM_RADII.length - 1;
        y += 26;

        // state list
        List<StateMapData.StateInfo> states = drawnStates();
        int bottomY = height - 70;
        int rows = Math.max(1, (bottomY - (y + 12)) / 21);
        listOffset = Math.max(0, Math.min(listOffset, Math.max(0, states.size() - rows)));
        ButtonWidget up = addDrawableChild(new ButtonWidget(px + pw - 40, y - 2, 19, 14, Text.literal("^"), b -> {
            listOffset = Math.max(0, listOffset - 1);
            rebuild();
        }));
        ButtonWidget down = addDrawableChild(new ButtonWidget(px + pw - 20, y - 2, 19, 14, Text.literal("v"), b -> {
            listOffset++;
            rebuild();
        }));
        up.active = listOffset > 0;
        down.active = listOffset + rows < states.size();
        y += 12;
        for (int i = listOffset; i < Math.min(states.size(), listOffset + rows); i++) {
            StateMapData.StateInfo info = states.get(i);
            ButtonWidget row = addDrawableChild(new ButtonWidget(px + 12, y, pw - 12, 20, Text.literal(textRenderer.trimToWidth(info.name, pw - 20)), b -> {
                selectedState = info.id;
                rebuild();
            }));
            row.active = info.id != selectedState;
            y += 21;
        }

        // create / delete
        nameField = addDrawableChild(new TextFieldWidget(textRenderer, px, height - 66, pw, 18, Text.literal(countyLayer ? "County name" : "State name")));
        nameField.setMaxLength(24);
        nameField.setText(typedName);
        addDrawableChild(new ButtonWidget(px, height - 46, half, 20, Text.literal(countyLayer ? "New County" : "New State"), b -> {
            awaitingNewState = true;
            int color = PoliticalState.PALETTE[(drawnStates().size() + (countyLayer ? 5 : 0)) % PoliticalState.PALETTE.length];
            NetworkHandler.sendToServer(new CreateStateMessage(nameField.getText(), color, countyLayer));
            typedName = "";
            nameField.setText("");
            status = countyLayer ? "Creating county..." : "Creating state...";
        }));
        ButtonWidget delete = addDrawableChild(new ButtonWidget(px + half + 2, height - 46, half, 20, Text.literal("Delete"), b -> {
            NetworkHandler.sendToServer(new DeleteStateMessage(selectedState, countyLayer));
            selectedState = -1;
            status = countyLayer ? "County deleted." : "State deleted.";
        }));
        delete.active = selectedState >= 0 && (countyLayer || (infoFor(selectedState) != null && !infoFor(selectedState).locked));
        if (!countyLayer) {
            StateMapData.StateInfo selected = infoFor(selectedState);
            ButtonWidget lock = addDrawableChild(new ButtonWidget(px, height - 24, pw, 20,
                    Text.literal(selected != null && selected.locked ? "Unlock State" : "Lock State"), b -> {
                if (selectedState >= 0) NetworkHandler.sendToServer(new ToggleStateLockMessage(selectedState));
            }));
            lock.active = selected != null;
        }
    }

    private int radius() {
        return ZOOM_RADII[zoom];
    }

    private int effectiveOwner(long key) {
        Integer local = preview.get(key);
        if (local != null) return local;
        if (latest == null) return -1;
        return (countyLayer ? latest.countyOwners : latest.owners).getOrDefault(key, -1);
    }

    /** Owner in the layer that is not being edited, drawn only as outlines. */
    private int otherOwner(long key) {
        if (latest == null) return -1;
        return (countyLayer ? latest.owners : latest.countyOwners).getOrDefault(key, -1);
    }

    /** Election-style tilt/lean/likely/solid shade, Democrat-positive. */
    private int partisanColor(StateMapData.StateInfo info) {
        if (info.leanLabel.startsWith("I+")) return 0xD9A520; // independents lead
        float lean = info.lean;
        float margin = Math.abs(lean);
        int neutral = 0x858585;
        int target = lean >= 0 ? 0x1769E0 : 0xD83A3A;
        // Tilt: under 1%; Lean: 1–5%; Likely: 5–15%; Solid: 15% or more.
        if (margin >= 0.15f) return target;
        if (margin >= 0.05f) return blendPartisan(neutral, target, 0.68f);
        if (margin >= 0.01f) return blendPartisan(neutral, target, 0.42f);
        if (margin > 0.0f) return blendPartisan(neutral, target, 0.20f);
        return neutral;
    }

    private int blendPartisan(int from, int to, float amount) {
        int r = Math.round(((from >> 16) & 255) * (1 - amount) + ((to >> 16) & 255) * amount);
        int g = Math.round(((from >> 8) & 255) * (1 - amount) + ((to >> 8) & 255) * amount);
        int b = Math.round((from & 255) * (1 - amount) + (to & 255) * amount);
        return (r << 16) | (g << 8) | b;
    }

    /** Draws a 4x4 surface sample from the actual loaded Minecraft chunk using vanilla map colours. */
    private void drawTerrainChunk(DrawContext context, int chunkX, int chunkZ, int x0, int y0, int x1, int y1) {
        if (client == null || client.world == null) return;
        for (int sx = 0; sx < 4; sx++) {
            for (int sz = 0; sz < 4; sz++) {
                int blockX = chunkX * 16 + sx * 4 + 2;
                int blockZ = chunkZ * 16 + sz * 4 + 2;
                int surfaceY = client.world.getTopY(Heightmap.Type.WORLD_SURFACE, blockX, blockZ) - 1;
                BlockPos pos = new BlockPos(blockX, Math.max(client.world.getBottomY(), surfaceY), blockZ);
                int color = client.world.getBlockState(pos).getMapColor(client.world, pos).color;
                if (color == 0) color = 0x30343a;
                int sx0 = x0 + Math.round((x1 - x0) * sx / 4.0f);
                int sx1 = x0 + Math.round((x1 - x0) * (sx + 1) / 4.0f);
                int sy0 = y0 + Math.round((y1 - y0) * sz / 4.0f);
                int sy1 = y0 + Math.round((y1 - y0) * (sz + 1) / 4.0f);
                context.fill(sx0, sy0, sx1, sy1, 0xff000000 | (color & 0xFFFFFF));
            }
        }
    }

    private boolean isLoaded(int chunkX, int chunkZ) {
        if (client == null || client.world == null) return false;
        return client.world.getChunkManager().isChunkLoaded(chunkX, chunkZ);
    }

    private int playerChunkX() {
        return client != null && client.player != null ? client.player.getBlockPos().getX() >> 4 : 0;
    }

    private int playerChunkZ() {
        return client != null && client.player != null ? client.player.getBlockPos().getZ() >> 4 : 0;
    }

    private int firstChunkX() { return playerChunkX() + (int) Math.round(panChunkX) - radius(); }
    private int firstChunkZ() { return playerChunkZ() + (int) Math.round(panChunkZ) - radius(); }

    private void drawTerrainSamples(DrawContext context, int[] samples, int x0, int y0, int x1, int y1) {
        if (samples == null || samples.length != 16) return;
        for (int sx = 0; sx < 4; sx++) {
            for (int sz = 0; sz < 4; sz++) {
                int color = samples[sx * 4 + sz];
                if (color == 0) color = 0x30343a;
                int px0 = x0 + Math.round((x1 - x0) * sx / 4.0f);
                int px1 = x0 + Math.round((x1 - x0) * (sx + 1) / 4.0f);
                int py0 = y0 + Math.round((y1 - y0) * sz / 4.0f);
                int py1 = y0 + Math.round((y1 - y0) * (sz + 1) / 4.0f);
                context.fill(px0, py0, px1, py1, 0xff000000 | (color & 0xFFFFFF));
            }
        }
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        renderBackground(context);
        context.drawTextWithShadow(textRenderer, Text.literal((countyLayer ? "County Map" : "Country Map") + "  -  left paints, right erases, middle-drag pans, wheel zooms  |  Terrain " + (terrainEnabled ? "ON" : "OFF")), 30, 8, 0xffe4c879);

        int n = radius() * 2 + 1;
        // At country scale, aggregate several world chunks into one screen cell. This keeps
        // far-out zoom responsive instead of allocating millions of tiny rectangles.
        int renderStride = Math.max(1, (int) Math.ceil(n / (double) Math.max(1, mapSize)));
        int renderCells = (n + renderStride - 1) / renderStride;
        float cell = mapSize / (float) renderCells;
        float chunkCell = mapSize / (float) n;
        int firstX = firstChunkX();
        int firstZ = firstChunkZ();

        context.fill(mapX - 2, mapY - 2, mapX + mapSize + 2, mapY + mapSize + 2, 0xff000000);
        context.fill(mapX, mapY, mapX + mapSize, mapY + mapSize, 0xff14161a);

        int[][] owner = new int[renderCells][renderCells];
        int[][] other = new int[renderCells][renderCells];
        boolean[][] loaded = new boolean[renderCells][renderCells];
        boolean[][] exploredCells = new boolean[renderCells][renderCells];
        long[][] chunkKeys = new long[renderCells][renderCells];
        Map<Integer, double[]> centroids = new HashMap<>();
        for (int i = 0; i < renderCells; i++) {
            for (int j = 0; j < renderCells; j++) {
                int cx = firstX + Math.min(n - 1, i * renderStride + renderStride / 2);
                int cz = firstZ + Math.min(n - 1, j * renderStride + renderStride / 2);
                long key = StateMapData.key(cx, cz);
                chunkKeys[i][j] = key;
                loaded[i][j] = isLoaded(cx, cz);
                owner[i][j] = effectiveOwner(key);
                other[i][j] = otherOwner(key);
                exploredCells[i][j] = latest != null && latest.explored.contains(key);
                if (owner[i][j] >= 0) {
                    double[] c = centroids.computeIfAbsent(owner[i][j], k -> new double[3]);
                    c[0] += i + 0.5;
                    c[1] += j + 0.5;
                    c[2] += 1;
                }
            }
        }
        for (int i = 0; i < renderCells; i++) {
            for (int j = 0; j < renderCells; j++) {
                int x0 = mapX + Math.round(i * cell);
                int x1 = mapX + Math.round((i + 1) * cell);
                int y0 = mapY + Math.round(j * cell);
                int y1 = mapY + Math.round((j + 1) * cell);
                StateMapData.StateInfo info = owner[i][j] >= 0 && latest != null ? infoFor(owner[i][j]) : null;
                long chunkKey = chunkKeys[i][j];
                boolean explored = exploredCells[i][j];
                int sampleX = StateMapData.chunkX(chunkKey);
                int sampleZ = StateMapData.chunkZ(chunkKey);
                if (terrainEnabled) {
                    // Prefer live vanilla map-colour sampling for every currently loaded chunk,
                    // not only chunks previously visited by a player. Fall back to persisted
                    // samples for unloaded chunks that have been explored before.
                    int[] savedTerrain = latest == null ? null : latest.terrainSamples.get(chunkKey);
                    if (loaded[i][j]) drawTerrainChunk(context, sampleX, sampleZ, x0, y0, x1, y1);
                    else if (savedTerrain != null) drawTerrainSamples(context, savedTerrain, x0, y0, x1, y1);
                    else if (explored) context.fill(x0, y0, x1, y1, 0xff30343a);
                    else context.fill(x0, y0, x1, y1, 0xff111318);
                } else if (explored) {
                    context.fill(x0, y0, x1, y1, 0xff34383d);
                } else {
                    context.fill(x0, y0, x1, y1, 0xff111318);
                }
                if (info != null) {
                    // Colored only by partisan lean, never by the state's palette color.
                    context.fill(x0, y0, x1, y1, ((loaded[i][j] ? 0xD0 : 0xB8) << 24) | partisanColor(info));
                }
                if (cell >= 5 && loaded[i][j]) {
                    context.fill(x0, y0, x1, y0 + 1, 0x18ffffff);
                    context.fill(x0, y0, x0 + 1, y1, 0x18ffffff);
                }
                int faint = countyLayer ? 0x90ffffff : 0xa0101010;
                if (other[i][j] >= 0) {
                    if (i + 1 < renderCells && other[i + 1][j] != other[i][j]) context.fill(x1 - 1, y0, x1, y1, faint);
                    if (i > 0 && other[i - 1][j] != other[i][j]) context.fill(x0, y0, x0 + 1, y1, faint);
                    if (j + 1 < renderCells && other[i][j + 1] != other[i][j]) context.fill(x0, y1 - 1, x1, y1, faint);
                    if (j > 0 && other[i][j - 1] != other[i][j]) context.fill(x0, y0, x1, y0 + 1, faint);
                }
                if (info != null) {
                    if (i + 1 < renderCells && owner[i + 1][j] != owner[i][j]) context.fill(x1 - 1, y0, x1, y1, 0xf0ffffff);
                    if (i > 0 && owner[i - 1][j] != owner[i][j]) context.fill(x0, y0, x0 + 1, y1, 0xf0ffffff);
                    if (j + 1 < renderCells && owner[i][j + 1] != owner[i][j]) context.fill(x0, y1 - 1, x1, y1, 0xf0ffffff);
                    if (j > 0 && owner[i][j - 1] != owner[i][j]) context.fill(x0, y0, x1, y0 + 1, 0xf0ffffff);
                }
            }
        }

        // state names
        for (Map.Entry<Integer, double[]> entry : centroids.entrySet()) {
            double[] c = entry.getValue();
            StateMapData.StateInfo info = latest == null ? null : infoFor(entry.getKey());
            if (info == null || c[2] < 4) continue;
            int sx = mapX + (int) (c[0] / c[2] * cell);
            int sy = mapY + (int) (c[1] / c[2] * cell);
            context.drawCenteredTextWithShadow(textRenderer, Text.literal(info.name), sx, sy - 4, 0xffffffff);
            context.drawCenteredTextWithShadow(textRenderer, Text.literal(info.leanLabel), sx, sy + 7, 0xffe6e6e6);
        }

        // Always-visible election results panel: election outcomes remain available on the map
        // instead of being delivered only as chat announcements.
        if (latest != null) {
            int panelX = mapX + 6;
            int panelY = mapY + 6;
            int panelWidth = Math.min(250, Math.max(150, mapSize - 12));
            int lineHeight = 11;
            int visibleLines = Math.min(latest.electionResults.size() > 5 ? 4 : 5, latest.electionResults.size());
            int panelHeight = 18 + Math.max(1, visibleLines + (latest.electionResults.size() > visibleLines ? 1 : 0)) * lineHeight;
            context.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, 0xd9101218);
            context.fill(panelX, panelY, panelX + panelWidth, panelY + 1, 0xffd5b45c);
            context.drawTextWithShadow(textRenderer, Text.literal("ELECTION RESULTS"), panelX + 5, panelY + 4, 0xffffd76a);
            if (latest.electionResults.isEmpty()) {
                context.drawTextWithShadow(textRenderer, Text.literal("No results recorded yet"), panelX + 5, panelY + 17, 0xffdddddd);
            } else {
                for (int i = 0; i < visibleLines; i++) {
                    String result = textRenderer.trimToWidth(latest.electionResults.get(i), panelWidth - 10);
                    context.drawTextWithShadow(textRenderer, Text.literal(result), panelX + 5,
                            panelY + 17 + i * lineHeight, 0xffeeeeee);
                }
                if (latest.electionResults.size() > visibleLines) {
                    context.drawTextWithShadow(textRenderer,
                            Text.literal("+ " + (latest.electionResults.size() - visibleLines) + " more races"),
                            panelX + 5, panelY + 17 + visibleLines * lineHeight, 0xffaaaaaa);
                }
            }
        }

        // color key along the bottom of the map
        int[] key = {0x1769E0, blendPartisan(0x858585, 0x1769E0, 0.42f), 0x858585, blendPartisan(0x858585, 0xD83A3A, 0.42f), 0xD83A3A, 0xD9A520};
        String[] names = {"Solid D", "Lean D", "Even/none", "Lean R", "Solid R", "Ind."};
        int keyX = mapX + 4;
        int keyY = mapY + mapSize - 12;
        for (int i = 0; i < key.length; i++) {
            int keyWidth = textRenderer.getWidth(names[i]) + 14;
            context.fill(keyX, keyY - 2, keyX + keyWidth, keyY + 10, 0xd9101218);
            context.fill(keyX + 2, keyY, keyX + 9, keyY + 7, 0xff000000 | key[i]);
            context.drawTextWithShadow(textRenderer, Text.literal(names[i]), keyX + 11, keyY, 0xffffffff);
            keyX += keyWidth + 2;
        }

        // towns
        if (latest != null) {
            for (StateMapData.TownInfo town : latest.towns) {
                int tx = mapX + (int) ((town.x / 16.0 - firstX) * chunkCell);
                int ty = mapY + (int) ((town.z / 16.0 - firstZ) * chunkCell);
                if (tx < mapX || ty < mapY || tx >= mapX + mapSize || ty >= mapY + mapSize) continue;
                context.fill(tx - 2, ty - 2, tx + 2, ty + 2, 0xff000000);
                context.fill(tx - 1, ty - 1, tx + 1, ty + 1, 0xffffd34e);
            }
        }

        // the player
        if (client != null && client.player != null) {
            int px = mapX + (int) ((client.player.getX() / 16.0 - firstX) * chunkCell);
            int py = mapY + (int) ((client.player.getZ() / 16.0 - firstZ) * chunkCell);
            context.fill(px - 2, py - 2, px + 3, py + 3, 0xff000000);
            context.fill(px - 1, py - 1, px + 2, py + 2, 0xffff00ff);
        }

        // brush outline and tooltip
        boolean insideMap = isInsideMap(mouseX, mouseY);
        if (insideMap) {
            int ri = Math.min(renderCells - 1, (int) ((mouseX - mapX) / cell));
            int rj = Math.min(renderCells - 1, (int) ((mouseY - mapY) / cell));
            int ci = Math.min(n - 1, ri * renderStride + renderStride / 2);
            int cj = Math.min(n - 1, rj * renderStride + renderStride / 2);
            int b = BRUSH_RADII[brush];
            int ox0 = mapX + Math.round(Math.max(0, ri - b) * cell);
            int oy0 = mapY + Math.round(Math.max(0, rj - b) * cell);
            int ox1 = mapX + Math.round(Math.min(renderCells, ri + b + 1) * cell);
            int oy1 = mapY + Math.round(Math.min(renderCells, rj + b + 1) * cell);
            int outline = eraseMode ? 0xffff6060 : 0xffffffff;
            context.fill(ox0, oy0, ox1, oy0 + 1, outline);
            context.fill(ox0, oy1 - 1, ox1, oy1, outline);
            context.fill(ox0, oy0, ox0 + 1, oy1, outline);
            context.fill(ox1 - 1, oy0, ox1, oy1, outline);

            int cx = firstX + ci;
            int cz = firstZ + cj;
            StateMapData.StateInfo hovered = latest == null || owner[ri][rj] < 0 ? null : infoFor(owner[ri][rj]);
            List<Text> tip = new ArrayList<>();
            tip.add(Text.literal("Chunk " + cx + ", " + cz + "  (block " + (cx * 16) + ", " + (cz * 16) + ")"));
            tip.add(Text.literal(hovered == null ? "Unclaimed" : (countyLayer ? "County: " : "State: ") + hovered.name).formatted(Formatting.GRAY));
            if (hovered != null) tip.add(Text.literal("Partisan lean: " + hovered.leanLabel + "  (" + Math.round(Math.abs(hovered.lean) * 100) + "% D/R margin)").formatted(Formatting.AQUA));
            StateMapData.StateInfo otherInfo = null;
            if (latest != null && other[ri][rj] >= 0) {
                otherInfo = countyLayer ? latest.get(other[ri][rj]) : latest.getCounty(other[ri][rj]);
            }
            if (otherInfo != null) tip.add(Text.literal((countyLayer ? "State: " : "County: ") + otherInfo.name).formatted(Formatting.DARK_GRAY));
            if (!loaded[ri][rj]) tip.add(Text.literal("Not loaded, can't be painted").formatted(Formatting.RED));
            context.drawTooltip(textRenderer, tip, mouseX, mouseY);
        }

        // status line under the map
        StateMapData.StateInfo selected = latest == null ? null : infoFor(selectedState);
        String line = selected == null ? "Pick or create a " + (countyLayer ? "county" : "state") + " on the right, then paint." : "Painting: " + selected.name + (selected.locked ? " (LOCKED)" : (eraseMode ? " (erase mode)" : ""));
        context.drawTextWithShadow(textRenderer, Text.literal(status.isEmpty() ? line : status), mapX, mapY + mapSize + 5, 0xffffffff);
        if (latest == null) {
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("Loading..."), mapX + mapSize / 2, mapY + mapSize / 2, 0xffaaaaaa);
        }
        if (selected != null) {
            int px = mapX + mapSize + 8;
            context.fill(px, 24 + 22 * 2 + 1, px + 8, 24 + 22 * 2 + 9, 0xff000000 | partisanColor(selected));
        }

        super.render(context, mouseX, mouseY, delta);
    }

    private boolean isInsideMap(double mx, double my) {
        return mx >= mapX && my >= mapY && mx < mapX + mapSize && my < mapY + mapSize;
    }

    private void applyBrush(double mx, double my) {
        int n = radius() * 2 + 1;
        float cell = mapSize / (float) n;
        int ci = Math.min(n - 1, Math.max(0, (int) ((mx - mapX) / cell)));
        int cj = Math.min(n - 1, Math.max(0, (int) ((my - mapY) / cell)));
        if (!strokeErase && selectedState < 0) {
            status = "Pick or create a " + (countyLayer ? "county" : "state") + " first.";
            return;
        }
        StateMapData.StateInfo selectedInfo = infoFor(selectedState);
        if (!countyLayer && !strokeErase && selectedInfo != null && selectedInfo.locked) {
            status = "This state is locked. Unlock it before editing.";
            return;
        }
        status = "";
        int b = BRUSH_RADII[brush] * Math.max(1, (int) Math.ceil(n / (double) Math.max(1, mapSize)));
        for (int dx = -b; dx <= b; dx++) {
            for (int dz = -b; dz <= b; dz++) {
                int i = ci + dx;
                int j = cj + dz;
                if (i < 0 || j < 0 || i >= n || j >= n) continue;
                int cx = firstChunkX() + i;
                int cz = firstChunkZ() + j;
                if (!isLoaded(cx, cz)) continue;
                long key = StateMapData.key(cx, cz);
                if (!strokeCells.add(key)) continue;
                int target = strokeErase ? -1 : selectedState;
                if (effectiveOwner(key) == target) continue;
                preview.put(key, target);
                pending.add(key);
            }
        }
        if (pending.size() >= 64) flush();
    }

    private void flush() {
        if (pending.isEmpty()) return;
        long[] chunks = new long[pending.size()];
        for (int i = 0; i < chunks.length; i++) chunks[i] = pending.get(i);
        pending.clear();
        NetworkHandler.sendToServer(new PaintStateChunksMessage(strokeErase ? -1 : selectedState, chunks, strokeErase, countyLayer));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 2 && isInsideMap(mouseX, mouseY)) {
            panning = true;
            lastPanMouseX = mouseX;
            lastPanMouseY = mouseY;
            return true;
        }
        if ((button == 0 || button == 1) && isInsideMap(mouseX, mouseY)) {
            painting = true;
            strokeErase = eraseMode || button == 1;
            strokeCells.clear();
            applyBrush(mouseX, mouseY);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (panning) {
            float cell = mapSize / (float) (radius() * 2 + 1);
            panChunkX -= deltaX / Math.max(0.35f, cell);
            panChunkZ -= deltaY / Math.max(0.35f, cell);
            lastPanMouseX = mouseX;
            lastPanMouseY = mouseY;
            return true;
        }
        if (painting && isInsideMap(mouseX, mouseY)) {
            applyBrush(mouseX, mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (panning && button == 2) {
            panning = false;
            return true;
        }
        if (painting) {
            painting = false;
            flush();
            strokeCells.clear();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (isInsideMap(mouseX, mouseY)) {
            int next = amount > 0 ? Math.max(0, zoom - 1) : Math.min(ZOOM_RADII.length - 1, zoom + 1);
            if (next != zoom) {
                zoom = next;
                rebuild();
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, amount);
    }

    @Override
    public void close() {
        flush();
        super.close();
    }
}
