package net.mca.politics;

import net.mca.entity.VillagerEntityMCA;
import net.mca.server.world.data.Village;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.random.Random;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * A villager's political identity. Stored server side in NBT; the village mirrors it for the client.
 */
public class VillagerPolitics {
    private final VillagerEntityMCA entity;

    private Party party = null;
    // 0..100, how loyal the villager is to their party
    private int conviction = 50;
    private Office office = Office.NONE;

    public VillagerPolitics(VillagerEntityMCA entity) {
        this.entity = entity;
    }

    public boolean hasParty() {
        return party != null;
    }

    public Party getParty() {
        return party == null ? Party.INDEPENDENT : party;
    }

    public void setParty(Party party) {
        this.party = party;
    }

    public int getConviction() {
        return conviction;
    }

    public void setConviction(int conviction) {
        this.conviction = Math.max(0, Math.min(100, conviction));
    }

    public Office getOffice() {
        return office;
    }

    public void setOffice(Office office) {
        this.office = office;
    }

    /**
     * Children usually, but not always, take after their parents.
     */
    public void inherit(@Nullable VillagerPolitics mother, @Nullable VillagerPolitics father, Random random) {
        // players have no party, their children decide for themselves
        Party motherParty = mother == null || !mother.hasParty() ? Party.byOrdinal(random.nextInt(Party.VALUES.length)) : mother.getParty();
        Party fatherParty = father == null || !father.hasParty() ? Party.byOrdinal(random.nextInt(Party.VALUES.length)) : father.getParty();
        int motherConviction = mother == null ? 50 : mother.conviction;
        int fatherConviction = father == null ? 50 : father.conviction;

        Party pick;
        float roll = random.nextFloat();
        if (roll < 0.35f) {
            pick = motherParty;
        } else if (roll < 0.70f) {
            pick = fatherParty;
        } else if (roll < 0.85f) {
            pick = Party.INDEPENDENT;
        } else {
            // rebels
            pick = Party.byOrdinal(random.nextInt(2));
        }
        party = pick;
        conviction = Math.max(0, Math.min(100, (motherConviction + fatherConviction) / 2 + random.nextInt(31) - 15));
    }

    /**
     * What this villager says when asked about politics: their party, their office (if any) and how their
     * village votes.
     */
    public void talk(ServerPlayerEntity player) {
        Village village = entity.getResidency().getHomeVillage().orElse(null);
        String townName = village == null ? "this settlement" : village.getName();
        entity.sendChatMessage(player, "dialogue.politics.party." + getParty().name().toLowerCase(Locale.ROOT), townName);


        if (office != Office.NONE && village != null) {
            boolean local = office == Office.MAYOR || office == Office.SUPERVISOR;
            String place = local ? village.getName() : office == Office.COUNTY_EXECUTIVE ? village.getPolitics().countyName : village.getPolitics().stateName;
            entity.sendChatMessage(player, "dialogue.politics.office." + office.name().toLowerCase(Locale.ROOT), place);
        }

        if (village != null) {
            PartyTally tally = village.tallyAll();
            if (tally.total() >= 3) {
                // talk about whichever group has the most people, independents included
                Party leader = tally.getLeader();
                boolean clear = !tally.isTied() && tally.getLeadMargin() >= 0.1f;
                String key = clear && leader == Party.DEMOCRAT ? "democrat" : clear && leader == Party.REPUBLICAN ? "republican" : "split";
                entity.sendChatMessage(player, "dialogue.politics.village." + key, village.getName());
            }
        }
    }

    public void writeToNbt(NbtCompound nbt) {
        NbtCompound politics = new NbtCompound();
        if (party != null) {
            politics.putInt("party", party.ordinal());
        }
        politics.putInt("conviction", conviction);
        politics.putInt("office", office.ordinal());
        nbt.put("politics", politics);
    }

    public void readFromNbt(NbtCompound nbt) {
        if (nbt.contains("politics")) {
            NbtCompound politics = nbt.getCompound("politics");
            party = politics.contains("party") ? Party.byOrdinal(politics.getInt("party")) : null;
            conviction = politics.getInt("conviction");
            office = Office.byOrdinal(politics.getInt("office"));
        }
    }

    public VillagerEntityMCA getEntity() {
        return entity;
    }
}
