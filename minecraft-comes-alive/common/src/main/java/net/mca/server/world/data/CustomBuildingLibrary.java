package net.mca.server.world.data;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.BlockRotation;
import net.minecraft.world.PersistentState;

import java.util.*;

/** World-persistent player building blueprints. Each block stores its registry ID, block-state properties,
 * and optional block-entity data, so furniture and decorated containers survive save/place operations. */
public final class CustomBuildingLibrary extends PersistentState {
    private static final int MAX_BLOCKS = 32768;
    private final Map<String, NbtCompound> blueprints = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    public static CustomBuildingLibrary get(ServerWorld world) {
        return world.getPersistentStateManager().getOrCreate(
                nbt -> new CustomBuildingLibrary(nbt), CustomBuildingLibrary::new, "mca_custom_buildings");
    }

    private CustomBuildingLibrary() { }

    private CustomBuildingLibrary(NbtCompound nbt) {
        NbtList list = nbt.getList("blueprints", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < list.size(); i++) {
            NbtCompound entry = list.getCompound(i);
            String name = entry.getString("name");
            if (!name.isBlank() && entry.contains("blocks", NbtElement.LIST_TYPE)) blueprints.put(name, entry.copy());
        }
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        NbtList list = new NbtList();
        blueprints.values().forEach(entry -> list.add(entry.copy()));
        nbt.put("blueprints", list);
        return nbt;
    }

    public Set<String> names() { return Collections.unmodifiableSet(blueprints.keySet()); }

    public boolean delete(String name) { boolean removed = blueprints.remove(name) != null; if (removed) markDirty(); return removed; }

    public String preview(String name) {
        NbtCompound entry = blueprints.get(name);
        if (entry == null) return null;
        return name + " — " + entry.getInt("width") + "×" + entry.getInt("height") + "×" + entry.getInt("depth")
                + " blocks; " + entry.getList("blocks", NbtElement.COMPOUND_TYPE).size() + " saved block states";
    }

    public boolean save(ServerWorld world, String name, BlockPos center, int radius) {
        if (name == null || name.isBlank() || name.length() > 32 || radius < 1 || radius > 16) return false;
        BlockPos min = center.add(-radius, -radius, -radius);
        int side = radius * 2 + 1;
        NbtCompound entry = new NbtCompound();
        entry.putString("name", name);
        entry.putInt("width", side);
        entry.putInt("height", side);
        entry.putInt("depth", side);
        entry.putInt("format", 1);
        NbtList blocks = new NbtList();
        for (int y = 0; y < side; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
            BlockPos pos = min.add(x, y, z);
            BlockState state = world.getBlockState(pos);
            if (state.isAir()) continue;
            if (blocks.size() >= MAX_BLOCKS) return false;
            NbtCompound block = new NbtCompound();
            block.putInt("x", x); block.putInt("y", y); block.putInt("z", z);
            block.putString("id", Registries.BLOCK.getId(state.getBlock()).toString());
            NbtCompound properties = new NbtCompound();
            for (Property<?> property : state.getProperties()) properties.putString(property.getName(), getPropertyName(state, property));
            block.put("properties", properties);
            BlockEntity blockEntity = world.getBlockEntity(pos);
            if (blockEntity != null) block.put("block_entity", blockEntity.createNbtWithId());
            blocks.add(block);
        }
        if (blocks.isEmpty()) return false;
        entry.put("blocks", blocks);
        blueprints.put(name, entry);
        markDirty();
        return true;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static String getPropertyName(BlockState state, Property property) {
        return property.name(state.get(property));
    }

    public boolean place(ServerWorld world, String name, BlockPos origin, BlockRotation rotation) {
        NbtCompound entry = blueprints.get(name);
        if (entry == null) return false;
        int width = entry.getInt("width"), depth = entry.getInt("depth");
        NbtList blocks = entry.getList("blocks", NbtElement.COMPOUND_TYPE);
        List<PendingBlock> pending = new ArrayList<>(blocks.size());
        for (int i = 0; i < blocks.size(); i++) {
            NbtCompound block = blocks.getCompound(i);
            BlockPos local = new BlockPos(block.getInt("x"), block.getInt("y"), block.getInt("z"));
            BlockPos rotated = rotate(local, width, depth, rotation);
            Identifier id = Identifier.tryParse(block.getString("id"));
            if (id == null || !Registries.BLOCK.containsId(id)) continue;
            BlockState state = Registries.BLOCK.get(id).getDefaultState();
            NbtCompound properties = block.getCompound("properties");
            for (String propertyName : properties.getKeys()) {
                Property<?> property = state.getBlock().getStateManager().getProperty(propertyName);
                if (property != null) state = applyProperty(state, property, properties.getString(propertyName));
            }
            pending.add(new PendingBlock(origin.add(rotated), state.rotate(rotation),
                    block.contains("block_entity") ? block.getCompound("block_entity").copy() : null));
        }
        // Place all states first, then restore block entities so connected furniture (doors, beds, etc.) can resolve.
        for (PendingBlock block : pending) world.setBlockState(block.pos, block.state, Block.NOTIFY_ALL);
        for (PendingBlock block : pending) {
            if (block.blockEntityNbt == null) continue;
            BlockEntity blockEntity = world.getBlockEntity(block.pos);
            if (blockEntity != null) {
                NbtCompound data = block.blockEntityNbt.copy();
                data.putInt("x", block.pos.getX()); data.putInt("y", block.pos.getY()); data.putInt("z", block.pos.getZ());
                blockEntity.readNbt(data);
                blockEntity.markDirty();
            }
        }
        return !pending.isEmpty();
    }

    private static BlockPos rotate(BlockPos pos, int width, int depth, BlockRotation rotation) {
        return switch (rotation) {
            case NONE -> pos;
            case CLOCKWISE_90 -> new BlockPos(depth - 1 - pos.getZ(), pos.getY(), pos.getX());
            case CLOCKWISE_180 -> new BlockPos(width - 1 - pos.getX(), pos.getY(), depth - 1 - pos.getZ());
            case COUNTERCLOCKWISE_90 -> new BlockPos(pos.getZ(), pos.getY(), width - 1 - pos.getX());
        };
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static BlockState applyProperty(BlockState state, Property property, String value) {
        Optional parsed = property.parse(value);
        if (parsed.isPresent()) {
            return state.with(property, (Comparable) parsed.get());
        }
        return state;
    }

    private record PendingBlock(BlockPos pos, BlockState state, NbtCompound blockEntityNbt) { }
}
