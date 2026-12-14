package com.rainroute.node.query;

import com.rainroute.node.config.NodeSettings;
import com.rainroute.node.store.KeyValueStore;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

// Backs POST /query. Two steps:
//   1. Gather a merged view of the data across the whole cluster (this
//      node's own snapshot, plus every reachable peer's /debug/snapshot —
//      an unreachable peer is skipped rather than failing the request,
//      the same "keep answering with what's available" philosophy as the
//      rest of the store).
//   2. Ask the configured QueryTranslator to turn the question into a
//      QueryPlan, then apply that plan as a simple filter over the merged
//      data.
//
// Note this queries EVERY node's local data directly rather than routing
// through ShardRouter — unlike /store/{key}, a query doesn't know its
// target key(s) in advance, so there's no single owner to ask.
@Component
public class ClusterQueryService {

    private final KeyValueStore store;
    private final NodeSettings settings;
    private final RestTemplate restTemplate;
    private final QueryTranslator translator;

    public ClusterQueryService(KeyValueStore store, NodeSettings settings,
                                RestTemplate restTemplate, QueryTranslator translator) {
        this.store = store;
        this.settings = settings;
        this.restTemplate = restTemplate;
        this.translator = translator;
    }

    public QueryResult run(String question) {
        Map<String, String> merged = gatherClusterSnapshot();
        QueryPlan plan = translator.translate(question, merged.keySet());
        Map<String, String> matches = applyPlan(plan, merged);
        return new QueryResult(question, plan, matches);
    }

    private Map<String, String> gatherClusterSnapshot() {
        Map<String, String> merged = new LinkedHashMap<>(store.snapshot());
        for (String peer : settings.clusterNodes()) {
            if (peer.equals(settings.selfAddress())) continue;
            try {
                @SuppressWarnings("unchecked")
                Map<String, String> peerSnapshot =
                        restTemplate.getForObject("http://" + peer + "/debug/snapshot", Map.class);
                if (peerSnapshot != null) {
                    // putIfAbsent: prefer whichever copy we saw first rather than
                    // caring which node is "more authoritative" — for a read-only
                    // query this is a reasonable simplification given the store's
                    // eventual-consistency replication model (see Phase 3).
                    peerSnapshot.forEach(merged::putIfAbsent);
                }
            } catch (Exception e) {
                System.err.println("[query] Skipping unreachable peer " + peer
                        + " while gathering cluster snapshot: " + e.getMessage());
            }
        }
        return merged;
    }

    private Map<String, String> applyPlan(QueryPlan plan, Map<String, String> data) {
        return data.entrySet().stream()
                .filter(e -> matches(plan, e.getKey(), e.getValue()))
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (a, b) -> a,
                        LinkedHashMap::new));
    }

    private boolean matches(QueryPlan plan, String key, String value) {
        String target = plan.field() == QueryPlan.Field.KEY ? key : value;
        return switch (plan.op()) {
            case ALL -> true;
            case EQUALS -> target.equalsIgnoreCase(plan.value());
            case CONTAINS -> target.toLowerCase().contains(plan.value().toLowerCase());
            case PREFIX -> target.toLowerCase().startsWith(plan.value().toLowerCase());
        };
    }
}
