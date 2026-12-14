package com.rainroute.node.query;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Phase 7 — unit tests for the no-LLM fallback translator (Phase 6). This is
// the translator that's actually active whenever ANTHROPIC_API_KEY isn't
// set, so it's worth covering directly rather than only through the real
// Anthropic-backed path, which needs a live API key and isn't exercised here.
class SimpleQueryTranslatorTest {

    private final SimpleQueryTranslator translator = new SimpleQueryTranslator();

    @Test
    void recognisesAskingForEverything() {
        QueryPlan plan = translator.translate("show me everything", Set.of());
        assertEquals(QueryPlan.Op.ALL, plan.op());
    }

    @Test
    void recognisesPrefixPhrasing() {
        QueryPlan plan = translator.translate("find keys starting with dehradun", Set.of());
        assertEquals(QueryPlan.Op.PREFIX, plan.op());
        assertEquals(QueryPlan.Field.KEY, plan.field());
        assertEquals("dehradun", plan.value());
    }

    @Test
    void recognisesContainingPhrasing() {
        QueryPlan plan = translator.translate("entries containing flood", Set.of());
        assertEquals(QueryPlan.Op.CONTAINS, plan.op());
        assertEquals(QueryPlan.Field.VALUE, plan.field());
        assertEquals("flood", plan.value());
    }

    @Test
    void fallsBackToLastWordAsAContainsFilter() {
        // No recognised keyword in this phrasing — the heuristic falls back
        // to treating the last meaningful word as a value filter, which is
        // exactly what the README's example question relies on.
        QueryPlan plan = translator.translate("which regions are high-risk", Set.of());
        assertEquals(QueryPlan.Op.CONTAINS, plan.op());
        assertEquals(QueryPlan.Field.VALUE, plan.field());
        assertEquals("high-risk", plan.value());
    }

    @Test
    void blankQuestionDefaultsToAll() {
        QueryPlan plan = translator.translate("   ", Set.of());
        assertEquals(QueryPlan.Op.ALL, plan.op());
    }
}
