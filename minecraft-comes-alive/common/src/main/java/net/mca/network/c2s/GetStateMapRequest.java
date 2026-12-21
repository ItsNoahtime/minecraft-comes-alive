package net.mca.network.c2s;

import net.mca.cobalt.network.Message;
import net.mca.cobalt.network.NetworkHandler;
import net.mca.network.s2c.StateMapResponse;
import net.mca.politics.PoliticsManager;
import net.minecraft.server.network.ServerPlayerEntity;

import java.io.Serial;

/** Asks for the state map (all states and the drawn chunks around the player). */
public class GetStateMapRequest implements Message {
    @Serial private static final long serialVersionUID = 1L;
    public static final int RADIUS = 1024;

    @Override public void receive(ServerPlayerEntity player) {
        PoliticsManager manager = PoliticsManager.get(player.getServerWorld());
        NetworkHandler.sendToPlayer(new StateMapResponse(manager.buildStateMap(player, RADIUS)), player);
    }
}
