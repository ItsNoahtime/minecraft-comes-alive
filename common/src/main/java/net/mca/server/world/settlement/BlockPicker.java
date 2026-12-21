package net.mca.server.world.settlement;

import net.minecraft.block.*;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EmptyBlockView;

import java.util.*;
import java.util.function.Consumer;

/** A chest-style menu of every solid building block, including blocks added by other mods. */
public final class BlockPicker extends GenericContainerScreenHandler {
    private static final int PAGE = 45;
    private final SimpleInventory shown;
    private final List<Block> blocks;
    private final Consumer<Block> chosen;
    private int page;

    private BlockPicker(int syncId, PlayerInventory inventory, SimpleInventory shown, Consumer<Block> chosen) {
        super(ScreenHandlerType.GENERIC_9X6, syncId, inventory, shown, 6);
        this.shown = shown;
        this.chosen = chosen;
        this.blocks = paintable();
        fill();
    }

    public static void open(ServerPlayerEntity player, Consumer<Block> chosen) {
        player.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, inventory, p) -> new BlockPicker(syncId, inventory, new SimpleInventory(54), chosen),
                Text.literal("Pick an exterior block")));
    }

    /** Other mods' blocks come first, then vanilla. */
    private static List<Block> paintable() {
        List<Block> list = new ArrayList<>();
        for (Block block : Registries.BLOCK) {
            if (block.asItem() == Items.AIR || block instanceof FallingBlock || block instanceof BlockEntityProvider) continue;
            if (!Block.isShapeFullCube(block.getDefaultState().getCollisionShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN))) continue;
            list.add(block);
        }
        list.sort(Comparator.<Block, Boolean>comparing(b -> Registries.BLOCK.getId(b).getNamespace().equals("minecraft"))
                .thenComparing(b -> Registries.BLOCK.getId(b).toString()));
        return list;
    }

    private void fill() {
        shown.clear();
        for (int i = 0; i < PAGE && page * PAGE + i < blocks.size(); i++) {
            shown.setStack(i, new ItemStack(blocks.get(page * PAGE + i).asItem()));
        }
        shown.setStack(45, new ItemStack(Items.ARROW).setCustomName(Text.literal("Previous page")));
        shown.setStack(49, new ItemStack(Items.PAPER).setCustomName(
                Text.literal("Page " + (page + 1) + " of " + ((blocks.size() + PAGE - 1) / PAGE))));
        shown.setStack(53, new ItemStack(Items.ARROW).setCustomName(Text.literal("Next page")));
    }

    @Override
    public void onSlotClick(int slot, int button, SlotActionType action, PlayerEntity player) {
        int pages = (blocks.size() + PAGE - 1) / PAGE;
        if (action == SlotActionType.PICKUP && slot >= 0 && slot < 54) {
            if (slot == 45 || slot == 53) {
                page = Math.floorMod(page + (slot == 53 ? 1 : -1), pages);
                fill();
            } else if (slot < PAGE && page * PAGE + slot < blocks.size() && player instanceof ServerPlayerEntity server) {
                server.closeHandledScreen();
                chosen.accept(blocks.get(page * PAGE + slot));
                return;
            }
        }
        syncState(); // nothing can ever be taken out of this menu
    }

    @Override
    public ItemStack quickMove(PlayerEntity player, int slot) {
        return ItemStack.EMPTY;
    }
}
