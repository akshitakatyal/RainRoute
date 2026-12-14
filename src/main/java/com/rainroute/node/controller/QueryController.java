package com.rainroute.node.controller;

import com.rainroute.node.query.ClusterQueryService;
import com.rainroute.node.query.QueryResult;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

// Phase 6 — Natural-Language Query Layer.
// Any node can answer a query: it gathers a cluster-wide snapshot itself
// (see ClusterQueryService) rather than routing to a single owner, since a
// query has no single target key ahead of time.
@RestController
public class QueryController {

    private final ClusterQueryService queryService;

    public QueryController(ClusterQueryService queryService) {
        this.queryService = queryService;
    }

    // Example:
    //   curl -X POST localhost:8081/query \
    //        -H "Content-Type: application/json" \
    //        -d '{"question":"which regions are high-risk"}'
    @PostMapping("/query")
    public ResponseEntity<?> query(@RequestBody Map<String, String> body) {
        String question = body == null ? null : body.get("question");
        if (question == null || question.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "\"question\" is required"));
        }
        QueryResult result = queryService.run(question);
        return ResponseEntity.ok(result);
    }
}
