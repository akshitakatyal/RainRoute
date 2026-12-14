package com.rainroute.node.cluster;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Live cluster membership view. HeartbeatService writes to this; ShardRouter reads from it.
// Kept intentionally simple: a node is either "up" or "down", and a down node has at most
// one promoted stand-in. This is a simplified bully-style failover, not a full consensus
// protocol (no quorum, no split-brain protection) — a reasonable scope for a demo project,
// but worth naming as a limitation if asked about it.
@Component
public class ClusterState {

    private final Set<String> downNodes = ConcurrentHashMap.newKeySet();
    private final Map<String, String> promotedReplacement = new ConcurrentHashMap<>();

    public void markDown(String node, String promotedTo) {
        downNodes.add(node);
        if (promotedTo != null) {
            promotedReplacement.put(node, promotedTo);
        }
    }

    // Called when a node starts responding to heartbeats again. Note: this does NOT make
    // it reclaim ownership automatically (avoids flapping) — it just clears the "down" flag
    // so an operator/future logic can decide to hand ownership back deliberately.
    public void markUp(String node) {
        downNodes.remove(node);
        promotedReplacement.remove(node);
    }

    public boolean isDown(String node) {
        return downNodes.contains(node);
    }

    // Given the ring's "raw" owner for a key, return who should ACTUALLY handle it right now.
    public String resolve(String rawOwner) {
        if (!isDown(rawOwner)) return rawOwner;
        return promotedReplacement.getOrDefault(rawOwner, rawOwner);
    }

    public Set<String> downNodesSnapshot() {
        return Set.copyOf(downNodes);
    }

    public Map<String, String> promotionsSnapshot() {
        return Map.copyOf(promotedReplacement);
    }
}
