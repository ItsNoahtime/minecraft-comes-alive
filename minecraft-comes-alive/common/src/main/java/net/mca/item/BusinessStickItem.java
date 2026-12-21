package net.mca.item;

import net.mca.server.world.data.Building;
import net.mca.server.world.data.Village;
import net.mca.server.world.data.VillageManager;
import net.minecraft.item.Item;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;

/** Marks an already-registered building as a named commercial property. Rename the stick in an anvil first. */
public class BusinessStickItem extends Item {
    public BusinessStickItem(Settings settings) { super(settings.maxCount(1)); }

    @Override
    public ActionResult useOnBlock(ItemUsageContext context) {
        if (!(context.getWorld() instanceof ServerWorld world)) return ActionResult.SUCCESS;
        if (context.getPlayer() == null) return ActionResult.PASS;
        String businessName = context.getStack().hasCustomName()
                ? context.getStack().getName().getString() : "";
        if (businessName.isBlank()) {
            context.getPlayer().sendMessage(Text.literal("Rename this stick in an anvil to the business name first.").formatted(Formatting.RED), true);
            return ActionResult.FAIL;
        }
        Village village = VillageManager.get(world).findNearestVillage(context.getBlockPos(), Village.BORDER_MARGIN).orElse(null);
        if (village == null) {
            context.getPlayer().sendMessage(Text.literal("No registered MCA village is nearby.").formatted(Formatting.RED), true);
            return ActionResult.FAIL;
        }
        Building building = village.getBuildings().values().stream()
                .filter(b -> b.containsPos(context.getBlockPos())).findFirst().orElse(null);
        if (building == null) {
            context.getPlayer().sendMessage(Text.literal("That block is not inside a registered building.").formatted(Formatting.RED), true);
            return ActionResult.FAIL;
        }
        building.setTypeForced(true);
        building.setType("commercial_space");
        building.registerBusiness(businessName, context.getPlayer().getName().getString(),
                Math.max(100, building.getSize() * 10), Math.max(1, building.getSize() / 20), world.getTime());
        village.markDirty();
        context.getPlayer().sendMessage(Text.literal("Registered " + businessName + " as a commercial business in " + village.getName() + ".").formatted(Formatting.GREEN), true);
        return ActionResult.SUCCESS;
    }
}
