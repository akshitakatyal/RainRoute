package com.rainroute.node.cluster;

import com.rainroute.node.config.NodeSettings;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.TreeMap;

@Component
public class ShardRouter {

    // Each physical node gets many points on the ring so keys spread out evenly.
    private static final int VIRTUAL_NODES = 100;

    private final TreeMap<Long, String> ring = new TreeMap<>();
    private final NodeSettings settings;
    private final ClusterState clusterState;

    public ShardRouter(NodeSettings settings, ClusterState clusterState) {
        this.settings = settings;
        this.clusterState = clusterState;
        for (String node : settings.clusterNodes()) {
            for (int v = 0; v < VIRTUAL_NODES; v++) {
                ring.put(hash(node + "#" + v), node);
            }
        }
    }

    // Walk clockwise from the key's hash to find the first node on the ring, then
    // resolve through ClusterState in case that node is currently marked down —
    // this is what makes Phase 4 (leader election / failover) actually take effect.
    public String ownerOf(String key) {
        return clusterState.resolve(rawOwnerOf(key));
    }

    // The un-resolved ring lookup — who "should" own this key if everyone were healthy.
    private String rawOwnerOf(String key) {
        long h = hash(key);
        var entry = ring.ceilingEntry(h);
        if (entry == null) {
            entry = ring.firstEntry(); // wrap around
        }
        return entry.getValue();
    }

    public boolean isSelf(String owner) {
        return owner.equals(settings.selfAddress());
    }

    // The replica for a key is the next DISTINCT physical node clockwise from the owner.
    // We walk forward on the ring (wrapping around) until we hit a node that isn't the owner.
    // Returns null if the cluster only has one physical node (nothing to replicate to).
    public String replicaOf(String key) {
        long h = hash(key);
        String owner = ownerOf(key);

        var tailMap = ring.tailMap(h, false); // strictly after this key's hash
        for (String candidate : tailMap.values()) {
            if (!candidate.equals(owner)) return candidate;
        }
        // wrapped past the end of the ring — check from the beginning
        for (String candidate : ring.values()) {
            if (!candidate.equals(owner)) return candidate;
        }
        return null; // single-node cluster, no replica possible
    }

    private long hash(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            long h = 0;
            for (int i = 0; i < 8; i++) {
                h = (h << 8) | (digest[i] & 0xFF);
            }
            return h;
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
    }
}
