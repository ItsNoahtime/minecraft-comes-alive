package net.mca.network.c2s;

import net.mca.cobalt.network.Message;
import net.mca.cobalt.network.NetworkHandler;
import net.mca.network.s2c.GridDistrictsResponse;
import net.mca.politics.PoliticsManager;
import net.mca.server.world.data.Village;
import net.mca.server.world.data.VillageManager;
import net.minecraft.server.network.ServerPlayerEntity;

import java.io.Serial;

/** Requests the district map of the state the player's current settlement belongs to. */
public class GetGridDistrictsRequest implements Message {
    @Serial private static final long serialVersionUID = 1L;
    @Override public void receive(ServerPlayerEntity player) {
        Village village = VillageManager.get(player.getServerWorld()).findNearestVillage(player).orElse(null);
        if (village == null || village.getPolitics().stateId < 0) return;
        if (player.getBlockPos().getSquaredDistance(village.getCenter()) > 256 * 256) return;
        PoliticsManager manager = PoliticsManager.get(player.getServerWorld());
        int stateId = village.getPolitics().stateId;
        NetworkHandler.sendToPlayer(new GridDistrictsResponse(stateId, manager.getGridDistricts(stateId), manager.getGridFlipCells(stateId), manager.buildDistrictMap(stateId)), player);
    }
}
