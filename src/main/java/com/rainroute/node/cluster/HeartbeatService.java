package com.rainroute.node.cluster;

import com.rainroute.node.config.NodeSettings;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class HeartbeatService {

    // How many consecutive missed pings before we consider a node actually down.
    // Avoids flapping on a single slow/dropped request.
    private static final int MISS_THRESHOLD = 3;

    private final NodeSettings settings;
    private final RestTemplate restTemplate;
    private final ClusterState clusterState;
    private final ConcurrentHashMap<String, Integer> missedCounts = new ConcurrentHashMap<>();

    public HeartbeatService(NodeSettings settings, RestTemplate restTemplate, ClusterState clusterState) {
        this.settings = settings;
        this.restTemplate = restTemplate;
        this.clusterState = clusterState;
    }

    @Scheduled(fixedRate = 3000)
    public void pingPeers() {
        for (String peer : settings.clusterNodes()) {
            if (peer.equals(settings.selfAddress())) continue; // don't ping self

            boolean healthy = isHealthy(peer);
            if (healthy) {
                missedCounts.put(peer, 0);
                if (clusterState.isDown(peer)) {
                    clusterState.markUp(peer);
                    System.out.println("[heartbeat] " + peer + " is back up.");
                }
            } else {
                int misses = missedCounts.merge(peer, 1, Integer::sum);
                if (misses >= MISS_THRESHOLD && !clusterState.isDown(peer)) {
                    String promoted = pickReplacement(peer);
                    clusterState.markDown(peer, promoted);
                    System.out.println("[heartbeat] " + peer + " marked DOWN after " + misses
                            + " missed checks. Promoting " + promoted + " in its place.");
                }
            }
        }
    }

    private boolean isHealthy(String peer) {
        try {
            var response = restTemplate.getForEntity("http://" + peer + "/actuator/health", String.class);
            return response.getStatusCode() == HttpStatus.OK;
        } catch (Exception e) {
            return false;
        }
    }

    // Simplified bully algorithm: among the OTHER currently-alive nodes, pick the one
    // with the lexicographically highest address as the new owner for the failed node's keys.
    private String pickReplacement(String failedNode) {
        List<String> candidates = settings.clusterNodes().stream()
                .filter(n -> !n.equals(failedNode))
                .filter(n -> !clusterState.isDown(n))
                .sorted(Comparator.reverseOrder())
                .toList();
        return candidates.isEmpty() ? null : candidates.get(0);
    }
}
