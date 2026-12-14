package com.rainroute.node.query;

import java.util.Map;

// Full response for POST /query: the original question, the structured
// plan it was translated into (transparency — lets a caller see exactly
// what filter actually ran, not just trust a black box), and the matches.
public record QueryResult(String question, QueryPlan plan, Map<String, String> matches) {}
