package net.mca.network.c2s;

import net.mca.cobalt.network.Message;
import net.mca.cobalt.network.NetworkHandler;
import net.mca.network.s2c.StateMapResponse;
import net.mca.politics.PoliticsManager;
import net.minecraft.server.network.ServerPlayerEntity;

import java.io.Serial;

/** Deletes a drawn state. */
public class DeleteStateMessage implements Message {
    @Serial private static final long serialVersionUID = 1L;
    private final int stateId;
    private final boolean county;

    public DeleteStateMessage(int stateId, boolean county) {
        this.stateId = stateId;
        this.county = county;
    }

    @Override public void receive(ServerPlayerEntity player) {
        PoliticsManager manager = PoliticsManager.get(player.getServerWorld());
        if (county) {
            manager.deleteCounty(stateId);
        } else {
            manager.deleteDrawnState(stateId);
        }
        NetworkHandler.sendToPlayer(new StateMapResponse(manager.buildStateMap(player, GetStateMapRequest.RADIUS)), player);
    }
}
