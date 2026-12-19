package net.mca.politics;

import net.minecraft.nbt.NbtCompound;

/**
 * What a village remembers about a resident's politics. Works while the villager is unloaded.
 */
public record ResidentPolitics(Party party, boolean adult, int conviction) {
    public static ResidentPolitics load(NbtCompound nbt) {
        return new ResidentPolitics(Party.byOrdinal(nbt.getInt("p")), nbt.getBoolean("a"), nbt.getInt("c"));
    }

    public NbtCompound save() {
        NbtCompound nbt = new NbtCompound();
        nbt.putInt("p", party.ordinal());
        nbt.putBoolean("a", adult);
        nbt.putInt("c", conviction);
        return nbt;
    }
}
