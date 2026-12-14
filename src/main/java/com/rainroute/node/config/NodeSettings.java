package com.rainroute.node.config;

import java.util.List;

// Immutable snapshot of this node's identity + who else is in the cluster.
// Populated once at startup from environment variables (see ClusterConfig).
public record NodeSettings(
        String nodeId,
        String selfAddress,        // e.g. "node1:8080" — how OTHER nodes reach this one
        List<String> clusterNodes, // e.g. ["node1:8080","node2:8080","node3:8080"]
        String walPath             // e.g. "/data/wal.log"
) {}
