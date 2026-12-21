package net.mca.network.c2s;

import net.mca.cobalt.network.Message;
import net.mca.cobalt.network.NetworkHandler;
import net.mca.network.s2c.StateMapResponse;
import net.mca.politics.PoliticsManager;
import net.minecraft.server.network.ServerPlayerEntity;

import java.io.Serial;

/** Toggles protection on a drawn state. */
public class ToggleStateLockMessage implements Message {
    @Serial private static final long serialVersionUID = 1L;
    private final int stateId;

    public ToggleStateLockMessage(int stateId) { this.stateId = stateId; }

    @Override public void receive(ServerPlayerEntity player) {
        PoliticsManager manager = PoliticsManager.get(player.getServerWorld());
        manager.toggleStateLock(stateId);
        NetworkHandler.sendToPlayer(new StateMapResponse(manager.buildStateMap(player, GetStateMapRequest.RADIUS)), player);
    }
}
