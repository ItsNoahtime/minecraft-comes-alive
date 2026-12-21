package net.mca.politics;

import net.minecraft.nbt.NbtCompound;

import java.util.UUID;

/**
 * An elected official. Immutable snapshot, safe to sync to clients.
 */
public record Official(UUID id, String name, Party party, Office office, int votePercent) {
    public static Official load(NbtCompound nbt) {
        return new Official(
                nbt.getUuid("id"),
                nbt.getString("name"),
                Party.byOrdinal(nbt.getInt("party")),
                Office.byOrdinal(nbt.getInt("office")),
                nbt.getInt("votes")
        );
    }

    public NbtCompound save() {
        NbtCompound nbt = new NbtCompound();
        nbt.putUuid("id", id);
        nbt.putString("name", name);
        nbt.putInt("party", party.ordinal());
        nbt.putInt("office", office.ordinal());
        nbt.putInt("votes", votePercent);
        return nbt;
    }
}
