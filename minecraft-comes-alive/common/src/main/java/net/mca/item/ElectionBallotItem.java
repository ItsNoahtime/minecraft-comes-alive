package net.mca.item;

import net.mca.politics.PoliticsManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

/** Reusable paper ballot; the actual vote is recorded by the world-persistent election manager. */
public final class ElectionBallotItem extends TooltippedItem {
    public ElectionBallotItem(net.minecraft.item.Item.Settings settings) {
        super(settings.maxCount(1));
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity player, Hand hand) {
        ItemStack stack = player.getStackInHand(hand);
        if (!world.isClient && player instanceof ServerPlayerEntity serverPlayer) {
            PoliticsManager.get(serverPlayer.getServerWorld()).openBallot(serverPlayer);
        }
        return TypedActionResult.success(stack, world.isClient);
    }
}
