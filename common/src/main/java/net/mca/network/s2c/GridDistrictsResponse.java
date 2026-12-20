package net.mca.network.s2c;

import net.mca.cobalt.network.Message;
import net.mca.client.gui.BlueprintScreen;

import java.io.Serial;
import java.util.Map;
import java.util.Set;

/** Client response containing all persisted grid cells and election flip outlines. */
public class GridDistrictsResponse implements Message {
    @Serial private static final long serialVersionUID = 1L;
    private final int stateId;
    private final Map<String, Integer> districts;
    private final Set<String> flips;
    public GridDistrictsResponse(int stateId, Map<String, Integer> districts, Set<String> flips) {
        this.stateId = stateId; this.districts = districts; this.flips = flips;
    }
    @Override public void receive() { BlueprintScreen.receiveGridDistricts(stateId, districts, flips); }
}
