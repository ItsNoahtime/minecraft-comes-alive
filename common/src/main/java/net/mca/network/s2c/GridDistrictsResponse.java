package net.mca.network.s2c;

import net.mca.cobalt.network.Message;
import net.mca.client.gui.BlueprintScreen;
import net.mca.politics.DistrictMapData;

import java.io.Serial;
import java.util.Map;
import java.util.Set;

/** Client response with the state's district map: district centres, lean, representatives and where they live. */
public class GridDistrictsResponse implements Message {
    @Serial private static final long serialVersionUID = 2L;
    private final int stateId;
    private final Map<String, Integer> districts;
    private final Set<String> flips;
    private final DistrictMapData map;
    public GridDistrictsResponse(int stateId, Map<String, Integer> districts, Set<String> flips, DistrictMapData map) {
        this.stateId = stateId; this.districts = districts; this.flips = flips; this.map = map;
    }
    @Override public void receive() { BlueprintScreen.receiveGridDistricts(stateId, districts, flips, map); }
}
