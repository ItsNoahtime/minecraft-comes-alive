package net.mca.client.gui;

import net.mca.MCA;
import net.mca.client.gui.widget.TooltipButtonWidget;
import net.mca.client.gui.widget.WidgetUtils;
import net.mca.cobalt.network.NetworkHandler;
import net.mca.network.c2s.GetVillageRequest;
import net.mca.network.c2s.GetGridDistrictsRequest;
import net.mca.politics.DistrictMapData;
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
    private boolean showDistrictOverlay = false;
    private int selectedDistrict = -1;
    private static final Map<Integer, DistrictMapData> districtMapByState = new HashMap<>();
    // geometry of the district map on the politics page, remembered for hover and click handling
    private boolean politicsMapValid = false;
    private int politicsMapX;
    private int politicsMapY;
    private int politicsMapSize;
    private double politicsMapWorldX;
    private double politicsMapWorldZ;
    private double politicsMapSpan;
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
    private String customBuildingRotation = "none";
    private String budgetScope = "state";
    private String budgetCategory = "publicworks";

    private Map<Rank, List<Task>> tasks;

    public BlueprintScreen() {
        super(Text.literal("Blueprint"));
    }

    public static void receiveGridDistricts(int stateId, Map<String, Integer> districts, Set<String> flips, DistrictMapData map) {
        if (map != null) {
            districtMapByState.put(stateId, map);
        } else {
            districtMapByState.remove(stateId);
        }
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
        if (!page.equals("rename") && (!page.equals("empty") && !page.equals("waiting"))) {
            for (String p : new String[]{"map", "rank", "catalog", "villagers", "politics", "custom", "rules", "refresh"}) {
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
                    MutableText districtText = Text.translatable("gui.blueprint.districts");
                    if (showDistrictOverlay) {
                        districtText.formatted(Formatting.GREEN);
                    }
                    addDrawableChild(new TooltipButtonWidget(bx, by, 96, 20, districtText, Text.translatable("gui.blueprint.districts.tooltip"), b -> {
                        showDistrictOverlay = !showDistrictOverlay;
                        setPage("map");
                    }));
                }

                break;
            case "politics":
                // State boundaries are edited from the enchanted Country Map item now.
                NetworkHandler.sendToServer(new GetGridDistrictsRequest());
                if (client != null && client.player != null && village != null && village.getPolitics().stateId >= 0) {
                    addDrawableChild(new ButtonWidget(width / 2 + 92, height / 2 - 66, 110, 18, Text.literal("Budget Report"), b ->
                            client.player.networkHandler.sendChatCommand("mca-admin budgets")));
                    addDrawableChild(new ButtonWidget(width / 2 + 92, height / 2 - 88, 110, 18, Text.literal("Budget Controls"), b -> setPage("budget")));
                    TextFieldWidget billName = addDrawableChild(new TextFieldWidget(textRenderer, width / 2 + 92, height / 2 - 44, 110, 18, Text.literal("Bill name")));
                    billName.setMaxLength(48);
                    TextFieldWidget debateText = addDrawableChild(new TextFieldWidget(textRenderer, width / 2 + 92, height / 2 - 22, 110, 18, Text.literal("Debate argument")));
                    debateText.setMaxLength(80);
                    int stateId = village.getPolitics().stateId;
                    addDrawableChild(new ButtonWidget(width / 2 + 92, height / 2, 52, 18, Text.literal("Propose"), b -> {
                        String bill = billName.getText().trim();
                        if (!bill.isBlank()) client.player.networkHandler.sendChatCommand("mca-admin law propose " + stateId + " " + bill);
                    }));
                    addDrawableChild(new ButtonWidget(width / 2 + 150, height / 2, 52, 18, Text.literal("Debate"), b -> {
                        String bill = billName.getText().trim(), argument = debateText.getText().trim();
                        if (!bill.isBlank() && !argument.isBlank()) client.player.networkHandler.sendChatCommand("mca-admin law debate " + stateId + " " + bill + "|" + argument);
                    }));
                    addDrawableChild(new ButtonWidget(width / 2 + 92, height / 2 + 22, 52, 18, Text.literal("Vote"), b -> {
                        String bill = billName.getText().trim();
                        if (!bill.isBlank()) client.player.networkHandler.sendChatCommand("mca-admin law vote " + stateId + " " + bill);
                    }));
                    addDrawableChild(new ButtonWidget(width / 2 + 150, height / 2 + 22, 52, 18, Text.literal("Veto"), b -> {
                        String bill = billName.getText().trim();
                        if (!bill.isBlank()) client.player.networkHandler.sendChatCommand("mca-admin law veto " + stateId + " " + bill);
                    }));
                    addDrawableChild(new ButtonWidget(width / 2 + 92, height / 2 + 44, 110, 18, Text.literal("Override Veto"), b -> {
                        String bill = billName.getText().trim();
                        if (!bill.isBlank()) client.player.networkHandler.sendChatCommand("mca-admin law override " + stateId + " " + bill);
                    }));
                    addDrawableChild(new ButtonWidget(width / 2 + 92, height / 2 + 66, 110, 18, Text.literal("List Legislation"), b ->
                            client.player.networkHandler.sendChatCommand("mca-admin law list " + stateId)));
                }
                break;
            case "budget":
                TextFieldWidget taxRateField = addDrawableChild(new TextFieldWidget(textRenderer, width / 2 - 40, height / 2 - 48, 80, 20, Text.literal("Tax rate")));
                taxRateField.setText("0.05");
                TextFieldWidget spendAmountField = addDrawableChild(new TextFieldWidget(textRenderer, width / 2 - 40, height / 2 - 18, 80, 20, Text.literal("Amount")));
                spendAmountField.setText("10");
                addDrawableChild(new ButtonWidget(width / 2 + 48, height / 2 - 48, 110, 20, Text.literal("Scope: " + budgetScope), b -> {
                    budgetScope = budgetScope.equals("state") ? "county" : "state";
                    b.setMessage(Text.literal("Scope: " + budgetScope));
                }));
                addDrawableChild(new ButtonWidget(width / 2 + 48, height / 2 - 18, 110, 20, Text.literal("Category: " + budgetCategory), b -> {
                    String[] categories = budgetScope.equals("county") ? new String[]{"publicworks", "services"} : new String[]{"publicworks", "safety", "services"};
                    int index = 0;
                    for (int i = 0; i < categories.length; i++) if (categories[i].equals(budgetCategory)) index = i;
                    budgetCategory = categories[(index + 1) % categories.length];
                    b.setMessage(Text.literal("Category: " + budgetCategory));
                }));
                addDrawableChild(new ButtonWidget(width / 2 - 40, height / 2 + 12, 80, 20, Text.literal("Set Tax"), b -> {
                    if (client == null || client.player == null || village == null) return;
                    int id = budgetScope.equals("state") ? village.getPolitics().stateId : village.getPolitics().countyId;
                    if (id >= 0 && !taxRateField.getText().isBlank()) client.player.networkHandler.sendChatCommand("mca-admin tax " + budgetScope + " " + id + " " + taxRateField.getText());
                }));
                addDrawableChild(new ButtonWidget(width / 2 + 48, height / 2 + 12, 110, 20, Text.literal("Spend Treasury"), b -> {
                    if (client == null || client.player == null || village == null) return;
                    int id = budgetScope.equals("state") ? village.getPolitics().stateId : village.getPolitics().countyId;
                    if (id >= 0 && !spendAmountField.getText().isBlank()) client.player.networkHandler.sendChatCommand("mca-admin budget spend " + budgetScope + " " + id + " " + budgetCategory + " " + spendAmountField.getText());
                }));
                addDrawableChild(new ButtonWidget(width / 2 - 40, height / 2 + 42, 198, 20, Text.literal("Show Budget Report"), b -> {
                    if (client != null && client.player != null) client.player.networkHandler.sendChatCommand("mca-admin budgets");
                }));
                addDrawableChild(new ButtonWidget(width / 2 - 40, height / 2 + 68, 198, 20, Text.literal("Back to Politics"), b -> setPage("politics")));
                break;
            case "custom":
                TextFieldWidget customName = addDrawableChild(new TextFieldWidget(textRenderer, width / 2 - 60, height / 2 - 48, 150, 20, Text.literal("Blueprint name")));
                customName.setMaxLength(32);
                TextFieldWidget customRadius = addDrawableChild(new TextFieldWidget(textRenderer, width / 2 - 60, height / 2 - 20, 50, 20, Text.literal("Radius")));
                customRadius.setMaxLength(2);
                customRadius.setText("8");
                addDrawableChild(new ButtonWidget(width / 2 - 60, height / 2 + 10, 150, 20, Text.literal("Save around me"), b -> {
                    String name = customName.getText().trim().replaceAll("[^A-Za-z0-9_-]", "_");
                    int radius;
                    try { radius = Integer.parseInt(customRadius.getText()); } catch (NumberFormatException ex) { radius = 0; }
                    if (client != null && client.player != null && !name.isBlank() && radius >= 1 && radius <= 16)
                        client.player.networkHandler.sendChatCommand("mca-admin building save " + name + " " + radius);
                }));
                addDrawableChild(new ButtonWidget(width / 2 + 100, height / 2 - 48, 100, 20, Text.literal("List saved"), b -> {
                    if (client != null && client.player != null) client.player.networkHandler.sendChatCommand("mca-admin building list");
                }));
                addDrawableChild(new ButtonWidget(width / 2 + 100, height / 2 - 20, 100, 20, Text.literal("Preview"), b -> {
                    String name = customName.getText().trim().replaceAll("[^A-Za-z0-9_-]", "_");
                    if (client != null && client.player != null && !name.isBlank()) client.player.networkHandler.sendChatCommand("mca-admin building preview " + name);
                }));
                addDrawableChild(new ButtonWidget(width / 2 - 60, height / 2 + 38, 150, 20, Text.literal("Rotate: " + customBuildingRotation), b -> {
                    customBuildingRotation = switch (customBuildingRotation) { case "none" -> "cw90"; case "cw90" -> "180"; case "180" -> "ccw90"; default -> "none"; };
                    b.setMessage(Text.literal("Rotate: " + customBuildingRotation));
                }));
                addDrawableChild(new ButtonWidget(width / 2 + 100, height / 2 + 10, 100, 20, Text.literal("Place here"), b -> {
                    String name = customName.getText().trim().replaceAll("[^A-Za-z0-9_-]", "_");
                    if (client != null && client.player != null && !name.isBlank()) client.player.networkHandler.sendChatCommand("mca-admin building place " + name + " " + customBuildingRotation);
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

        // District overlay: every 16x16-block cell is coloured by the partisan lean of the district it belongs to.
        DistrictMapData districtMap = village.getPolitics().stateId >= 0 ? districtMapByState.get(village.getPolitics().stateId) : null;
        if (showDistrictOverlay && districtMap != null && !districtMap.districts.isEmpty()) {
            int half = (int) Math.ceil(mapSize / Math.max(0.05f, sc));
            int minChunkX = Math.floorDiv(mapCenterX - half, 16);
            int maxChunkX = Math.floorDiv(mapCenterX + half, 16);
            int minChunkZ = Math.floorDiv(mapCenterZ - half, 16);
            int maxChunkZ = Math.floorDiv(mapCenterZ + half, 16);
            int cols = maxChunkX - minChunkX + 3;
            int rows = maxChunkZ - minChunkZ + 3;
            int[][] cellDistrict = new int[cols][rows];
            for (int i = 0; i < cols; i++) {
                for (int j = 0; j < rows; j++) {
                    cellDistrict[i][j] = districtMap.districtAt((minChunkX + i - 1) * 16 + 8, (minChunkZ + j - 1) * 16 + 8);
                }
            }
            for (int i = 1; i < cols - 1; i++) {
                for (int j = 1; j < rows - 1; j++) {
                    int district = cellDistrict[i][j];
                    DistrictMapData.District info = districtMap.get(district);
                    if (info == null) continue;
                    int x0 = (minChunkX + i - 1) * 16;
                    int z0 = (minChunkZ + j - 1) * 16;
                    int x1 = x0 + 16;
                    int z1 = z0 + 16;
                    context.fill(x0, z0, x1, z1, info.tally().getColor(0x70));
                    // borders only where the neighbouring cell belongs to another district
                    int border = info.flipped ? 0xffffd34e : 0xfff4f4f4;
                    if (cellDistrict[i][j - 1] != district) context.fill(x0, z0, x1, z0 + 2, border);
                    if (cellDistrict[i][j + 1] != district) context.fill(x0, z1 - 2, x1, z1, border);
                    if (cellDistrict[i - 1][j] != district) context.fill(x0, z0, x0 + 2, z1, border);
                    if (cellDistrict[i + 1][j] != district) context.fill(x1 - 2, z0, x1, z1, border);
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

        if (showDistrictOverlay && page.equals("map")) {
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

        // click a district on the politics map to pin its details
        if (page.equals("politics") && button == 0) {
            DistrictMapData data = districtMapByState.get(village.getPolitics().stateId);
            int hit = data == null ? -2 : districtAtScreen(data, mouseX, mouseY);
            if (hit != -2) {
                selectedDistrict = hit == selectedDistrict ? -1 : hit;
                return true;
            }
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
        if (selecting && button == 0) {
            selX1 = toWorldX(mouseX);
            selZ1 = toWorldZ(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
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
        return MAP_SIZE;
    }

    /** Labels every district on the village map: its number and its partisan lean. */
    private void renderDistrictLabels(DrawContext context) {
        DistrictMapData data = districtMapByState.get(village.getPolitics().stateId);
        if (data == null) return;
        int size = getMapSize();
        for (DistrictMapData.District district : data.districts) {
            int screenX = (int) (width / 2.0 + (district.centerX - mapCenterX) * mapScale);
            int screenY = (int) (mapScreenY + (district.centerZ - mapCenterZ) * mapScale);
            if (Math.abs(screenX - width / 2) > size - 20 || Math.abs(screenY - mapScreenY) > size - 10) continue;
            context.fill(screenX - 20, screenY - 10, screenX + 20, screenY + 10, 0xb0101010);
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("District " + (district.id + 1)), screenX, screenY - 8, 0xffffffff);
            context.drawCenteredTextWithShadow(textRenderer, Text.literal(district.tally().getLeadLabel()), screenX, screenY + 1, district.tally().getColor(0xff));
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // District map on the politics page
    // ------------------------------------------------------------------------------------------------------------

    /** Cells further than this from every town are drawn as empty wilderness. */
    private static final double TERRITORY_RANGE = 110.0;

    private static boolean inTerritory(DistrictMapData data, double x, double z) {
        for (DistrictMapData.Town town : data.towns) {
            double dx = town.x - x;
            double dz = town.z - z;
            if (dx * dx + dz * dz <= TERRITORY_RANGE * TERRITORY_RANGE) return true;
        }
        return false;
    }

    /** -2 when the point is outside the map, -1 when it is wilderness, otherwise the district id. */
    private int districtAtScreen(DistrictMapData data, double mx, double my) {
        if (!politicsMapValid) return -2;
        if (mx < politicsMapX || my < politicsMapY || mx >= politicsMapX + politicsMapSize || my >= politicsMapY + politicsMapSize) return -2;
        double wx = politicsMapWorldX + (mx - politicsMapX) / politicsMapSize * politicsMapSpan;
        double wz = politicsMapWorldZ + (my - politicsMapY) / politicsMapSize * politicsMapSpan;
        return inTerritory(data, wx, wz) ? data.districtAt(wx, wz) : -1;
    }

    private List<Text> districtTooltip(DistrictMapData.District district) {
        PartyTally tally = district.tally();
        List<Text> lines = new ArrayList<>();
        lines.add(Text.literal("District " + (district.id + 1) + "  " + tally.getLeadLabel() + (district.flipped ? "  (flipped!)" : "")));
        lines.add(Text.translatable("gui.blueprint.lean.counts", tally.democrats, tally.republicans, tally.independents).formatted(Formatting.GRAY));
        if (district.representative != null) {
            DistrictMapData.Person rep = district.representative;
            lines.add(Text.literal("Rep: " + rep.name + " (").append(Text.translatable(rep.getParty().getTranslationKey())).append(", " + rep.votePercent + "%)"));
            lines.add(Text.literal("Lives in " + rep.home).formatted(Formatting.GRAY));
        } else {
            lines.add(Text.literal("Representative: vacant").formatted(Formatting.GRAY));
        }
        if (!district.towns.isEmpty()) {
            lines.add(Text.literal("Towns: " + String.join(", ", district.towns)).formatted(Formatting.DARK_GRAY));
        }
        return lines;
    }

    /**
     * A map of the whole state. Each district is coloured by its partisan lean (the group with the most people),
     * towns are dots, and hovering a district shows its representative and the town they live in.
     */
    private void renderDistrictMapPanel(DrawContext context) {
        politicsMapValid = false;
        DistrictMapData data = districtMapByState.get(village.getPolitics().stateId);
        int panelX = width / 2 + 78;
        int panelSize = Math.max(72, Math.min(124, width - panelX - 8));
        int panelY = height / 2 - 62;

        context.fill(panelX - 3, panelY - 14, panelX + panelSize + 3, panelY + panelSize + 3, 0xc0101010);
        context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.districtmap"), panelX, panelY - 11, 0xffe4c879);
        if (data == null || data.districts.isEmpty()) {
            context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.districtmap.loading").formatted(Formatting.GRAY), panelX, panelY + 4, 0xffffffff);
            return;
        }

        // frame the state's towns and district centres
        double minX = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (DistrictMapData.Town town : data.towns) {
            minX = Math.min(minX, town.x);
            maxX = Math.max(maxX, town.x);
            minZ = Math.min(minZ, town.z);
            maxZ = Math.max(maxZ, town.z);
        }
        if (minX > maxX) {
            for (DistrictMapData.District d : data.districts) {
                minX = Math.min(minX, d.centerX);
                maxX = Math.max(maxX, d.centerX);
                minZ = Math.min(minZ, d.centerZ);
                maxZ = Math.max(maxZ, d.centerZ);
            }
        }
        double pad = TERRITORY_RANGE * 0.6;
        double span = Math.max(Math.max(maxX - minX, maxZ - minZ) + pad * 2.0, 64.0);
        double originX = (minX + maxX) / 2.0 - span / 2.0;
        double originZ = (minZ + maxZ) / 2.0 - span / 2.0;
        politicsMapValid = true;
        politicsMapX = panelX;
        politicsMapY = panelY;
        politicsMapSize = panelSize;
        politicsMapWorldX = originX;
        politicsMapWorldZ = originZ;
        politicsMapSpan = span;

        context.fill(panelX, panelY, panelX + panelSize, panelY + panelSize, 0xff23262b);

        final int n = 40;
        int[][] ids = new int[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                double wx = originX + (i + 0.5) / n * span;
                double wz = originZ + (j + 0.5) / n * span;
                ids[i][j] = inTerritory(data, wx, wz) ? data.districtAt(wx, wz) : -1;
            }
        }
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                DistrictMapData.District d = data.get(ids[i][j]);
                if (d == null) continue;
                int x0 = panelX + Math.round(i * panelSize / (float) n);
                int x1 = panelX + Math.round((i + 1) * panelSize / (float) n);
                int y0 = panelY + Math.round(j * panelSize / (float) n);
                int y1 = panelY + Math.round((j + 1) * panelSize / (float) n);
                context.fill(x0, y0, x1, y1, d.tally().getColor(0xe0));
                if (d.id == selectedDistrict) context.fill(x0, y0, x1, y1, 0x50ffffff);
                if (i + 1 < n && ids[i + 1][j] != ids[i][j]) {
                    DistrictMapData.District other = data.get(ids[i + 1][j]);
                    context.fill(x1 - 1, y0, x1, y1, d.flipped || (other != null && other.flipped) ? 0xffffd34e : 0xccf4f4f4);
                }
                if (j + 1 < n && ids[i][j + 1] != ids[i][j]) {
                    DistrictMapData.District other = data.get(ids[i][j + 1]);
                    context.fill(x0, y1 - 1, x1, y1, d.flipped || (other != null && other.flipped) ? 0xffffd34e : 0xccf4f4f4);
                }
            }
        }

        // towns and district numbers
        for (DistrictMapData.Town town : data.towns) {
            int tx = panelX + (int) ((town.x - originX) / span * panelSize);
            int ty = panelY + (int) ((town.z - originZ) / span * panelSize);
            context.fill(tx - 2, ty - 2, tx + 2, ty + 2, 0xff000000);
            context.fill(tx - 1, ty - 1, tx + 1, ty + 1, 0xffffffff);
        }
        for (DistrictMapData.District d : data.districts) {
            int cx = panelX + (int) ((d.centerX - originX) / span * panelSize);
            int cy = panelY + (int) ((d.centerZ - originZ) / span * panelSize);
            if (cx < panelX + 4 || cy < panelY + 4 || cx > panelX + panelSize - 4 || cy > panelY + panelSize - 9) continue;
            context.drawCenteredTextWithShadow(textRenderer, Text.literal(Integer.toString(d.id + 1)), cx, cy - 4, 0xffffffff);
        }
        if (client != null && client.player != null) {
            int px = panelX + (int) ((client.player.getX() - originX) / span * panelSize);
            int py = panelY + (int) ((client.player.getZ() - originZ) / span * panelSize);
            if (px >= panelX && py >= panelY && px < panelX + panelSize && py < panelY + panelSize) {
                context.fill(px - 1, py - 1, px + 2, py + 2, 0xffff00ff);
            }
        }

        // details of the pinned district, or a hint
        int hover = districtAtScreen(data, mouseX, mouseY);
        DistrictMapData.District pinned = data.get(selectedDistrict);
        int textY = panelY + panelSize + 7;
        int maxText = panelSize + 20;
        if (pinned == null) {
            context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.districtmap.hint").formatted(Formatting.GRAY), panelX, textY, 0xffffffff);
        } else {
            for (Text line : districtTooltip(pinned)) {
                if (line.getString().startsWith("Towns")) continue;
                context.drawTextWithShadow(textRenderer, Text.literal(textRenderer.trimToWidth(line.getString(), maxText)).setStyle(line.getStyle()), panelX, textY, pinned.tally().getColor(0xff));
                textY += 10;
            }
        }
        if (hover >= 0) {
            DistrictMapData.District hovered = data.get(hover);
            if (hovered != null) {
                context.drawTooltip(textRenderer, districtTooltip(hovered), mouseX, mouseY);
            }
        }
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

    /** Describes the group with the MOST PEOPLE, independents included, and by how much it leads. */
    private Text describeLean(PartyTally tally) {
        if (tally.total() == 0) {
            return Text.translatable("gui.blueprint.lean.empty");
        }
        int percent = Math.round(tally.getLeadMargin() * 100.0f);
        if (tally.isTied() || percent == 0) {
            return Text.translatable("gui.blueprint.lean.even");
        }
        Party leader = tally.getLeader();
        String key = leader == Party.DEMOCRAT ? "gui.blueprint.lean.democrat"
                : leader == Party.REPUBLICAN ? "gui.blueprint.lean.republican" : "gui.blueprint.lean.independent";
        return Text.translatable(key, percent);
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
        y += line;
        if (politics.countyId >= 0) {
            if (politics.countyExecutive != null) {
                context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.county", politics.countyName, politics.countyExecutive.name(), Text.translatable(politics.countyExecutive.party().getTranslationKey())), x, y, politics.countyExecutive.party().getColor());
            } else {
                context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.county.vacant", politics.countyName).formatted(Formatting.GRAY), x, y, 0xffffffff);
            }
            y += line;
        }
        y += 4;

        //state
        if (!politics.hasState()) {
            for (Text t : FlowingText.wrap(Text.translatable("gui.politics.nostate").formatted(Formatting.GRAY, Formatting.ITALIC), 150)) {
                context.drawTextWithShadow(textRenderer, t, x, y, 0xffffffff);
                y += 10;
            }
            return;
        }

        renderDistrictMapPanel(context);
        context.drawTextWithShadow(textRenderer, Text.translatable("gui.politics.state", politics.stateName), x, y, 0xffffffff);
        y += line;
        context.drawTextWithShadow(textRenderer, describeLean(politics.statePopulation), x, y, politics.statePopulation.getColor(0xff));
        y += line;
        drawPartyBar(context, politics.statePopulation, x, y, 140, 4);
        y += line + 2;
        if (politics.district >= 0) {
            context.drawTextWithShadow(textRenderer, Text.literal("District " + (politics.district + 1) + " lean: " + politics.districtPopulation.getLeadLabel()), x, y, politics.districtPopulation.getColor(0xff));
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
