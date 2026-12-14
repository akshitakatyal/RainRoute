package com.rainroute.node.cluster;

import com.rainroute.node.config.NodeSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

// Phase 7 — unit tests for Phase 2 (sharding) and Phase 4 (failover) logic,
// isolated from Spring and from the network entirely. Constructs ShardRouter
// and ClusterState directly, the same pattern ConcurrencyStressTest uses for
// KeyValueStore.
class ShardRouterTest {

    private static final List<String> NODES = List.of("node1:8080", "node2:8080", "node3:8080");

    private ClusterState clusterState;
    private ShardRouter router;

    @BeforeEach
    void setUp() {
        clusterState = new ClusterState();
        NodeSettings settings = new NodeSettings("test", "node1:8080", NODES, "/tmp/unused.log");
        router = new ShardRouter(settings, clusterState);
    }

    @Test
    void ownerOfIsDeterministic() {
        String first = router.ownerOf("chamba");
        for (int i = 0; i < 50; i++) {
            assertEquals(first, router.ownerOf("chamba"),
                    "The same key must always resolve to the same owner when the cluster is unchanged");
        }
    }

    @Test
    void ownerOfAlwaysReturnsARealClusterNode() {
        for (String key : List.of("chamba", "mussoorie", "nainital", "rishikesh", "almora")) {
            assertTrue(NODES.contains(router.ownerOf(key)),
                    "Owner of '" + key + "' must be one of the configured cluster nodes");
        }
    }

    @Test
    void replicaIsNeverTheSameNodeAsTheOwner() {
        for (String key : List.of("chamba", "mussoorie", "nainital", "rishikesh", "almora", "pauri")) {
            String owner = router.ownerOf(key);
            String replica = router.replicaOf(key);
            assertNotNull(replica, "A 3-node cluster should always be able to find a replica");
            assertNotEquals(owner, replica,
                    "Replica for '" + key + "' must be a different physical node than the owner");
        }
    }

    @Test
    void virtualNodesSpreadKeysReasonablyEvenlyAcrossAllThreeNodes() {
        // Not a precise reproduction of the README's ~33% variance-reduction
        // benchmark (that compared virtual vs. non-virtual nodes specifically),
        // just a sanity check that with 100 virtual nodes per physical node,
        // a large random sample of keys doesn't pile up heavily onto one node.
        Map<String, Integer> counts = new HashMap<>();
        int totalKeys = 3000;
        for (int i = 0; i < totalKeys; i++) {
            String owner = router.ownerOf("random-key-" + i);
            counts.merge(owner, 1, Integer::sum);
        }

        assertEquals(3, counts.size(), "All three nodes should have received at least some keys");
        for (String node : NODES) {
            int share = counts.getOrDefault(node, 0);
            double fraction = share / (double) totalKeys;
            assertTrue(fraction > 0.15 && fraction < 0.55,
                    node + " got an unreasonably uneven share of keys: " + share + "/" + totalKeys);
        }
    }

    @Test
    void singleNodeClusterHasNoReplica() {
        NodeSettings singleNodeSettings = new NodeSettings(
                "solo", "node1:8080", List.of("node1:8080"), "/tmp/unused.log");
        ShardRouter singleNodeRouter = new ShardRouter(singleNodeSettings, new ClusterState());

        assertNull(singleNodeRouter.replicaOf("chamba"),
                "A single-node cluster has nowhere to put a replica");
    }

    @Test
    void ownerOfResolvesThroughClusterStateWhenRawOwnerIsMarkedDown() {
        // Find a key whose raw ring owner is node1, then mark node1 down and
        // promote node3 in its place — ownerOf() should then return node3,
        // proving ShardRouter actually consults ClusterState (Phase 4 wiring),
        // not just the static ring.
        String targetKey = null;
        for (int i = 0; i < 1000; i++) {
            String candidate = "probe-" + i;
            if (router.ownerOf(candidate).equals("node1:8080")) {
                targetKey = candidate;
                break;
            }
        }
        assertNotNull(targetKey, "Expected at least one probe key to hash to node1 in 1000 tries");

        clusterState.markDown("node1:8080", "node3:8080");

        assertEquals("node3:8080", router.ownerOf(targetKey),
                "Once node1 is marked down and node3 promoted, ownerOf must return node3");

        clusterState.markUp("node1:8080");
        assertEquals("node1:8080", router.ownerOf(targetKey),
                "Once node1 is marked back up, ownerOf should return to the raw ring answer");
    }
}
