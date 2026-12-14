package com.rainroute.node.controller;

import com.rainroute.node.cluster.ClusterState;
import com.rainroute.node.cluster.ShardRouter;
import com.rainroute.node.store.KeyValueStore;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.util.Map;

@RestController
public class StoreController {

    private final KeyValueStore store;
    private final ShardRouter router;
    private final RestTemplate restTemplate;
    private final ClusterState clusterState;

    public StoreController(KeyValueStore store, ShardRouter router, RestTemplate restTemplate, ClusterState clusterState) {
        this.store = store;
        this.router = router;
        this.restTemplate = restTemplate;
        this.clusterState = clusterState;
    }

    // ---- Public entry points: hit ANY node, it forwards to the correct owner if needed ----

    @PutMapping("/store/{key}")
    public ResponseEntity<?> set(@PathVariable String key, @RequestBody Map<String, String> body) throws IOException {
        String owner = router.ownerOf(key);
        if (router.isSelf(owner)) {
            store.set(key, body.get("value"));
            pushWriteToReplica(key, body);
            return ResponseEntity.ok(Map.of("key", key, "value", body.get("value"), "servedBy", owner));
        }
        return restTemplate.exchange(
                "http://" + owner + "/internal/store/" + key,
                HttpMethod.PUT,
                new HttpEntity<>(body),
                Map.class);
    }

    // Best-effort replication: the owner pushes the write to its replica node.
    // If the replica is down, the write still succeeds on the owner — we just log it.
    // (This is "eventual" replication, not synchronous-ack-before-reply — a deliberate
    // simplification; see README for how to make it synchronous like the original plan.)
    private void pushWriteToReplica(String key, Map<String, String> body) {
        String replica = router.replicaOf(key);
        if (replica == null) return; // single-node cluster, nothing to replicate to
        try {
            restTemplate.exchange(
                    "http://" + replica + "/internal/replicate/" + key,
                    HttpMethod.PUT,
                    new HttpEntity<>(body),
                    Map.class);
        } catch (Exception e) {
            System.err.println("Replication to " + replica + " failed for key " + key + ": " + e.getMessage());
        }
    }

    @GetMapping("/store/{key}")
    public ResponseEntity<?> get(@PathVariable String key) {
        String owner = router.ownerOf(key);
        if (router.isSelf(owner)) {
            String value = store.get(key);
            if (value == null) return ResponseEntity.notFound().build();
            return ResponseEntity.ok(Map.of("key", key, "value", value, "servedBy", owner));
        }
        try {
            return restTemplate.getForEntity("http://" + owner + "/internal/store/" + key, Map.class);
        } catch (Exception primaryFailed) {
            // Owner is unreachable — fall back to the replica so a single dead node
            // doesn't take reads offline. This is the payoff of Phase 3.
            String replica = router.replicaOf(key);
            if (replica == null) throw primaryFailed;
            return restTemplate.getForEntity("http://" + replica + "/internal/store/" + key, Map.class);
        }
    }

    @DeleteMapping("/store/{key}")
    public ResponseEntity<?> delete(@PathVariable String key) throws IOException {
        String owner = router.ownerOf(key);
        if (router.isSelf(owner)) {
            store.delete(key);
            pushDeleteToReplica(key);
            return ResponseEntity.ok(Map.of("key", key, "deleted", true, "servedBy", owner));
        }
        restTemplate.delete("http://" + owner + "/internal/store/" + key);
        return ResponseEntity.ok(Map.of("key", key, "deleted", true, "servedBy", owner));
    }

    private void pushDeleteToReplica(String key) {
        String replica = router.replicaOf(key);
        if (replica == null) return;
        try {
            restTemplate.delete("http://" + replica + "/internal/replicate/" + key);
        } catch (Exception e) {
            System.err.println("Replicated delete to " + replica + " failed for key " + key + ": " + e.getMessage());
        }
    }

    // ---- Internal endpoints: always operate on THIS node's local data, no re-routing.
    // Other nodes call these when they've already determined this node is the owner. ----

    @PutMapping("/internal/store/{key}")
    public ResponseEntity<?> internalSet(@PathVariable String key, @RequestBody Map<String, String> body) throws IOException {
        store.set(key, body.get("value"));
        return ResponseEntity.ok(Map.of("key", key, "value", body.get("value")));
    }

    @GetMapping("/internal/store/{key}")
    public ResponseEntity<?> internalGet(@PathVariable String key) {
        String value = store.get(key);
        if (value == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("key", key, "value", value));
    }

    @DeleteMapping("/internal/store/{key}")
    public ResponseEntity<?> internalDelete(@PathVariable String key) throws IOException {
        store.delete(key);
        return ResponseEntity.ok(Map.of("key", key, "deleted", true));
    }

    // ---- Replica endpoints — called by an OWNER node pushing a copy of a write.
    // These just apply locally. They never forward or re-replicate (that would
    // create ping-pong loops between owner and replica). ----

    @PutMapping("/internal/replicate/{key}")
    public ResponseEntity<?> replicateSet(@PathVariable String key, @RequestBody Map<String, String> body) throws IOException {
        store.set(key, body.get("value"));
        return ResponseEntity.ok(Map.of("key", key, "value", body.get("value"), "role", "replica"));
    }

    @DeleteMapping("/internal/replicate/{key}")
    public ResponseEntity<?> replicateDelete(@PathVariable String key) throws IOException {
        store.delete(key);
        return ResponseEntity.ok(Map.of("key", key, "deleted", true, "role", "replica"));
    }

    // Handy for demos / debugging: dump everything this node currently holds.
    @GetMapping("/debug/snapshot")
    public Map<String, String> snapshot() {
        return store.snapshot();
    }

    // Shows this node's live view of the cluster: who's marked down, and who's
    // been promoted to take over their keys. Great for demoing Phase 4 — stop a
    // container, watch this change on the surviving nodes within ~9 seconds.
    @GetMapping("/debug/cluster-state")
    public Map<String, Object> clusterState() {
        return Map.of(
                "downNodes", this.clusterState.downNodesSnapshot(),
                "promotions", this.clusterState.promotionsSnapshot()
        );
    }
}
