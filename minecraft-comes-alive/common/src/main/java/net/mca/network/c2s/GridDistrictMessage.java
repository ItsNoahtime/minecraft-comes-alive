package net.mca.network.c2s;

import net.mca.cobalt.network.Message;
import net.mca.politics.PoliticsManager;
import net.mca.server.world.data.Village;
import net.mca.server.world.data.VillageManager;
import net.minecraft.server.network.ServerPlayerEntity;

import java.io.Serial;

/** Server-authoritative snapped district brush for the Blueprint map. */
public class GridDistrictMessage implements Message {
    @Serial private static final long serialVersionUID = 1L;
    private final int stateId;
    private final int chunkX;
    private final int chunkZ;
    private final int district;

    public GridDistrictMessage(int stateId, int chunkX, int chunkZ, int district) {
        this.stateId = stateId;
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.district = district;
    }

    @Override
    public void receive(ServerPlayerEntity player) {
        Village village = VillageManager.get(player.getServerWorld())
                .findNearestVillage(player).orElse(null);
        if (village == null || village.getPolitics().stateId != stateId) return;
        if (player.getBlockPos().getSquaredDistance(village.getCenter()) > 256 * 256) return;
        PoliticsManager.get(player.getServerWorld()).setGridDistrict(stateId, chunkX, chunkZ, district);
    }
}
