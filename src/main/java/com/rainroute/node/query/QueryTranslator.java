package com.rainroute.node.query;

import java.util.Set;

// Turns a plain-English question into a QueryPlan the store can execute.
// Kept as an interface on purpose: QueryConfig picks AnthropicQueryTranslator
// when an API key is configured, and falls back to SimpleQueryTranslator
// (no network call at all) otherwise — so the endpoint still works out of
// the box, and tests never need a real API key.
public interface QueryTranslator {

    // sampleKeys gives the translator a little context about what keys
    // actually exist right now (helpful for an LLM prompt; ignored by the
    // heuristic fallback). Never mutated.
    QueryPlan translate(String naturalLanguageQuestion, Set<String> sampleKeys);
}
