package net.mca.network.s2c;

import net.mca.client.gui.StateMapScreen;
import net.mca.cobalt.network.Message;
import net.mca.politics.StateMapData;

import java.io.Serial;

/** The state map for the drawing screen. */
public class StateMapResponse implements Message {
    @Serial private static final long serialVersionUID = 1L;
    private final StateMapData data;

    public StateMapResponse(StateMapData data) {
        this.data = data;
    }

    @Override public void receive() {
        StateMapScreen.receive(data);
    }
}
