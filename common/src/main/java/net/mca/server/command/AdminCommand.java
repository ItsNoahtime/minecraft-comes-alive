package net.mca.server.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.mca.Config;
import net.mca.entity.EntitiesMCA;
import net.mca.entity.VillagerEntityMCA;
import net.mca.entity.ai.relationship.RelationshipState;
import net.mca.item.BabyItem;
import net.mca.politics.*;
import net.mca.server.SpawnQueue;
import net.mca.server.world.settlement.SettlementGenerator;
import net.mca.server.world.data.*;
import net.minecraft.command.argument.UuidArgumentType;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.BlockRotation;

import java.util.*;
import java.util.stream.Stream;

import static net.minecraft.util.Formatting.*;

public class AdminCommand {
    private static final List<NbtCompound> storedVillagers = new ArrayList<>();

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(CommandManager.literal("mca-admin")
                .then(register("help", AdminCommand::displayHelp))
                .then(register("clearLoadedVillagers", AdminCommand::clearLoadedVillagers))
                .then(register("restoreClearedVillagers", AdminCommand::restoreClearedVillagers))
                .then(register("forceBuildingType").then(CommandManager.argument("type", StringArgumentType.string()).executes(AdminCommand::forceBuildingType)).executes(AdminCommand::clearForcedBuildingType))
                .then(register("forceFullHearts", AdminCommand::forceFullHearts))
                .then(register("forceBabyGrowth", AdminCommand::forceBabyGrowth))
                .then(register("forceChildGrowth", AdminCommand::forceChildGrowth))
                .then(register("incrementHearts", AdminCommand::incrementHearts))
                .then(register("decrementHearts", AdminCommand::decrementHearts))
                .then(register("resetPlayerData", AdminCommand::resetPlayerData))
                .then(register("resetMarriage", AdminCommand::resetMarriage))
                .then(register("listVillages", AdminCommand::listVillages))
                .then(CommandManager.literal("spawn")
                        .then(CommandManager.literal("town").executes(ctx -> spawnTestSettlement(ctx, false)))
                        .then(CommandManager.literal("city").executes(ctx -> spawnTestSettlement(ctx, true)))
                        .then(CommandManager.literal("suburb").executes(ctx -> spawnTestSettlement(ctx, false, true)))
                        .then(CommandManager.literal("megatropolis").executes(ctx -> {
                            ServerPlayerEntity p = ctx.getSource().getPlayer();
                            if (p == null) return 0;
                            int n = net.mca.server.world.settlement.SettlementGenerator.generateMegatropolis(
                                    ctx.getSource().getWorld(), p.getBlockPos().add(16, 0, -140));
                            if (n == 0) fail("The land east of you is too hilly, too wet or already built on. Try open flat land.", ctx);
                            else success("Building a megatropolis of " + n + " towers and 18 restaurants to the east. Signs: "
                                    + (net.mca.server.world.settlement.SettlementGenerator.neonSigns() ? "NeonCraft letters." : "vanilla (no NeonCraft letters found)."), ctx);
                            return n;
                        }))
                        .then(CommandManager.literal("rundown").executes(ctx -> {
                            ServerPlayerEntity p = ctx.getSource().getPlayer();
                            if (p == null) return 0;
                            int n = net.mca.server.world.settlement.SettlementGenerator.generateRundown(ctx.getSource().getWorld(), p.getBlockPos().add(8, 0, -52));
                            if (n == 0) fail("No room east of you for a rundown area.", ctx);
                            else success("Building " + n + " rundown buildings to the east.", ctx);
                            return n;
                        })))
                .then(register("inspect", AdminCommand::inspectBuildings))
                .then(register("demolition").executes(ctx -> demolish(ctx, false))
                        .then(CommandManager.argument("x", IntegerArgumentType.integer())
                        .then(CommandManager.argument("z", IntegerArgumentType.integer()).executes(ctx -> demolish(ctx, true)))))
                .then(register("demoliton").executes(ctx -> demolish(ctx, false))
                        .then(CommandManager.argument("x", IntegerArgumentType.integer())
                        .then(CommandManager.argument("z", IntegerArgumentType.integer()).executes(ctx -> demolish(ctx, true)))))
                .then(register("repaint").executes(ctx -> repaint(ctx, false))
                        .then(CommandManager.argument("x", IntegerArgumentType.integer())
                        .then(CommandManager.argument("z", IntegerArgumentType.integer()).executes(ctx -> repaint(ctx, true)))))
                .then(register("renovate").executes(ctx -> renovate(ctx, false))
                        .then(CommandManager.argument("x", IntegerArgumentType.integer())
                        .then(CommandManager.argument("z", IntegerArgumentType.integer()).executes(ctx -> renovate(ctx, true)))))
                .then(register("movein").then(CommandManager.argument("x", IntegerArgumentType.integer())
                        .then(CommandManager.argument("z", IntegerArgumentType.integer()).executes(AdminCommand::moveIn))))
                .then(register("construct").then(CommandManager.argument("type", StringArgumentType.word())
                        .suggests((c, b) -> net.minecraft.command.CommandSource.suggestMatching(
                                net.mca.server.world.settlement.SettlementBlueprints.types(), b))
                        .executes(AdminCommand::construct)))
                .then(register("development", AdminCommand::proposeDevelopment))
                .then(register("assumeNameDead").then(CommandManager.argument("name", StringArgumentType.string()).executes(AdminCommand::assumeNameDead)))
                .then(register("assumeUuidDead").then(CommandManager.argument("uuid", UuidArgumentType.uuid()).executes(AdminCommand::assumeUuidDead)))
                .then(register("removeVillageWithId").then(CommandManager.argument("id", IntegerArgumentType.integer()).executes(AdminCommand::removeVillageWithId)))
                .then(register("convertVanillaVillagers").then(CommandManager.argument("radius", IntegerArgumentType.integer()).executes(AdminCommand::convertVanillaVillagers)))
                .then(register("removeVillage").then(CommandManager.argument("name", StringArgumentType.string()).executes(AdminCommand::removeVillage)))
                .then(register("buildingProcessingRate").then(CommandManager.argument("cooldown", IntegerArgumentType.integer()).executes(AdminCommand::buildingProcessingRate)))
                .then(CommandManager.literal("building")
                        .then(CommandManager.literal("save").then(CommandManager.argument("name", StringArgumentType.word())
                                .then(CommandManager.argument("radius", IntegerArgumentType.integer(1, 16)).executes(AdminCommand::saveCustomBuilding))))
                        .then(CommandManager.literal("list").executes(AdminCommand::listCustomBuildings))
                        .then(CommandManager.literal("preview").then(CommandManager.argument("name", StringArgumentType.word()).executes(AdminCommand::previewCustomBuilding)))
                        .then(CommandManager.literal("place").then(CommandManager.argument("name", StringArgumentType.word())
                                .then(CommandManager.argument("rotation", StringArgumentType.word()).executes(AdminCommand::placeCustomBuilding))))
                        .then(CommandManager.literal("delete").then(CommandManager.argument("name", StringArgumentType.word()).executes(AdminCommand::deleteCustomBuilding))))
                .then(register("election", AdminCommand::runPoliticsElection))
                .then(register("electionResults", AdminCommand::showElectionResults))
                .then(register("budgets", AdminCommand::showPoliticsBudgets))
                .then(CommandManager.literal("tax").then(CommandManager.argument("scope", StringArgumentType.word())
                        .then(CommandManager.argument("id", IntegerArgumentType.integer(1))
                        .then(CommandManager.argument("rate", DoubleArgumentType.doubleArg(0.0, 0.25)).executes(AdminCommand::setGovernmentTaxRate)))))
                .then(CommandManager.literal("budget").then(CommandManager.literal("spend")
                        .then(CommandManager.argument("scope", StringArgumentType.word())
                        .then(CommandManager.argument("id", IntegerArgumentType.integer(1))
                        .then(CommandManager.argument("category", StringArgumentType.word())
                        .then(CommandManager.argument("amount", IntegerArgumentType.integer(1)).executes(AdminCommand::spendGovernmentBudget)))))))
                .then(register("redistrict", AdminCommand::redistrictPolitics))
                .then(register("officialsToTown", AdminCommand::bringOfficialsToTown))
                .then(register("rally", AdminCommand::holdPoliticalRally))
                .then(register("gridDistrict").then(CommandManager.argument("state", IntegerArgumentType.integer(1))
                        .then(CommandManager.argument("chunkX", IntegerArgumentType.integer())
                        .then(CommandManager.argument("chunkZ", IntegerArgumentType.integer())
                        .then(CommandManager.argument("district", IntegerArgumentType.integer(0, 99)).executes(AdminCommand::setGridDistrict))))))
                .then(register("clearFlipLines").then(CommandManager.argument("state", IntegerArgumentType.integer(1)).executes(AdminCommand::clearFlipLines)))
                .then(register("states", AdminCommand::listPoliticalStates))
                .then(register("law").then(CommandManager.argument("action", StringArgumentType.word())
                        .then(CommandManager.argument("state", IntegerArgumentType.integer(1))
                        .executes(AdminCommand::manageLaw)
                        .then(CommandManager.argument("name", StringArgumentType.greedyString()).executes(AdminCommand::manageLaw)))))
                .requires((serverCommandSource) -> serverCommandSource.hasPermissionLevel(2))
        );
        // Player-facing paper-ballot command; unlike /mca-admin it is available to ordinary players.
        dispatcher.register(CommandManager.literal("mca")
                .then(CommandManager.literal("ballot")
                        .then(CommandManager.literal("democrat").executes(ctx -> castBallot(ctx, Party.DEMOCRAT)))
                        .then(CommandManager.literal("republican").executes(ctx -> castBallot(ctx, Party.REPUBLICAN)))
                        .then(CommandManager.literal("independent").executes(ctx -> castBallot(ctx, Party.INDEPENDENT)))));
    }

    private static int spawnTestSettlement(CommandContext<ServerCommandSource> ctx, boolean city) {
        return spawnTestSettlement(ctx, city, false);
    }

    private static int spawnTestSettlement(CommandContext<ServerCommandSource> ctx, boolean city, boolean suburb) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) { fail("Run this command as a player while standing on suitable land.", ctx); return 0; }
        ServerWorld world = ctx.getSource().getWorld();
        // Put the settlement just ahead of the player, using the direction they face.
        int[] size = SettlementGenerator.footprint(city);
        int x = player.getBlockX() - size[0] / 2;
        int z = player.getBlockZ() - size[1] / 2;
        switch (player.getHorizontalFacing()) {
            case NORTH -> z = player.getBlockZ() - 8 - size[1];
            case SOUTH -> z = player.getBlockZ() + 8;
            case WEST -> x = player.getBlockX() - 8 - size[0];
            default -> x = player.getBlockX() + 8;
        }
        BlockPos corner = new BlockPos(x, player.getBlockY(), z);
        int buildings = suburb ? SettlementGenerator.generateSuburb(world, corner)
                : VillageDevelopmentManager.spawnTestSettlement(world, corner, city);
        if (buildings == 0) {
            fail("Could not fit a " + (suburb ? "suburb" : city ? "city" : "town") + " there. Too much of the area is water, cliffs or existing builds. Turn or move and try again.", ctx);
            return 0;
        }
        success("Building a " + (suburb ? "suburb" : city ? "city" : "town") + " with " + buildings + " buildings ahead of you. It will appear over the next few seconds.", ctx);
        return 1;
    }

    private static int inspectBuildings(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        int found = net.mca.server.world.settlement.CrewManager.get(ctx.getSource().getWorld()).inspect(ctx.getSource().getWorld(), player);
        return found;
    }

    private static BlockPos column(CommandContext<ServerCommandSource> ctx, boolean given) {
        BlockPos at = BlockPos.ofFloored(ctx.getSource().getPosition());
        return given ? new BlockPos(IntegerArgumentType.getInteger(ctx, "x"), at.getY(), IntegerArgumentType.getInteger(ctx, "z")) : at;
    }

    private static int demolish(CommandContext<ServerCommandSource> ctx, boolean given) {
        ServerWorld world = ctx.getSource().getWorld();
        var target = net.mca.server.world.settlement.CrewManager.find(world, column(ctx, given), true);
        if (target == null) {
            fail("No empty or abandoned building there. Use /mca-admin inspect to see the list.", ctx);
            return 0;
        }
        net.mca.server.world.settlement.CrewManager.get(world).demolish(world, target);
        success("Demolishing the " + target.type().replace('_', ' ') + " down to its floor. Villagers within 64 blocks will do the work.", ctx);
        return 1;
    }

    private static int repaint(CommandContext<ServerCommandSource> ctx, boolean given) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        ServerWorld world = ctx.getSource().getWorld();
        var target = net.mca.server.world.settlement.CrewManager.find(world, column(ctx, given), false);
        if (target == null) {
            fail("Stand in or near a building first.", ctx);
            return 0;
        }
        net.mca.server.world.settlement.BlockPicker.open(player, block -> {
            net.mca.server.world.settlement.CrewManager.get(world).repaint(world, target, block);
            player.sendMessage(Text.literal("Repainting started. Villagers within 64 blocks will do the work."), false);
        });
        return 1;
    }

    private static int renovate(CommandContext<ServerCommandSource> ctx, boolean given) {
        BlockPos at = BlockPos.ofFloored(ctx.getSource().getPosition());
        if (given) at = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"), at.getY(), IntegerArgumentType.getInteger(ctx, "z"));
        boolean ok = net.mca.server.world.settlement.CrewManager.get(ctx.getSource().getWorld()).renovate(ctx.getSource().getWorld(), at);
        if (ok) success("Renovation started. Villagers within 64 blocks will do the work.", ctx);
        else fail("No abandoned building within 64 blocks.", ctx);
        return ok ? 1 : 0;
    }

    private static int moveIn(CommandContext<ServerCommandSource> ctx) {
        boolean ok = net.mca.server.world.settlement.CrewManager.moveIn(ctx.getSource().getWorld(),
                IntegerArgumentType.getInteger(ctx, "x"), IntegerArgumentType.getInteger(ctx, "z"));
        if (ok) success("A new family moved in.", ctx);
        else fail("No empty home there.", ctx);
        return ok ? 1 : 0;
    }

    private static int construct(CommandContext<ServerCommandSource> ctx) {
        BlockPos at = BlockPos.ofFloored(ctx.getSource().getPosition());
        boolean ok = net.mca.server.world.settlement.CrewManager.get(ctx.getSource().getWorld())
                .construct(ctx.getSource().getWorld(), StringArgumentType.getString(ctx, "type"), at.add(3, -1, 3));
        if (ok) success("Construction site marked out. Villagers within 64 blocks will build it.", ctx);
        else fail("Unknown building type, or the ground to the south-east is not clear and level enough.", ctx);
        return ok ? 1 : 0;
    }

    private static int proposeDevelopment(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        ServerWorld world = ctx.getSource().getWorld();
        Village village = VillageManager.get(world).findNearestVillage(player.getBlockPos(), 160).orElse(null);
        if (village == null || !net.mca.server.world.data.VillageDevelopmentManager.proposeAt(village, world, player.getBlockPos().down())) {
            fail("Stand on flat natural ground near a village with no project already running.", ctx);
            return 0;
        }
        success("Project proposed here for " + village.getName() + ".", ctx);
        player.sendMessage(Text.literal("[APPROVE PROJECT]").setStyle(net.minecraft.text.Style.EMPTY.withColor(Formatting.GREEN)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/mca development approve " + village.getId()))), false);
        return 1;
    }

    private static int castBallot(CommandContext<ServerCommandSource> ctx, Party party) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        boolean recorded = PoliticsManager.get(ctx.getSource().getWorld()).castPlayerBallot(player, party);
        if (!recorded) fail("Your ballot could not be recorded. Check that polls are open and you have not already voted.", ctx);
        return recorded ? 1 : 0;
    }

    private static int runPoliticsElection(CommandContext<ServerCommandSource> ctx) {
        PoliticsManager.get(ctx.getSource().getWorld()).runAdministratorElection();
        success("Election Day started. Ballots remain open until each state, county, and town reaches its poll-closing time; results will appear as polls close.", ctx);
        return 1;
    }


    private static int showElectionResults(CommandContext<ServerCommandSource> ctx) {
        PoliticsManager politics = PoliticsManager.get(ctx.getSource().getWorld());
        for (PoliticalState state : politics.getStates()) {
            success(state.name + " — recorded actual simulated ballots:", ctx);
            if (state.latestElectionResults.isEmpty()) success("  No state or district ballot records yet.", ctx);
            state.latestElectionResults.forEach((office, result) -> {
                success("  " + office + ": " + result, ctx);
                int count = state.latestIndividualBallots.getOrDefault(office, Collections.emptyList()).size();
                success("    Saved individual ballots: " + count, ctx);
            });
        }
        for (County county : politics.getCounties()) {
            int savedCountyBallots = county.latestIndividualBallots.size();
            success(county.name + " County — " + county.latestElectionResults + " | saved individual ballots: " + savedCountyBallots, ctx);
        }
        return 1;
    }

    private static int setGovernmentTaxRate(CommandContext<ServerCommandSource> ctx) {
        String scope = StringArgumentType.getString(ctx, "scope").toLowerCase(Locale.ROOT);
        int id = IntegerArgumentType.getInteger(ctx, "id");
        float rate = (float) DoubleArgumentType.getDouble(ctx, "rate");
        PoliticsManager politics = PoliticsManager.get(ctx.getSource().getWorld());
        if (scope.equals("state")) {
            PoliticalState state = politics.getStates().stream().filter(s -> s.id == id).findFirst().orElse(null);
            if (state == null) { fail("Unknown state ID.", ctx); return 0; }
            state.stateTaxRate = rate; politics.markDirty();
            success(state.name + " state tax rate set to " + String.format(Locale.ROOT, "%.1f", rate * 100) + "%.", ctx);
            return 1;
        }
        if (scope.equals("county")) {
            County county = politics.getCounties().stream().filter(c -> c.id == id).findFirst().orElse(null);
            if (county == null) { fail("Unknown county ID.", ctx); return 0; }
            if (rate > 0.10f) { fail("County tax rates cannot exceed 10%.", ctx); return 0; }
            county.countyTaxRate = rate; politics.markDirty();
            success(county.name + " County tax rate set to " + String.format(Locale.ROOT, "%.1f", rate * 100) + "%.", ctx);
            return 1;
        }
        fail("Scope must be state or county.", ctx); return 0;
    }

    private static int spendGovernmentBudget(CommandContext<ServerCommandSource> ctx) {
        String scope = StringArgumentType.getString(ctx, "scope").toLowerCase(Locale.ROOT);
        String category = StringArgumentType.getString(ctx, "category").toLowerCase(Locale.ROOT);
        int id = IntegerArgumentType.getInteger(ctx, "id");
        long amount = IntegerArgumentType.getInteger(ctx, "amount");
        PoliticsManager politics = PoliticsManager.get(ctx.getSource().getWorld());
        if (scope.equals("state")) {
            PoliticalState state = politics.getStates().stream().filter(s -> s.id == id).findFirst().orElse(null);
            if (state == null) { fail("Unknown state ID.", ctx); return 0; }
            if (state.treasury < amount) { fail("Insufficient state treasury funds.", ctx); return 0; }
            switch (category) {
                case "publicworks" -> state.publicWorksBudget += amount;
                case "safety" -> state.safetyBudget += amount;
                case "services" -> state.servicesBudget += amount;
                default -> { fail("State spending category must be publicworks, safety, or services.", ctx); return 0; }
            }
            state.treasury -= amount; state.governmentExpenses += amount; politics.markDirty();
            success(state.name + " spent " + amount + " from its treasury on " + category + ".", ctx); return 1;
        }
        if (scope.equals("county")) {
            County county = politics.getCounties().stream().filter(c -> c.id == id).findFirst().orElse(null);
            if (county == null) { fail("Unknown county ID.", ctx); return 0; }
            if (county.treasury < amount) { fail("Insufficient county treasury funds.", ctx); return 0; }
            switch (category) {
                case "publicworks" -> county.publicWorksBudget += amount;
                case "services" -> county.servicesBudget += amount;
                default -> { fail("County spending category must be publicworks or services.", ctx); return 0; }
            }
            county.treasury -= amount; county.expenses += amount; politics.markDirty();
            success(county.name + " County spent " + amount + " from its treasury on " + category + ".", ctx); return 1;
        }
        fail("Scope must be state or county.", ctx); return 0;
    }

    private static int showPoliticsBudgets(CommandContext<ServerCommandSource> ctx) {
        PoliticsManager politics = PoliticsManager.get(ctx.getSource().getWorld());
        success("Government budgets (simulation currency; cumulative totals):", ctx);
        for (PoliticalState state : politics.getStates()) {
            success(state.name + " — treasury " + state.treasury + " | tax revenue " + state.taxRevenue
                    + " | expenses " + state.governmentExpenses + " | public works " + state.publicWorksBudget
                    + " | safety " + state.safetyBudget + " | services " + state.servicesBudget, ctx);
        }
        for (County county : politics.getCounties()) {
            success(county.name + " County — treasury " + county.treasury + " | tax revenue " + county.taxRevenue
                    + " | expenses " + county.expenses + " | public works " + county.publicWorksBudget
                    + " | services " + county.servicesBudget, ctx);
        }
        return 1;
    }

    private static int redistrictPolitics(CommandContext<ServerCommandSource> ctx) {
        PoliticsManager.get(ctx.getSource().getWorld()).redistrictNow();
        success("Redistricted all formed states using the automatic geographic allocation.", ctx);
        return 1;
    }

    private static int holdPoliticalRally(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        Village nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        for (Village village : VillageManager.get(ctx.getSource().getWorld())) {
            if (!village.isVillage()) continue;
            net.minecraft.util.math.Vec3i center = village.getCenter();
            double dx = center.getX() - player.getX();
            double dz = center.getZ() - player.getZ();
            double distance = dx * dx + dz * dz;
            if (distance < nearestDistance) { nearestDistance = distance; nearest = village; }
        }
        if (nearest == null || nearestDistance > 256.0 * 256.0) {
            fail("No town found within 256 blocks. Stand near a registered town and try again.", ctx);
            return 0;
        }
        int crowd = PoliticsManager.get(ctx.getSource().getWorld()).holdRally(nearest);
        if (crowd == 0) {
            fail("This town has no elected mayor or state governor available to hold a rally.", ctx);
            return 0;
        }
        success("Rally held in " + nearest.getName() + ". " + crowd + " loaded residents were invited toward the town center; local partisan momentum and approval were updated.", ctx);
        return 1;
    }

    private static int bringOfficialsToTown(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        ServerWorld world = ctx.getSource().getWorld();
        Set<UUID> ids = new HashSet<>();
        for (PoliticalState state : PoliticsManager.get(world).getStates()) {
            if (state.governor != null) ids.add(state.governor.id());
            state.senators.forEach(o -> ids.add(o.id()));
            state.representatives.values().forEach(o -> ids.add(o.id()));
        }
        for (Village village : VillageManager.get(world)) {
            Official local = village.getPolitics().local;
            if (local != null) ids.add(local.id());
        }
        int moved = 0;
        for (UUID id : ids) {
            Entity official = world.getEntity(id);
            if (official != null && official != player) {
                official.teleport(world, player.getX() + 1.5 + (moved % 3), player.getY(), player.getZ() + 1.5,
                        Set.of(), official.getYaw(), official.getPitch());
                moved++;
            }
        }
        success("Moved " + moved + " currently loaded elected official(s) to your position. Unloaded officials were left untouched.", ctx);
        return moved;
    }

    private static int listPoliticalStates(CommandContext<ServerCommandSource> ctx) {
        for (PoliticalState state : PoliticsManager.get(ctx.getSource().getWorld()).getStates()) {
            success("State " + state.id + ": " + state.name + " | " + state.villageIds.size()
                    + " villages | " + state.activeLaws.size() + " active law(s) | "
                    + (state.governor == null ? "no governor" : "Governor: " + state.governor.name()) + " | "
                    + state.representatives.size() + " of " + state.getDistrictCount() + " district seats filled | "
                    + state.senators.size() + " senator(s)", ctx);
        }
        return 1;
    }

    private static int setGridDistrict(CommandContext<ServerCommandSource> ctx) {
        int state = IntegerArgumentType.getInteger(ctx, "state");
        int x = IntegerArgumentType.getInteger(ctx, "chunkX");
        int z = IntegerArgumentType.getInteger(ctx, "chunkZ");
        int district = IntegerArgumentType.getInteger(ctx, "district");
        boolean ok = PoliticsManager.get(ctx.getSource().getWorld()).setGridDistrict(state, x, z, district);
        if (ok) success("Assigned 16x16 grid cell " + x + "," + z + " to district " + district + ".", ctx);
        else fail("Districts are now drawn automatically from where towns are, so they can no longer be painted by hand. Use /mca-admin redistrict to redraw them.", ctx);
        return ok ? 1 : 0;
    }

    private static int clearFlipLines(CommandContext<ServerCommandSource> ctx) {
        boolean ok = PoliticsManager.get(ctx.getSource().getWorld()).clearGridFlipHistory(IntegerArgumentType.getInteger(ctx, "state"));
        if (ok) success("Cleared saved district flip-line history.", ctx); else fail("Unknown state.", ctx);
        return ok ? 1 : 0;
    }

    private static int saveCustomBuilding(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        String name = StringArgumentType.getString(ctx, "name");
        int radius = IntegerArgumentType.getInteger(ctx, "radius");
        boolean saved = CustomBuildingLibrary.get(ctx.getSource().getWorld()).save(
                ctx.getSource().getWorld(), name, player.getBlockPos(), radius);
        if (saved) success("Saved building blueprint '" + name + "' around your position. Use /mca-admin building preview " + name + " and /mca-admin building place " + name + " none.", ctx);
        else fail("Could not save blueprint. Use a radius from 1–16 and ensure the selected area contains blocks and no more than 32,768 non-air blocks.", ctx);
        return saved ? 1 : 0;
    }

    private static int listCustomBuildings(CommandContext<ServerCommandSource> ctx) {
        Set<String> names = CustomBuildingLibrary.get(ctx.getSource().getWorld()).names();
        success(names.isEmpty() ? "No saved custom building blueprints." : "Saved custom buildings: " + String.join(", ", names), ctx);
        return names.size();
    }

    private static int previewCustomBuilding(CommandContext<ServerCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        String preview = CustomBuildingLibrary.get(ctx.getSource().getWorld()).preview(name);
        if (preview == null) { fail("No saved building named '" + name + "'.", ctx); return 0; }
        success("Blueprint preview: " + preview + ". Placement origin is your current block position.", ctx);
        return 1;
    }

    private static int placeCustomBuilding(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        String name = StringArgumentType.getString(ctx, "name");
        String rotationName = StringArgumentType.getString(ctx, "rotation").toLowerCase(Locale.ROOT);
        BlockRotation rotation = switch (rotationName) {
            case "none", "0" -> BlockRotation.NONE;
            case "cw90", "90" -> BlockRotation.CLOCKWISE_90;
            case "180" -> BlockRotation.CLOCKWISE_180;
            case "ccw90", "270" -> BlockRotation.COUNTERCLOCKWISE_90;
            default -> null;
        };
        if (rotation == null) { fail("Rotation must be none, cw90, 180, or ccw90.", ctx); return 0; }
        boolean placed = CustomBuildingLibrary.get(ctx.getSource().getWorld()).place(
                ctx.getSource().getWorld(), name, player.getBlockPos(), rotation);
        if (placed) success("Placed custom building '" + name + "' at your position, rotation " + rotationName + ".", ctx);
        else fail("Could not place blueprint. Check its name and saved data.", ctx);
        return placed ? 1 : 0;
    }

    private static int deleteCustomBuilding(CommandContext<ServerCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        boolean removed = CustomBuildingLibrary.get(ctx.getSource().getWorld()).delete(name);
        if (removed) success("Deleted custom building blueprint '" + name + "'.", ctx);
        else fail("No saved building named '" + name + "'.", ctx);
        return removed ? 1 : 0;
    }

    private static int manageLaw(CommandContext<ServerCommandSource> ctx) {
        String action = StringArgumentType.getString(ctx, "action").toLowerCase(Locale.ROOT);
        int id = IntegerArgumentType.getInteger(ctx, "state");
        // Brigadier CommandContext does not expose a getArguments() map. The
        // "name" argument is intentionally optional for the "list" action,
        // so read it defensively when the nested greedy-string node is present.
        String name = "";
        try {
            name = StringArgumentType.getString(ctx, "name").trim();
        } catch (IllegalArgumentException ignored) {
            // No name argument was supplied; valid for "law list <state>".
        }
        PoliticalState state = PoliticsManager.get(ctx.getSource().getWorld()).getStates().stream().filter(s -> s.id == id).findFirst().orElse(null);
        if (state == null) { fail("Unknown political state.", ctx); return 0; }
        PoliticsManager politics = PoliticsManager.get(ctx.getSource().getWorld());
        if (action.equals("propose") && !name.isBlank()) {
            state.proposedLaws.add(name); state.billStatus.put(name, "proposed"); politics.markDirty();
            success("Bill introduced in " + state.name + ": " + name + ". Open debate with /mca-admin law debate " + id + " " + name + "|your argument", ctx); return 1;
        }
        if (action.equals("debate") && name.contains("|")) {
            String[] parts = name.split("\\|", 2);
            String bill = parts[0].trim(); String statement = parts[1].trim();
            boolean recorded = politics.recordBillDebate(id, bill, statement);
            if (recorded) success("Debate contribution recorded for " + bill + ".", ctx);
            else fail("The bill must exist as a pending proposal. Use: law debate <state> <bill>|<argument>.", ctx);
            return recorded ? 1 : 0;
        }
        if (action.equals("vote") && !name.isBlank()) {
            String result = politics.holdLegislativeVote(id, name);
            if (result == null) { fail("No pending bill with that exact name.", ctx); return 0; }
            success(state.name + " legislative roll call — " + name + ": " + result, ctx); return 1;
        }
        if (action.equals("pass") && !name.isBlank()) {
            String result = politics.holdLegislativeVote(id, name);
            if (result == null) { fail("No pending bill with that exact name.", ctx); return 0; }
            success(state.name + " legislative roll call — " + name + ": " + result, ctx); return 1;
        }
        if (action.equals("veto") && !name.isBlank()) {
            boolean vetoed = politics.vetoBill(id, name);
            if (vetoed) success("Governor " + state.governor.name() + " vetoed " + name + ". Legislature may attempt a two-thirds override.", ctx);
            else fail("The bill must be enacted and the state must have a governor before it can be vetoed.", ctx);
            return vetoed ? 1 : 0;
        }
        if ((action.equals("override") || action.equals("override-veto")) && !name.isBlank()) {
            String result = politics.overrideVeto(id, name);
            if (result == null) { fail("That bill is not currently vetoed.", ctx); return 0; }
            success(state.name + " veto override roll call — " + name + ": " + result, ctx); return 1;
        }
        if (action.equals("repeal") && state.activeLaws.remove(name)) {
            PoliticsManager.get(ctx.getSource().getWorld()).markDirty(); success(state.name + " repealed: " + name, ctx); return 1;
        }
        if (action.equals("list")) {
            success(state.name + " active laws: " + String.join("; ", state.activeLaws), ctx);
            success(state.name + " pending proposals: " + String.join("; ", state.proposedLaws), ctx);
            success(state.name + " vetoed bills: " + String.join("; ", state.vetoedLaws), ctx); return 1;
        }
        if (action.equals("status") && !name.isBlank()) {
            success(name + ": " + state.billStatus.getOrDefault(name, "No recorded legislative action."), ctx);
            success("Vote: " + state.billVoteRecords.getOrDefault(name, "No roll call recorded."), ctx);
            success("Individual votes: " + state.billIndividualVotes.getOrDefault(name, "No individual votes recorded."), ctx);
            success("Debate: " + state.billDebates.getOrDefault(name, "No debate summary recorded."), ctx);
            return 1;
        }
        fail("Use law list <state>, propose <state> <bill>, debate <state> <bill>|<argument>, vote <state> <bill>, veto <state> <bill>, override <state> <bill>, repeal <state> <bill>, or status <state> <bill>.", ctx);
        return 0;
    }

    private static int listVillages(CommandContext<ServerCommandSource> ctx) {
        for (Village village : VillageManager.get(ctx.getSource().getWorld())) {
            final BlockPos pos = village.getBox().getCenter();
            success(String.format(Locale.ROOT, "%d: %s with %d buildings and %d/%d villager(s)",
                            village.getId(),
                            village.getName(),
                            village.getBuildings().size(),
                            village.getPopulation(),
                            village.getMaxPopulation()
                    ), ctx,
                    new HoverEvent(HoverEvent.Action.SHOW_TEXT, Text.translatable("chat.coordinates.tooltip")),
                    new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/tp @s " + pos.getX() + " ~ " + pos.getZ()));
        }
        return 0;
    }

    private static int assumeNameDead(CommandContext<ServerCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        FamilyTree tree = FamilyTree.get(ctx.getSource().getWorld());
        List<FamilyTreeNode> collect = tree.getAllWithName(name).filter(n -> !n.isDeceased()).toList();
        if (collect.isEmpty()) {
            fail("Villager does not exist.", ctx);
        } else if (collect.size() == 1) {
            collect.get(0).setDeceased(true);
            assumeDead(ctx, collect.get(0).id());
            success("Villager has been marked as deceased", ctx);
        } else {
            fail("Villager not unique, use uuid!", ctx);
        }
        return 0;
    }

    private static int assumeUuidDead(CommandContext<ServerCommandSource> ctx) {
        UUID uuid = UuidArgumentType.getUuid(ctx, "uuid");
        FamilyTree tree = FamilyTree.get(ctx.getSource().getWorld());
        Optional<FamilyTreeNode> node = tree.getOrEmpty(uuid);
        if (node.isPresent()) {
            node.get().setDeceased(true);
            assumeDead(ctx, uuid);
            success("Villager has been marked as deceased", ctx);
        } else {
            fail("Villager does not exist.", ctx);
        }
        return 0;
    }

    private static void assumeDead(CommandContext<ServerCommandSource> ctx, UUID uuid) {
        //remove from villages
        for (Village village : VillageManager.get(ctx.getSource().getWorld())) {
            village.removeResident(uuid);
        }

        //remove spouse too
        FamilyTree tree = FamilyTree.get(ctx.getSource().getWorld());
        Optional<FamilyTreeNode> node = tree.getOrEmpty(uuid);
        node.filter(n -> n.partner() != null).ifPresent(n -> n.updatePartner(null, RelationshipState.WIDOW));

        //remove from player spouse
        ctx.getSource().getWorld().getPlayers().forEach(player -> {
            PlayerSaveData playerData = PlayerSaveData.get(player);
            if (playerData.getPartnerUUID().orElse(Util.NIL_UUID).equals(uuid)) {
                playerData.endRelationShip(RelationshipState.SINGLE);
            }
        });
    }

    private static int removeVillageWithId(CommandContext<ServerCommandSource> ctx) {
        int id = IntegerArgumentType.getInteger(ctx, "id");
        if (VillageManager.get(ctx.getSource().getWorld()).removeVillage(id)) {
            success("Village deleted.", ctx);
        } else {
            fail("Village with this ID does not exist.", ctx);
        }
        return 0;
    }

    private static int convertVanillaVillagers(CommandContext<ServerCommandSource> ctx) {
        int radius = IntegerArgumentType.getInteger(ctx, "radius");
        ServerWorld world = ctx.getSource().getWorld();
        world.getEntitiesByType(EntityType.VILLAGER, x -> true).stream().map(VillagerEntity.class::cast).forEach(v -> {
            if (v.distanceTo(ctx.getSource().getEntity()) < radius) {
                SpawnQueue.getInstance().convert(v);
            }
        });
        return 0;
    }

    private static int setBuildingType(CommandContext<ServerCommandSource> ctx, String type) {
        PlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;

        VillageManager villages = VillageManager.get(ctx.getSource().getWorld());
        Optional<Village> village = villages.findNearestVillage(player);

        Optional<Building> building = village.flatMap(v -> v.getBuildings().values().stream().filter((b) ->
                b.containsPos(player.getBlockPos())).findAny());
        if (building.isPresent()) {
            if (building.get().getType().equals(type)) {
                building.get().setTypeForced(false);
                building.get().determineType();
            } else {
                building.get().setTypeForced(true);
                building.get().setType(type);
            }
        } else {
            fail(Text.translatable("blueprint.noBuilding").getString(), ctx);
        }
        return 0;
    }

    private static int forceBuildingType(CommandContext<ServerCommandSource> ctx) {
        return setBuildingType(ctx, StringArgumentType.getString(ctx, "type"));
    }

    private static int clearForcedBuildingType(CommandContext<ServerCommandSource> ctx) {
        return setBuildingType(ctx, null);
    }

    private static int removeVillage(CommandContext<ServerCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        List<Village> collect = VillageManager.get(ctx.getSource().getWorld()).findVillages(v -> v.getName().equals(name)).toList();
        if (collect.isEmpty()) {
            fail("No village with this name exists.", ctx);
        } else if (collect.size() > 1) {
            success("Village deleted.", ctx);
            fail("No village with this name exists.", ctx);
        } else if (VillageManager.get(ctx.getSource().getWorld()).removeVillage(collect.get(0).getId())) {
            success("Village deleted.", ctx);
        } else {
            fail("Unknown error.", ctx);
        }
        return 0;
    }

    private static int buildingProcessingRate(CommandContext<ServerCommandSource> ctx) {
        int cooldown = IntegerArgumentType.getInteger(ctx, "cooldown");
        VillageManager.get(ctx.getSource().getWorld()).setBuildingCooldown(cooldown);
        return 0;
    }

    private static int resetPlayerData(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        PlayerSaveData playerData = PlayerSaveData.get(player);
        playerData.reset();
        success("Player data reset.", ctx);
        return 0;
    }

    private static int resetMarriage(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        PlayerSaveData playerData = PlayerSaveData.get(player);
        playerData.endRelationShip(RelationshipState.SINGLE);
        success("Marriage reset.", ctx);
        return 0;
    }

    private static int decrementHearts(CommandContext<ServerCommandSource> ctx) {
        PlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        getLoadedVillagers(ctx).forEach(v -> v.getVillagerBrain().getMemoriesForPlayer(player).modHearts(-10));
        return 0;
    }

    private static int incrementHearts(CommandContext<ServerCommandSource> ctx) {
        PlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;
        getLoadedVillagers(ctx).forEach(v -> v.getVillagerBrain().getMemoriesForPlayer(player).modHearts(10));
        return 0;
    }

    private static int forceChildGrowth(CommandContext<ServerCommandSource> ctx) {
        getLoadedVillagers(ctx).forEach(v -> v.setBreedingAge(0));
        return 0;
    }

    private static int forceBabyGrowth(CommandContext<ServerCommandSource> ctx) {
        PlayerEntity player = ctx.getSource().getPlayer();
        ItemStack heldStack;
        if (player != null) {
            heldStack = player.getMainHandStack();

            if (heldStack.getItem() instanceof BabyItem) {
                NbtCompound nbt = BabyItem.getBabyNbt(heldStack);
                nbt.putInt("age", Config.getInstance().babyItemGrowUpTime);
                success("Baby is old enough to place now.", ctx);
            } else {
                fail("Hold a baby first.", ctx);
            }
        }
        return 0;
    }

    private static int forceFullHearts(CommandContext<ServerCommandSource> ctx) {
        PlayerEntity player = ctx.getSource().getPlayer();
        if (player != null) {
            getLoadedVillagers(ctx).forEach(v -> {
                v.getVillagerBrain().getMemoriesForPlayer(player).setHearts(1000);
            });
        }
        return 0;
    }

    private static int restoreClearedVillagers(CommandContext<ServerCommandSource> ctx) {
        storedVillagers.forEach(tag ->
                EntityType.getEntityFromNbt(tag, ctx.getSource().getWorld()).ifPresent(v ->
                        ctx.getSource().getWorld().spawnEntity(v)
                )
        );
        storedVillagers.clear();
        success("Restored cleared villagers.", ctx);
        return 0;
    }

    private static ArgumentBuilder<ServerCommandSource, ?> register(String name, Command<ServerCommandSource> cmd) {
        return CommandManager.literal(name).requires(cs -> cs.hasPermissionLevel(2)).executes(cmd);
    }

    private static ArgumentBuilder<ServerCommandSource, ?> register(String name) {
        return CommandManager.literal(name).requires(cs -> cs.hasPermissionLevel(2));
    }

    private static int clearLoadedVillagers(final CommandContext<ServerCommandSource> ctx) {
        storedVillagers.clear();
        getLoadedVillagers(ctx).forEach(v -> {
            NbtCompound tag = new NbtCompound();
            if (v.saveSelfNbt(tag)) {
                storedVillagers.add(tag);
                v.discard();
            }
        });

        success("Removed loaded villagers.", ctx);
        return 0;
    }

    private static Stream<VillagerEntityMCA> getLoadedVillagers(final CommandContext<ServerCommandSource> ctx) {
        ServerWorld world = ctx.getSource().getWorld();
        return Stream.concat(world.getEntitiesByType(EntitiesMCA.FEMALE_VILLAGER.get(), x -> true).stream(), world.getEntitiesByType(EntitiesMCA.MALE_VILLAGER.get(), x -> true).stream()).map(VillagerEntityMCA.class::cast);
    }

    private static void success(String message, CommandContext<ServerCommandSource> ctx, Object... events) {
        ctx.getSource().sendFeedback(() -> message(message, GREEN, events), true);
    }

    private static void fail(String message, CommandContext<ServerCommandSource> ctx, Object... events) {
        ctx.getSource().sendError(message(message, RED, events));
    }

    private static Text message(String message, Formatting red, Object[] events) {
        MutableText data = Text.literal(message).formatted(red);
        for (Object evt : events) {
            if (evt instanceof ClickEvent clickEvent) {
                data.styled((style -> style.withClickEvent(clickEvent)));
            }
            if (evt instanceof HoverEvent hoverEvent) {
                data.styled((style -> style.withHoverEvent(hoverEvent)));
            }
        }
        return data;
    }

    private static int displayHelp(CommandContext<ServerCommandSource> ctx) {
        Entity player = ctx.getSource().getEntity();
        if (player == null) {
            return 0;
        }

        sendMessage(player, DARK_RED + "--- " + GOLD + "OP COMMANDS" + DARK_RED + " ---");
        sendMessage(player, WHITE + " /mca-admin forceBuildingType id " + GOLD + " - Force a building's type. " + RED + "(Must be a valid building type)");
        sendMessage(player, WHITE + " /mca-admin forceFullHearts " + GOLD + " - Force all hearts on all villagers.");
        sendMessage(player, WHITE + " /mca-admin forceBabyGrowth " + GOLD + " - Force your baby to grow up.");
        sendMessage(player, WHITE + " /mca-admin forceChildGrowth " + GOLD + " - Force nearby children to grow.");
        sendMessage(player, WHITE + " /mca-admin clearLoadedVillagers " + GOLD + " - Clear all loaded villagers. " + RED + "(IRREVERSIBLE)");
        sendMessage(player, WHITE + " /mca-admin restoreClearedVillagers " + GOLD + " - Restores cleared villagers. ");

        sendMessage(player, WHITE + " /mca-admin election " + GOLD + " - Run local and state elections immediately (bypass poll hours).");
        sendMessage(player, WHITE + " /mca-admin electionResults " + GOLD + " - Show saved state/county results and turnout.");
        sendMessage(player, WHITE + " /mca-admin redistrict " + GOLD + " - Redraw all districts from current town locations and populations.");
        sendMessage(player, WHITE + " /mca-admin officialsToTown " + GOLD + " - Bring loaded elected officials to your position.");
        sendMessage(player, WHITE + " /mca-admin rally " + GOLD + " - Have the nearest town's mayor/governor hold a rally.");
        sendMessage(player, WHITE + " /mca-admin states " + GOLD + " - List state IDs, governors, district seats, senators, and active law counts.");
        sendMessage(player, WHITE + " /mca-admin gridDistrict state chunkX chunkZ district " + GOLD + " - (Disabled: districts are automatic now.)");
        sendMessage(player, WHITE + " /mca-admin law propose|debate|vote|veto|override|status stateId bill " + GOLD + " - Full bill workflow and roll calls.");
        sendMessage(player, WHITE + " /mca-admin tax state|county id rate " + GOLD + " - Set a government tax rate (decimal fraction).");
        sendMessage(player, WHITE + " /mca-admin budget spend state|county id category amount " + GOLD + " - Spend treasury funds on public services.");
        sendMessage(player, WHITE + " /mca-admin building save|list|preview|place|delete " + GOLD + " - Manage saved custom building blueprints.");
        sendMessage(player, WHITE + " /mca-admin spawn town|city " + GOLD + " - Generate a test town or city ahead of you (bridges over water where terrain allows).");
        sendMessage(player, WHITE + " /mca-admin listVillages " + GOLD + " - Prints a list of all villages.");
        sendMessage(player, WHITE + " /mca-admin removeVillage id" + GOLD + " - Removed a village with given ID.");

        sendMessage(player, WHITE + " /mca-admin convertVanillaVillagers radius" + GOLD + " - Convert vanilla villagers in the given radius");

        sendMessage(player, WHITE + " /mca-admin incrementHearts " + GOLD + " - Increase hearts by 10.");
        sendMessage(player, WHITE + " /mca-admin decrementHearts " + GOLD + " - Decrease hearts by 10.");
        sendMessage(player, WHITE + " /mca-admin resetPlayerData " + GOLD + " - Resets genetics.");
        sendMessage(player, WHITE + " /mca-admin resetMarriage " + GOLD + " - Resets your marriage.");

        sendMessage(player, WHITE + " /mca-admin listVillages " + GOLD + " - List all known villages.");
        sendMessage(player, WHITE + " /mca-admin removeVillage " + GOLD + " - Remove a given village.");

        sendMessage(player, DARK_RED + "--- " + GOLD + "GLOBAL COMMANDS" + DARK_RED + " ---");
        sendMessage(player, WHITE + " /mca-admin help " + GOLD + " - Shows this list of commands.");

        return 0;
    }


    private static void sendMessage(Entity commandSender, String message) {
        commandSender.sendMessage(Text.literal(GOLD + "[MCA] " + RESET + message));
    }
}
