package net.mca.network.c2s;

import net.mca.cobalt.network.Message;
import net.mca.cobalt.network.NetworkHandler;
import net.mca.network.s2c.StateMapResponse;
import net.mca.politics.PoliticsManager;
import net.minecraft.server.network.ServerPlayerEntity;

import java.io.Serial;

/** Creates a new, empty state (or county) to draw. */
public class CreateStateMessage implements Message {
    @Serial private static final long serialVersionUID = 1L;
    private final String name;
    private final int color;
    private final boolean county;

    public CreateStateMessage(String name, int color, boolean county) {
        this.name = name;
        this.color = color;
        this.county = county;
    }

    @Override public void receive(ServerPlayerEntity player) {
        PoliticsManager manager = PoliticsManager.get(player.getServerWorld());
        if (county) {
            manager.createCounty(name, color);
        } else {
            manager.createDrawnState(name, color);
        }
        NetworkHandler.sendToPlayer(new StateMapResponse(manager.buildStateMap(player, GetStateMapRequest.RADIUS)), player);
    }
}
