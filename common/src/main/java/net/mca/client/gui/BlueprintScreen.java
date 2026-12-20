package net.mca.client.gui;

import net.mca.MCA;
import net.mca.client.gui.widget.TooltipButtonWidget;
import net.mca.client.gui.widget.WidgetUtils;
import net.mca.cobalt.network.NetworkHandler;
import net.mca.network.c2s.GetVillageRequest;
import net.mca.network.c2s.GridDistrictMessage;
import net.mca.network.c2s.GetGridDistrictsRequest;
import net.mca.politics.Official;
import net.mca.politics.Party;
import net.mca.politics.PartyTally;
import net.mca.politics.ResidentPolitics;
import net.mca.politics.VillagePolitics;
import net.mca.network.c2s.RenameVillageMessage;
import net.mca.network.c2s.ReportBuildingMessage;
import net.mca.network.c2s.SaveVillageMessage;
import net.mca.resources.BuildingTypes;
import net.mca.resources.Rank;
import net.mca.resources.data.BuildingType;
import net.mca.resources.data.tasks.Task;
import net.mca.server.world.data.Building;
import net.mca.server.world.data.Village;
import net.mca.util.compat.ButtonWidget;
import net.mca.util.localization.FlowingText;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.gui.widget.TexturedButtonWidget;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3i;

import java.util.*;
import java.util.function.Consumer;

public class BlueprintScreen extends ExtendedScreen {
    //gui element Y positions
    private static final int POSITION_TAXES = -60;
    private static final int POSITION_BIRTH = -10;
    private static final int POSITION_MARRIAGE = 40;
    private Village village;
    private int reputation;
    private boolean isVillage;
    private Rank rank;
    private Set<String> completedTasks;
    private String page;
    private ButtonWidget[] buttonTaxes;
    private ButtonWidget[] buttonBirths;
    private ButtonWidget[] buttonMarriage;
    private ButtonWidget buttonPage;
    private int pageNumber = 0;
    // 1.19.3: This needs to be the MC type, DO NOT TOUCH !!!
    private final List<net.minecraft.client.gui.widget.ButtonWidget> catalogButtons = new LinkedList<>();

    private static final Identifier ICON_TEXTURES = MCA.locate("textures/buildings.png");
    private BuildingType selectedBuilding;
    private UUID selectedVillager;

    private int mouseX;
    private int mouseY;

    // partisan lean overlay and the area the player has drawn on the map
    private static final int MAP_SIZE = 75;
    private boolean showLean = false;
    private boolean gridEditMode = false;
    private boolean showDistrictGrid = true;
    private boolean showDistrictOverlay = false;
    private boolean paintingGrid = false;
    private int selectedGridDistrict = 0;
    private final Map<String, Integer> gridPreview = new HashMap<>();
    private static final Map<Integer, Map<String, Integer>> savedGridByState = new HashMap<>();
    private static final Map<Integer, Set<String>> savedFlipByState = new HashMap<>();
    private final Set<String> flipPreview = new HashSet<>();
    private String lastPaintedCell = "";
    private boolean selecting = false;
    private boolean hasSelection = false;
    private int selX0;
    private int selZ0;
    private int selX1;
    private int selZ1;
    private float mapScale = 1.0f;
    private int mapCenterX;
    private int mapCenterZ;
    private int mapScreenY;

    private Map<Rank, List<Task>> tasks;

    public BlueprintScreen() {
        super(Text.literal("Blueprint"));
    }

    public static void receiveGridDistricts(int stateId, Map<String, Integer> districts, Set<String> flips) {
        savedGridByState.put(stateId, new HashMap<>(districts));
        savedFlipByState.put(stateId, new HashSet<>(flips));
    }

    private void saveVillage() {
        NetworkHandler.sendToServer(new SaveVillageMessage(village));
    }

    private void changeTaxes(float d) {
        village.setTaxes(Math.max(0.0f, Math.min(1.0f, village.getTaxes() + d)));
        saveVillage();
    }

    private void changePopulationThreshold(float d) {
        village.setPopulationThreshold(Math.max(0.0f, Math.min(1.0f, village.getPopulationThreshold() + d)));
        saveVillage();
    }

    private void changeMarriageThreshold(float d) {
        village.setMarriageThreshold(Math.max(0.0f, Math.min(1.0f, village.getMarriageThreshold() + d)));
        saveVillage();
    }

    private ButtonWidget[] createValueChanger(int x, int y, int w, int h, Consumer<Boolean> onPress, Text tooltip) {
        ButtonWidget[] buttons = new ButtonWidget[3];

        buttons[1] = addDrawableChild(new ButtonWidget(x - w / 2, y, w / 4, h,
                Text.literal("<<"), b -> onPress.accept(false)));

        buttons[2] = addDrawableChild(new ButtonWidget(x + w / 4, y, w / 4, h,
                Text.literal(">>"), b -> onPress.accept(true)));

        buttons[0] = addDrawableChild(new ButtonWidget(x - w / 4, y, w / 2, h,
                Text.literal(""), b -> {
        },
                tooltip
        ));

        return buttons;
    }

    protected void drawBuildingIcon(DrawContext context, Identifier texture, int x, int y, int u, int v) {
        final MatrixStack matrices = context.getMatrices();
        matrices.push();
        matrices.translate(x - 6.6, y - 6.6, 0);
        matrices.scale(0.66f, 0.66f, 0.66f);
        context.drawTexture(texture, 0, 0, u, v, 20, 20);
        matrices.pop();
    }

    @Override
    public void init() {
        NetworkHandler.sendToServer(new GetVillageRequest());
        NetworkHandler.sendToServer(new GetGridDistrictsRequest());
        setPage("waiting");
    }

    private void setPage(String page) {
        if (page.equals("close")) {
            assert client != null;
            client.setScreen(null);
            return;
        }

        this.page = page;

        clearChildren();

        // back button
        addDrawableChild(new ButtonWidget(5, 5, 20, 20, Text.translatable("gui.button.backarrow"), b -> setPage("close")));

        //page selection
        int bx = width / 2 - 180;
        int by = height / 2 - 56;
        if (!page.equals("rename") && (!page.equals("empty") && !page.equals("waiting") && !page.equals("districts"))) {
            for (String p : new String[]{"map", "rank", "catalog", "villagers", "politics", "rules", "refresh"}) {
                ButtonWidget widget = new ButtonWidget(bx, by, 80, 20, Text.translatable("gui.blueprint." + p), b -> setPage(p));
                addDrawableChild(widget);
                if (page.equals(p)) {
                    widget.active = false;
                }
                by += 22;
            }
        }

        switch (page) {
            case "empty":
                //add building
                bx = width / 2 - 48;
                by = height / 2;
                addDrawableChild(new TooltipButtonWidget(bx - 50, by + 5, 96, 20, "gui.blueprint.addRoom", b -> {
                    NetworkHandler.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.ADD_ROOM));
                    NetworkHandler.sendToServer(new GetVillageRequest());
                    close();
                }));
                addDrawableChild(new TooltipButtonWidget(bx + 50, by + 5, 96, 20, "gui.blueprint.addBuilding", b -> {
                    NetworkHandler.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.ADD));
                    NetworkHandler.sendToServer(new GetVillageRequest());
                    close();
                }));
                break;
            case "refresh":
                NetworkHandler.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.FULL_SCAN));
                NetworkHandler.sendToServer(new GetVillageRequest());
                assert client != null;
                assert client.player != null;
                client.player.sendMessage(Text.translatable("blueprint.refreshed"), true);
                setPage("map");
                break;
            case "advanced":
                //auto-scan
                bx = width / 2 + 180 - 64 - 16;
                by = height / 2 - 56;
                MutableText text = Text.translatable("gui.blueprint.autoScan");
                if (village.isAutoScan()) {
                    text.formatted(Formatting.GREEN);
                } else {
                    text.formatted(Formatting.GRAY).formatted(Formatting.STRIKETHROUGH);
                }
                addDrawableChild(new TooltipButtonWidget(bx, by, 96, 20, text, Text.translatable("gui.blueprint.autoScan.tooltip"), b -> {
                    NetworkHandler.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.AUTO_SCAN));
                    NetworkHandler.sendToServer(new GetVillageRequest());
                    village.toggleAutoScan();
                    setPage(page);
                }));
                by += 22;

                //restrict access
                addDrawableChild(new TooltipButtonWidget(bx, by, 96, 20, "gui.blueprint.restrictAccess", b -> {
                    NetworkHandler.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.FORCE_TYPE, "blocked"));
                    NetworkHandler.sendToServer(new GetVillageRequest());
                }));
                by += 22;

                //add whole building
                addDrawableChild(new TooltipButtonWidget(bx, by, 96, 20, "gui.blueprint.addBuilding", b -> {
                    NetworkHandler.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.ADD));
                    NetworkHandler.sendToServer(new GetVillageRequest());
                }));
                by += 22 * 3;

                //rename village
                if (isVillage) {
                    addDrawableChild(new ButtonWidget(bx, by, 96, 20, Text.translatable("gui.blueprint.renameVillage"), b -> {
                        setPage("rename");
                    }));
                }
            case "map":
                //add building
                bx = width / 2 + 180 - 64 - 16;
                by = height / 2 - 56 + 22 * 3;
                addDrawableChild(new TooltipButtonWidget(bx, by, 96, 20, "gui.blueprint.addRoom", b -> {
                    NetworkHandler.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.ADD_ROOM));
                    NetworkHandler.sendToServer(new GetVillageRequest());
                }));
                by += 22;

                //remove building
                addDrawableChild(new ButtonWidget(bx, by, 96, 20, Text.translatable("gui.blueprint.removeBuilding"), b -> {
                    NetworkHandler.sendToServer(new ReportBuildingMessage(ReportBuildingMessage.Action.REMOVE));
                    NetworkHandler.sendToServer(new GetVillageRequest());
                }));
                by += 22;

                //advanced
                if (!page.equals("advanced")) {
                    addDrawableChild(new ButtonWidget(bx, by, 96, 20, Text.translatable("gui.blueprint.advanced"), b -> {
                        setPage("advanced");
                    }));
                }
                by += 22;

                //partisan lean overlay
                if (page.equals("map")) {
                    MutableText leanText = Text.translatable("gui.blueprint.lean");
                    if (showLean) {
                        leanText.formatted(Formatting.GREEN);
                    }
                    addDrawableChild(new TooltipButtonWidget(bx, by, 96, 20, leanText, Text.translatable("gui.blueprint.lean.tooltip"), b -> {
                        showLean = !showLean;
                        selecting = false;
                        hasSelection = false;
                        setPage("map");
                    }));
                    by += 22;
                    addDrawableChild(new ButtonWidget(bx, by, 96, 20,
                            Text.literal("District Editor"), b -> {
                        gridEditMode = true;
                        showDistrictOverlay = true;
                        setPage("districts");
                    }));
                }

                break;
            case "districts":
                // Dedicated district editor controls. Painting is server-authoritative and autosaved per cell.
                int editorY = height / 2 - 62;
                addDrawableChild(new ButtonWidget(8, editorY, 112, 20,
                        Text.literal(gridEditMode ? "Brush: ON" : "Brush: OFF"), b -> {
                    gridEditMode = !gridEditMode;
                    paintingGrid = false;
                    setPage("districts");
                }));
                addDrawableChild(new ButtonWidget(8, editorY + 23, 112, 20,
                        Text.literal(showDistrictGrid ? "Grid: ON" : "Grid: OFF"), b -> {
                    showDistrictGrid = !showDistrictGrid;
                    setPage("districts");
                }));
                addDrawableChild(new ButtonWidget(8, editorY + 46, 112, 20,
                        Text.literal("District: CD-" + (selectedGridDistrict + 1)), b -> {
                    selectedGridDistrict = (selectedGridDistrict + 1) % 5;
                    setPage("districts");
                }));
                addDrawableChild(new ButtonWidget(8, editorY + 69, 112, 20,
                        Text.literal("Back to Map"), b -> {
                    gridEditMode = false;
                    setPage("map");
                }));
                break;
            case "rank":
                break;
            case "catalog":
                //list catalog button
                int row = 0;
                int col = 0;
                int size = 21;
                int x = width / 2 - 4 * size - 8;
                int y = (int) (height / 2 - 2.0 * size);
                catalogButtons.clear();
                for (BuildingType bt : BuildingTypes.getInstance()) {
                    if (bt.visible()) {
                        TexturedButtonWidget widget = new TexturedButtonWidget(
                                row * size + x + 10, col * size + y - 10, 20, 20, bt.iconU(), bt.iconV() + 20, 20, ICON_TEXTURES, 256, 256, button -> {
                            selectBuilding(bt);
                            button.active = false;
                            catalogButtons.forEach(b -> b.active = true);
                        }, Text.translatable("buildingType." + bt.name()));
                        catalogButtons.add(addDrawableChild(widget));

                        row++;
                        if (row > 4) {
                            row = 0;
                            col++;
                        }
                    }
                }
                break;
            case "villagers":
                addDrawableChild(new ButtonWidget(width / 2 - 24 - 20, height / 2 + 54, 20, 20, Text.literal("<"), b -> {
                    if (pageNumber > 0) {
                        pageNumber--;
                    }
                }));
                addDrawableChild(new ButtonWidget(width / 2 + 24, height / 2 + 54, 20, 20, Text.literal(">"), b -> {
                    if (pageNumber < Math.ceil(village.getPopulation() / 9.0) - 1) {
                        pageNumber++;
                    }
                }));
                buttonPage = addDrawableChild(new ButtonWidget(width / 2 - 24, height / 2 + 54, 48, 20, Text.literal("0/0)"), b -> {
                }));
                break;
            case "rules":
                //taxes
                buttonTaxes = createValueChanger(width / 2, height / 2 + POSITION_TAXES + 10, 80, 20, b -> changeTaxes(b ? 0.125f : -0.125f), Text.translatable("gui.blueprint.tooltip.taxes"));
                toggleButtons(buttonTaxes, false);

                //birth threshold
                buttonBirths = createValueChanger(width / 2, height / 2 + POSITION_BIRTH + 10, 80, 20, b -> changePopulationThreshold(b ? 0.125f : -0.125f), Text.translatable("gui.blueprint.tooltip.births"));
                toggleButtons(buttonBirths, false);

                //marriage threshold
                buttonMarriage = createValueChanger(width / 2, height / 2 + POSITION_MARRIAGE + 10, 80, 20, b -> changeMarriageThreshold(b ? 0.125f : -0.125f), Text.translatable("gui.blueprint.tooltip.marriage"));
                toggleButtons(buttonMarriage, false);
                break;
            case "rename":
                TextFieldWidget field = addDrawableChild(new TextFieldWidget(textRenderer, width / 2 - 65, height / 2 - 16, 130, 20, Text.translatable("gui.blueprint.renameVillage")));
                field.setMaxLength(32);
                field.setText(village.getName());

                addDrawableChild(new ButtonWidget(width / 2 - 66, height / 2 + 8, 64, 20, Text.translatable("gui.blueprint.cancel"), b -> {
                    setPage("map");
                }));
                addDrawableChild(new ButtonWidget(width / 2 + 2, height / 2 + 8, 64, 20, Text.translatable("gui.blueprint.rename"), b -> {
                    NetworkHandler.sendToServer(new RenameVillageMessage(village.getId(), field.getText()));
                    village.setName(field.getText());
                    setPage("map");
                }));
                break;
        }
    }

    private void selectBuilding(BuildingType b) {
        selectedBuilding = b;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void render(DrawContext context, int sizeX, int sizeY, float offset) {
        renderBackground(context);

        assert client != null;
        this.mouseX = (int) (client.mouse.getX() * width / client.getWindow().getFramebufferWidth());
        this.mouseY = (int) (client.mouse.getY() * height / client.getWindow().getFramebufferHeight());

        switch (page) {
            case "waiting" ->
                    context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.waiting"), width / 2, height / 2, 0xffaaaaaa);
                case "empty" ->
                    context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.empty"), width / 2, height / 2 - 20, 0xffaaaaaa);
            case "map" -> {
                renderStats(context);
                renderName(context);
                renderMap(context);
                renderLeanSummary(context);
            }
            case "districts" -> {
                renderName(context);
                renderMap(context);
                renderDistrictInfo(context);
            }
            case "advanced" -> {
                renderName(context);
                renderMap(context);
            }
            case "rank" -> {
                renderTasks(context);
                renderStats(context);
            }
            case "catalog" -> renderCatalog(context);
            case "villagers" -> renderVillagers(context);
            case "politics" -> renderPolitics(context);
            case "rules" -> renderRules(context);
        }

        super.render(context, sizeX, sizeY, offset);
    }

    private void renderName(DrawContext context) {
        final MatrixStack matrices = context.getMatrices();
        //name
        matrices.push();
        matrices.scale(2.0f, 2.0f, 2.0f);
        if (isVillage) {
            context.drawCenteredTextWithShadow(textRenderer, village.getName(), width / 4, height / 4 - 48, 0xffffffff);
        } else {
            context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.settlement"), width / 4, height / 4 - 48, 0xffffffff);
        }
        matrices.pop();
    }

    private void renderStats(DrawContext context) {
        int x = width / 2 + (page.equals("rank") ? -70 : 105);
        int y = height / 2 - 50;

        //rank
        Text rankStr = Text.translatable(rank.getTranslationKey());
        int rankColor = rank.ordinal() == 0 ? 0xffff0000 : 0xffffff00;

        context.drawTextWithShadow(textRenderer, Text.translatable("gui.blueprint.currentRank", rankStr), x, y, rankColor);
        context.drawTextWithShadow(textRenderer, Text.translatable("gui.blueprint.reputation", String.valueOf(reputation)), x, y + 11, rank.ordinal() == 0 ? 0xffff0000 : 0xffffffff);
        context.drawTextWithShadow(textRenderer, Text.translatable("gui.blueprint.buildings", village.getBuildings().size()), x, y + 22, 0xffffffff);
        context.drawTextWithShadow(textRenderer, Text.translatable("gui.blueprint.population", village.getPopulation(), village.getMaxPopulation()), x, y + 33, 0xffffffff);
    }

    private void renderMap(DrawContext context) {
        final MatrixStack matrices = context.getMatrices();
        int mapSize = getMapSize();
        int y = height / 2 + 8;
        WidgetUtils.drawRectangle(context, width / 2 - mapSize, y - mapSize, width / 2 + mapSize, y + mapSize, 0xffffff88);

        //hint
        if (!village.isAutoScan() && village.getBuildings().size() <= 1) {
            context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.autoScanDisabled"), width / 2, height / 2 + 90, 0xaaffffff);
        }

        matrices.push();

        //center and scale the map
        float sc = Math.min((float) mapSize / (village.getBox().getMaxBlockCount() + 3) * 2, 2.0f);
        mapScale = sc;
        mapCenterX = village.getCenter().getX();
        mapCenterZ = village.getCenter().getZ();
        mapScreenY = y;
        int mouseLocalX = (int) ((mouseX - width / 2.0) / sc + village.getCenter().getX());
        int mouseLocalY = (int) ((mouseY - y) / sc + village.getCenter().getZ());
        matrices.translate(width / 2.0, y, 0);
        matrices.scale(sc, sc, 0.0f);
        matrices.translate(-village.getCenter().getX(), -village.getCenter().getZ(), 0);

        //show the players location
        assert client != null;
        ClientPlayerEntity player = client.player;
        if (player != null) {
            WidgetUtils.drawRectangle(context, (int) player.getX() - 1, (int) player.getZ() - 1, (int) player.getX() + 1, (int) player.getZ() + 1, 0xffff00ff);
        }

        // Fixed 16x16-block snap grid. In edit mode, painted cells are previewed in the selected district colour.
        if ((showDistrictOverlay || gridEditMode || page.equals("districts")) && village.getPolitics().stateId >= 0) {
            int half = (int) Math.ceil(mapSize / Math.max(0.05f, sc));
            int minChunkX = Math.floorDiv(mapCenterX - half, 16);
            int maxChunkX = Math.floorDiv(mapCenterX + half, 16);
            int minChunkZ = Math.floorDiv(mapCenterZ - half, 16);
            int maxChunkZ = Math.floorDiv(mapCenterZ + half, 16);
            int[] districtColors = {0x66e34b4b, 0x66477be5, 0x66a34bd1, 0x6654b64b, 0x66e5ce3e};
            for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                    int x0 = cx * 16, z0 = cz * 16;
                    int x1 = x0 + 16, z1 = z0 + 16;
                    String cellKey = cx + "," + cz;
                    Integer district = gridPreview.get(cellKey);
                    if (district == null && village.getPolitics().stateId >= 0) {
                        district = savedGridByState.getOrDefault(village.getPolitics().stateId, Collections.emptyMap()).get(cellKey);
                    }
                    if (district != null) {
                        context.fill(x0, z0, x1, z1, districtColors[Math.floorMod(district, districtColors.length)]);
                        // Draw borders only where a neighbouring cell belongs to another district.
                        Integer north = getDistrictAt(cx, cz - 1);
                        Integer south = getDistrictAt(cx, cz + 1);
                        Integer west = getDistrictAt(cx - 1, cz);
                        Integer east = getDistrictAt(cx + 1, cz);
                        int border = 0xfff4f4f4;
                        if (!Objects.equals(north, district)) context.fill(x0, z0, x1, z0 + 2, border);
                        if (!Objects.equals(south, district)) context.fill(x0, z1 - 2, x1, z1, border);
                        if (!Objects.equals(west, district)) context.fill(x0, z0, x0 + 2, z1, border);
                        if (!Objects.equals(east, district)) context.fill(x1 - 2, z0, x1, z1, border);
                    }
                    boolean flipped = flipPreview.contains(cellKey) || savedFlipByState.getOrDefault(village.getPolitics().stateId, Collections.emptySet()).contains(cellKey);
                    if (flipped) {
                        context.fill(x0, z0, x1, z0 + 3, 0xffffd34e);
                        context.fill(x0, z1 - 3, x1, z1, 0xffffd34e);
                        context.fill(x0, z0, x0 + 3, z1, 0xffffd34e);
                        context.fill(x1 - 3, z0, x1, z1, 0xffffd34e);
                    }
                    if (showDistrictGrid || gridEditMode) {
                        context.fill(x0, z0, x1, z0 + 1, 0x99ffffff);
                        context.fill(x0, z1 - 1, x1, z1, 0x99ffffff);
                        context.fill(x0, z0, x0 + 1, z1, 0x99ffffff);
                        context.fill(x1 - 1, z0, x1, z1, 0x99ffffff);
                    }
                }
            }
        }

        //buildings
        List<Building> hoverBuildings = new LinkedList<>();
        for (Building building : village.getBuildings().values()) {
            if (!building.isComplete()) continue;

            BuildingType bt = building.getBuildingType();
            if (bt.isIcon()) {
                BlockPos c = building.getCenter();
                if (showLean) {
                    PartyTally tally = village.tallyBuilding(building);
                    if (tally.total() > 0) {
                        context.fill(c.getX() - 5, c.getZ() - 5, c.getX() + 5, c.getZ() + 5, tally.getColor(0xc0));
                    }
                }
                drawBuildingIcon(context, ICON_TEXTURES, c.getX(), c.getZ(), bt.iconU(), bt.iconV());

                //tooltip
                int margin = 6;
                if (c.getSquaredDistance(new Vec3i(mouseLocalX, c.getY(), mouseLocalY)) < margin * margin) {
                    hoverBuildings.add(building);
                }
            } else {
                BlockPos p0 = building.getPos0();
                BlockPos p1 = building.getPos1();
                int buildingColor = bt.getColor();
                if (showLean) {
                    PartyTally tally = village.tallyBuilding(building);
                    if (tally.total() > 0) {
                        context.fill(p0.getX(), p0.getZ(), p1.getX(), p1.getZ(), tally.getColor(0xb0));
                        buildingColor = tally.getColor(0xff);
                    } else {
                        // buildings nobody lives in fade into the background
                        buildingColor = (buildingColor & 0x00ffffff) | 0x60000000;
                    }
                }
                WidgetUtils.drawRectangle(context, p0.getX(), p0.getZ(), p1.getX(), p1.getZ(), buildingColor);

                //icon
                if (bt.visible()) {
                    BlockPos c = building.getCenter();
                    drawBuildingIcon(context, ICON_TEXTURES, c.getX(), c.getZ(), bt.iconU(), bt.iconV());
                }

                //tooltip
                int margin = 1;
                if (mouseLocalX >= p0.getX() - margin && mouseLocalX <= p1.getX() + margin && mouseLocalY >= p0.getZ() - margin && mouseLocalY <= p1.getZ() + margin) {
                    hoverBuildings.add(building);
                }
            }
        }

        //the area the player has drawn
        if (showLean && hasSelection) {
            int minX = Math.min(selX0, selX1);
            int maxX = Math.max(selX0, selX1);
            int minZ = Math.min(selZ0, selZ1);
            int maxZ = Math.max(selZ0, selZ1);
            context.fill(minX, minZ, maxX, maxZ, 0x30ffffff);
            WidgetUtils.drawRectangle(context, minX, minZ, maxX, maxZ, 0xffffffff);
        }

        matrices.pop();

        if (page.equals("districts")) {
            renderDistrictLabels(context);
        }

        //sort vertically
        hoverBuildings.sort((a, b) -> b.getCenter().getY() - a.getCenter().getY());

        //get tooltips
        List<List<Text>> tooltips = new LinkedList<>();
        for (Building b : hoverBuildings) {
            tooltips.add(getBuildingTooltip(b));
        }

        //get height
        int h = 0;
        for (List<Text> b : tooltips) {
            h += getTooltipHeight(b) + 9;
        }

        //render
        int py = mouseY - h / 2 + 12;
        for (List<Text> b : tooltips) {
            context.drawTooltip(textRenderer, b, mouseX, py);
            py += getTooltipHeight(b) + 9;
        }
    }

    private List<Text> getBuildingTooltip(Building hoverBuilding) {
        List<Text> lines = new LinkedList<>();

        //name
        BuildingType bt = BuildingTypes.getInstance().getBuildingType(hoverBuilding.getType());
        lines.add(Text.translatable("buildingType." + bt.name()));

        //residents
        for (String name : village.getResidents(hoverBuilding.getId())) {
            lines.add(Text.literal(name));
        }

        //NPC-owned commercial property details
        if (!hoverBuilding.getBusinessName().isEmpty()) {
            lines.add(Text.literal(hoverBuilding.getBusinessName()).formatted(Formatting.GOLD));
            lines.add(Text.literal("Owner: " + hoverBuilding.getBusinessOwner()));
            lines.add(Text.literal("Status: " + (hoverBuilding.isBusinessOpen() ? "Open" : "Closed"))
                    .formatted(hoverBuilding.isBusinessOpen() ? Formatting.GREEN : Formatting.RED));
            lines.add(Text.literal("Employees: " + hoverBuilding.getEmployeeCount()));
            lines.add(Text.literal("Weekly revenue: $" + hoverBuilding.getWeeklyRevenue()));
            lines.add(Text.literal("Business funds: $" + hoverBuilding.getBusinessFunds()));
            lines.add(Text.literal("Property value: $" + hoverBuilding.getPropertyValue()));
        }

        //party mix of the residents
        PartyTally mix = village.tallyBuilding(hoverBuilding);
        if (mix.total() > 0) {
            lines.add(Text.translatable("gui.blueprint.lean.counts", mix.democrats, mix.republicans, mix.independents).styled(st -> st.withColor(mix.getColor(0) & 0xffffff)));
        }

        //present blocks
        for (Map.Entry<Identifier, List<BlockPos>> block : hoverBuilding.getBlocks().entrySet()) {
            lines.add(Text.literal(block.getValue().size() + " x ").append(getBlockName(block.getKey())).formatted(Formatting.GRAY));
        }

        return lines;
    }

    private void renderTasks(DrawContext context) {
        if (rank == null) {
            return;
        }

        int y = height / 2 + 5;
        int x = width / 2 - 70;

        //tasks
        for (Task task : tasks.get(rank.promote())) {
            boolean completed = completedTasks.contains(task.getId());
            Text t = task.getTranslatable().formatted(completed ? Formatting.STRIKETHROUGH : Formatting.RESET);
            context.drawTextWithShadow(textRenderer, t, x, y, completed ? 0xff88ff88 : 0xffff5555);
            y += 11;
        }
    }

    private void renderCatalog(DrawContext context) {
        final MatrixStack matrices = context.getMatrices();
        //title
        matrices.push();
        matrices.scale(2.0f, 2.0f, 2.0f);
        context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.catalogFull"), width / 4, height / 4 - 52, 0xffffffff);
        matrices.pop();

        //explanation
        context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.catalogHint").formatted(Formatting.GRAY), width / 2, height / 2 - 82, 0xffffffff);

        //building
        int x = width / 2 + 35;
        int y = height / 2 - 50;
        if (selectedBuilding != null) {
            //name
            context.drawTextWithShadow(textRenderer, Text.translatable("buildingType." + selectedBuilding.name()), x, y, selectedBuilding.getColor());
            y += 12;

            //description
            List<Text> wrap = FlowingText.wrap(Text.translatable("buildingType." + selectedBuilding.name() + ".description").formatted(Formatting.GRAY).formatted(Formatting.ITALIC), 150);
            for (Text t : wrap) {
                context.drawTextWithShadow(textRenderer, t, x, y, 0xffffffff);
                y += 10;
            }
            y += 24;

            //required blocks
            for (Map.Entry<Identifier, Integer> b : selectedBuilding.getGroups().entrySet()) {
                context.drawTextWithShadow(textRenderer, Text.literal(b.getValue() + " x ").append(getBlockName(b.getKey())), x, y, 0xffffffff);
                y += 10;
            }
        } else {
            //help
            List<Text> wrap = FlowingText.wrap(Text.translatable("gui.blueprint.buildingTypes").formatted(Formatting.GRAY).formatted(Formatting.ITALIC), 150);
            for (Text t : wrap) {
                context.drawTextWithShadow(textRenderer, t, x, y, 0xffffffff);
                y += 10;
            }
        }
    }

    private void renderVillagers(DrawContext context) {
        int maxPages = (int) Math.ceil(village.getPopulation() / 9.0);
        buttonPage.setMessage(Text.literal((pageNumber + 1) + "/" + maxPages));

        List<Map.Entry<UUID, String>> villager = village.getResidentNames().entrySet().stream()
                .sorted(Map.Entry.comparingByValue()).toList();

        selectedVillager = null;
        for (int i = 0; i < 9; i++) {
            int index = i + pageNumber * 9;
            if (index < villager.size()) {
                int y = height / 2 - 51 + i * 11;
                boolean hover = isMouseWithin(width / 2 - 50, y - 1, 100, 11);
                context.drawCenteredTextWithShadow(textRenderer, Text.literal(villager.get(index).getValue()), width / 2, y, hover ? 0xFFD7D784 : 0xFFFFFFFF);
                ResidentPolitics rp = village.getResidentPolitics().get(villager.get(index).getKey());
                if (rp != null) {
                    context.fill(width / 2 - 58, y, width / 2 - 52, y + 8, rp.party().getColor());
                }
                if (hover) {
                    selectedVillager = villager.get(index).getKey();
                }
            } else {
                break;
            }
        }
    }

    private void renderRules(DrawContext context) {
        buttonTaxes[0].setMessage(Text.literal((int) (village.getTaxes() * 100) + "%"));
        buttonMarriage[0].setMessage(Text.literal((int) (village.getMarriageThreshold() * 100) + "%"));
        buttonBirths[0].setMessage(Text.literal((int) (village.getPopulationThreshold() * 100) + "%"));

        //taxes
        context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.taxes"), width / 2, height / 2 + POSITION_TAXES, 0xffffffff);
        if (!rank.isAtLeast(Rank.MERCHANT)) {
            context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.rankTooLow"), width / 2, height / 2 + POSITION_TAXES + 15, 0xffffffff);
            toggleButtons(buttonTaxes, false);
        } else {
            toggleButtons(buttonTaxes, true);
        }

        //births
        context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.birth"), width / 2, height / 2 + POSITION_BIRTH, 0xffffffff);
        if (!rank.isAtLeast(Rank.NOBLE)) {
            context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.rankTooLow"), width / 2, height / 2 + POSITION_BIRTH + 15, 0xffffffff);
            toggleButtons(buttonBirths, false);
        } else {
            toggleButtons(buttonBirths, true);
        }

        //marriages
        context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.marriage"), width / 2, height / 2 + POSITION_MARRIAGE, 0xffffffff);
        if (!rank.isAtLeast(Rank.MAYOR)) {
            context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.rankTooLow"), width / 2, height / 2 + POSITION_MARRIAGE + 15, 0xffffffff);
            toggleButtons(buttonMarriage, false);
        } else {
            toggleButtons(buttonMarriage, true);
        }
    }

    private Text getBlockName(Identifier id) {
        if (Registries.BLOCK.containsId(id)) {
            return Text.translatable(Registries.BLOCK.get(id).getTranslationKey());
        } else {
            return Text.translatable("tag." + id.toString());
        }
    }

    private void toggleButtons(ButtonWidget[] buttons, boolean active) {
        for (ButtonWidget b : buttons) {
            b.active = active;
            b.visible = active;
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (page.equals("villagers") && selectedVillager != null) {
            assert client != null;
            client.setScreen(new FamilyTreeScreen(selectedVillager));
        }

        // Start a snapped 16x16-block district brush stroke.
        if ((page.equals("map") || page.equals("districts")) && gridEditMode && button == 0 && isInsideMap(mouseX, mouseY)
                && village.getPolitics().stateId >= 0) {
            paintingGrid = true;
            paintGridCell(mouseX, mouseY);
            return true;
        }

        // start drawing an area on the map
        if (page.equals("map") && showLean && button == 0 && isInsideMap(mouseX, mouseY)) {
            selecting = true;
            hasSelection = true;
            selX0 = toWorldX(mouseX);
            selZ0 = toWorldZ(mouseY);
            selX1 = selX0;
            selZ1 = selZ0;
            return true;
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (paintingGrid && button == 0 && isInsideMap(mouseX, mouseY)) {
            paintGridCell(mouseX, mouseY);
            return true;
        }
        if (selecting && button == 0) {
            selX1 = toWorldX(mouseX);
            selZ1 = toWorldZ(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (paintingGrid && button == 0) {
            paintingGrid = false;
            lastPaintedCell = "";
            return true;
        }
        if (selecting && button == 0) {
            selecting = false;
            // a plain click clears the selection
            if (Math.abs(selX1 - selX0) < 2 && Math.abs(selZ1 - selZ0) < 2) {
                hasSelection = false;
            }
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private int getMapSize() {
        return page.equals("districts") ? Math.max(76, Math.min(88, height / 2 - 24)) : MAP_SIZE;
    }

    private Integer getDistrictAt(int chunkX, int chunkZ) {
        String key = chunkX + "," + chunkZ;
        Integer preview = gridPreview.get(key);
        if (preview != null) return preview;
        return savedGridByState.getOrDefault(village.getPolitics().stateId, Collections.emptyMap()).get(key);
    }

    private void renderDistrictInfo(DrawContext context) {
        int x = width - 112;
        int y = height / 2 - 65;
        int[] colors = {0xffe34b4b, 0xff477be5, 0xffa34bd1, 0xff54b64b, 0xffe5ce3e};
        int district = Math.floorMod(selectedGridDistrict, 5);
        context.fill(x - 5, y - 7, width - 4, y + 132, 0xc0101010);
        context.drawTextWithShadow(textRenderer, Text.literal("District Info"), x, y, 0xffffff00);
        context.fill(x, y + 15, x + 10, y + 25, colors[district]);
        context.drawTextWithShadow(textRenderer, Text.literal("Selected: CD-" + (district + 1)), x + 14, y + 15, 0xffffffff);
        context.drawTextWithShadow(textRenderer, Text.literal("Districts"), x, y + 32, 0xffffff00);
        for (int i = 0; i < 5; i++) {
            int rowY = y + 46 + i * 12;
            context.fill(x, rowY + 1, x + 8, rowY + 9, colors[i]);
            context.drawTextWithShadow(textRenderer,
                    Text.literal("CD-" + (i + 1) + "  " + countDistrictCells(i) + " cells"), x + 12, rowY, 0xffffffff);
        }
        context.drawTextWithShadow(textRenderer, Text.literal("Town: " + village.getName()), x, y + 111, 0xffffffff);
        context.drawTextWithShadow(textRenderer, Text.literal("Pop: " + village.getPopulation()), x, y + 123, 0xffffffff);
    }

    private void renderDistrictLabels(DrawContext context) {
        Map<String, Integer> cells = new HashMap<>(savedGridByState.getOrDefault(village.getPolitics().stateId, Collections.emptyMap()));
        cells.putAll(gridPreview);
        int[] sumX = new int[5];
        int[] sumZ = new int[5];
        int[] counts = new int[5];
        for (Map.Entry<String, Integer> entry : cells.entrySet()) {
            int district = entry.getValue();
            if (district < 0 || district >= 5) continue;
            String[] parts = entry.getKey().split(",");
            if (parts.length != 2) continue;
            try {
                int cellX = Integer.parseInt(parts[0]);
                int cellZ = Integer.parseInt(parts[1]);
                sumX[district] += cellX * 16 + 8;
                sumZ[district] += cellZ * 16 + 8;
                counts[district]++;
            } catch (NumberFormatException ignored) {
                // Ignore malformed persisted cell keys.
            }
        }
        for (int i = 0; i < 5; i++) {
            if (counts[i] == 0) continue;
            int worldX = sumX[i] / counts[i];
            int worldZ = sumZ[i] / counts[i];
            int screenX = (int) (width / 2.0 + (worldX - mapCenterX) * mapScale);
            int screenY = (int) (mapScreenY + (worldZ - mapCenterZ) * mapScale);
            context.fill(screenX - 17, screenY - 8, screenX + 17, screenY + 8, 0xb0101010);
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("CD-" + (i + 1)), screenX, screenY - 4, 0xffffffff);
        }
    }

    private int countDistrictCells(int district) {
        Map<String, Integer> cells = new HashMap<>(savedGridByState.getOrDefault(village.getPolitics().stateId, Collections.emptyMap()));
        cells.putAll(gridPreview);
        int count = 0;
        for (Integer value : cells.values()) if (value != null && value == district) count++;
        return count;
    }

    private void paintGridCell(double mouseX, double mouseY) {
        int chunkX = Math.floorDiv(toWorldX(mouseX), 16);
        int chunkZ = Math.floorDiv(toWorldZ(mouseY), 16);
        String key = chunkX + "," + chunkZ;
        if (key.equals(lastPaintedCell)) return;
        lastPaintedCell = key;
        Integer previousDistrict = gridPreview.put(key, selectedGridDistrict);
        if (previousDistrict != null && previousDistrict != selectedGridDistrict) flipPreview.add(key);
        NetworkHandler.sendToServer(new GridDistrictMessage(village.getPolitics().stateId,
                chunkX, chunkZ, selectedGridDistrict));
    }

    private boolean isInsideMap(double mx, double my) {
        int cy = height / 2 + 8;
        int size = getMapSize();
        return mx >= width / 2.0 - size && mx <= width / 2.0 + size && my >= cy - size && my <= cy + size;
    }

    private int toWorldX(double mx) {
        int size = getMapSize();
        double clamped = Math.max(width / 2.0 - size, Math.min(width / 2.0 + size, mx));
        return (int) Math.floor((clamped - width / 2.0) / mapScale + mapCenterX);
    }

    private int toWorldZ(double my) {
        int size = getMapSize();
        double clamped = Math.max(mapScreenY - size, Math.min(mapScreenY + size, my));
        return (int) Math.floor((clamped - mapScreenY) / mapScale + mapCenterZ);
    }

    private Text describeLean(PartyTally tally) {
        if (tally.total() == 0) {
            return Text.translatable("gui.blueprint.lean.empty");
        }
        int percent = Math.round(Math.abs(tally.getLean()) * 100.0f);
        if (percent == 0) {
            return Text.translatable("gui.blueprint.lean.even");
        }
        return Text.translatable(tally.getLean() > 0 ? "gui.blueprint.lean.democrat" : "gui.blueprint.lean.republican", percent);
    }

    /**
     * A bar split into Democrat, Independent and Republican shares.
     */
    private void drawPartyBar(DrawContext context, PartyTally tally, int x, int y, int w, int h) {
        context.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xff202020);
        int total = tally.total();
        if (total == 0) {
            context.fill(x, y, x + w, y + h, 0xff505050);
            return;
        }
        int d = Math.round(w * tally.democrats / (float) total);
        int r = Math.round(w * tally.republicans / (float) total);
        context.fill(x, y, x + d, y + h, Party.DEMOCRAT.getColor());
        context.fill(x + d, y, x + w - r, y + h, Party.INDEPENDENT.getColor());
        context.fill(x + w - r, y, x + w, y + h, Party.REPUBLICAN.getColor());
    }

    /**
     * Below the map: the lean of the drawn area, or of the whole village if nothing is selected.
     */
    private void renderLeanSummary(DrawContext context) {
        if (!showLean) {
            return;
        }

        int y = height / 2 + 8 + MAP_SIZE + 4;
        PartyTally tally;
        Text title;
        if (hasSelection) {
            tally = village.tallyArea(selX0, selZ0, selX1, selZ1);
            title = Text.translatable("gui.blueprint.lean.selection");
        } else {
            tally = village.tallyAll();
            title = Text.literal(village.getName());
        }

        context.drawCenteredTextWithShadow(textRenderer, Text.empty().append(title).append(": ").append(describeLean(tally)), width / 2, y, tally.getColor(0xff));
        if (tally.total() > 0) {
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.translatable("gui.blueprint.lean.counts", tally.democrats, tally.republicans, tally.independents).formatted(Formatting.GRAY),
                    width / 2, y + 10, 0xffffffff);
        }
        drawPartyBar(context, tally, width / 2 - MAP_SIZE, y + 21, MAP_SIZE * 2, 4);
    }

    private Text officialText(Official official) {
        return Text.literal(official.name()).append(" (").append(Text.translatable(official.party().getTranslationKey())).append(")");
    }

    private void renderPolitics(DrawContext context) {
        final MatrixStack matrices = context.getMatrices();
        VillagePolitics politics = village.getPolitics();

        //title
        matrices.push();
        matrices.scale(2.0f, 2.0f, 2.0f);
        context.drawCenteredTextWithShadow(textRenderer, Text.translatable("gui.blueprint.politics"), width / 4, height / 4 - 52, 0xffffffff);
        matrices.pop();

        int x = width / 2 - 70;
        int y = height / 2 - 70;
        int line = 11;

        //village
        PartyTally villageTally = village.tallyAll();
        context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.village", village.getName()), x, y, 0xffffffff);
        y += line;
        context.drawTextWithShadow(textRenderer, describeLean(villageTally), x, y, villageTally.getColor(0xff));
        y += line;
        drawPartyBar(context, villageTally, x, y, 140, 4);
        y += line + 2;

        //mayor or supervisor
        Text office = Text.translatable(politics.localOffice.getTranslationKey());
        if (politics.local != null) {
            context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.local", office, politics.local.name(), Text.translatable(politics.local.party().getTranslationKey())), x, y, politics.local.party().getColor());
        } else {
            context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.vacant", office).formatted(Formatting.GRAY), x, y, 0xffffffff);
        }
        y += line + 4;

        //state
        if (!politics.hasState()) {
            for (Text t : FlowingText.wrap(Text.translatable("gui.politics.nostate").formatted(Formatting.GRAY, Formatting.ITALIC), 150)) {
                context.drawTextWithShadow(textRenderer, t, x, y, 0xffffffff);
                y += 10;
            }
            return;
        }

        context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.state", politics.stateName), x, y, 0xffffffff);
        y += line;
        context.drawTextWithShadow(textRenderer, describeLean(politics.statePopulation), x, y, politics.statePopulation.getColor(0xff));
        y += line;
        drawPartyBar(context, politics.statePopulation, x, y, 140, 4);
        y += line + 2;
        if (politics.district >= 0) {
            String districtLeanText = politics.districtLean > 0.5f ? "D+" + Math.round(politics.districtLean)
                    : politics.districtLean < -0.5f ? "R+" + Math.round(-politics.districtLean) : "Even";
            context.drawTextWithShadow(textRenderer, Text.literal("District " + (politics.district + 1) + " lean: " + districtLeanText), x, y, politics.districtPopulation.getColor(0xff));
            y += line;
            drawPartyBar(context, politics.districtPopulation, x, y, 140, 4);
            y += line + 2;
        }

        if (politics.governor != null) {
            context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.governor", politics.governor.name(), Text.translatable(politics.governor.party().getTranslationKey())), x, y, politics.governor.party().getColor());
            y += line;
        }
        for (Official senator : politics.senators) {
            context.drawTextWithShadow(textRenderer, Text.translatable("politics.office.senator").append(": ").append(officialText(senator)), x, y, senator.party().getColor());
            y += line;
        }
        if (politics.representative != null) {
            context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.representative", politics.district + 1, politics.representative.name(), Text.translatable(politics.representative.party().getTranslationKey())), x, y, politics.representative.party().getColor());
            y += line;
        }

        //local economy and NPC-owned businesses
        int commercial = 0;
        int open = 0;
        int closed = 0;
        int jobs = 0;
        for (Building building : village.getBuildings().values()) {
            if (!building.getBusinessName().isEmpty()) {
                commercial++;
                if (building.isBusinessOpen()) open++; else closed++;
                jobs += building.getEmployeeCount();
            }
        }
        y += 3;
        context.drawTextWithShadow(textRenderer, Text.literal("LOCAL ECONOMY"), x, y, 0xffe4c879);
        y += line;
        context.drawTextWithShadow(textRenderer, Text.literal("Businesses: " + commercial + "  Open: " + open + "  Closed: " + closed), x, y, 0xffffffff);
        y += line;
        context.drawTextWithShadow(textRenderer, Text.literal("Estimated local jobs: " + jobs), x, y, 0xffcccccc);
        y += line;

        //seats
        if (politics.senateSeats.total() > 0) {
            context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.congress.senate", politics.senateSeats.democrats, politics.senateSeats.republicans, politics.senateSeats.independents).formatted(Formatting.GRAY), x, y, 0xffffffff);
            y += line;
        }
        if (politics.houseSeats.total() > 0) {
            context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.congress.house", politics.houseSeats.democrats, politics.houseSeats.republicans, politics.houseSeats.independents).formatted(Formatting.GRAY), x, y, 0xffffffff);
        }
    }

    protected boolean isMouseWithin(int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    public void setVillage(Village village) {
        this.village = village;
        if (village == null) {
            setPage("empty");
        } else if (page.equals("waiting")) {
            setPage("map");
        }
    }

    public void setVillageData(Rank rank, int reputation, boolean isVillage, Set<String> completedTasks, Map<Rank, List<Task>> tasks) {
        this.rank = rank;
        this.reputation = reputation;
        this.isVillage = isVillage;
        this.completedTasks = completedTasks;
        this.tasks = tasks;
    }
}
