package net.mca.network.c2s;

import net.mca.cobalt.network.Message;
import net.mca.politics.PoliticsManager;
import net.mca.politics.StateMapData;
import net.minecraft.server.network.ServerPlayerEntity;

import java.io.Serial;

/** A brush stroke on the state map: paint chunks into a state, or erase them. */
public class PaintStateChunksMessage implements Message {
    @Serial private static final long serialVersionUID = 1L;
    private static final int MAX_CHUNKS = 1024;
    private final int stateId;
    private final long[] chunks;
    private final boolean erase;
    private final boolean county;

    public PaintStateChunksMessage(int stateId, long[] chunks, boolean erase, boolean county) {
        this.stateId = stateId;
        this.chunks = chunks;
        this.erase = erase;
        this.county = county;
    }

    @Override public void receive(ServerPlayerEntity player) {
        if (chunks == null || chunks.length == 0 || chunks.length > MAX_CHUNKS) return;
        int px = player.getChunkPos().x;
        int pz = player.getChunkPos().z;
        // only chunks around the player may be touched
        int limit = GetStateMapRequest.RADIUS + 8;
        for (long chunk : chunks) {
            if (Math.abs(StateMapData.chunkX(chunk) - px) > limit || Math.abs(StateMapData.chunkZ(chunk) - pz) > limit) return;
        }
        PoliticsManager manager = PoliticsManager.get(player.getServerWorld());
        if (county) {
            manager.paintCountyChunks(stateId, chunks, erase);
        } else {
            manager.paintChunks(stateId, chunks, erase);
        }
    }
}
