package com.rainroute.node.query;

// A structured, executable plan produced by translating a natural-language
// question (see QueryTranslator). Deliberately tiny and closed — four ops,
// two fields — because the store only holds flat String->String pairs, so
// there's no schema to reason about beyond "key" and "value".
public record QueryPlan(Op op, Field field, String value) {

    public enum Op { EQUALS, CONTAINS, PREFIX, ALL }

    public enum Field { KEY, VALUE }

    public static QueryPlan all() {
        return new QueryPlan(Op.ALL, Field.VALUE, "");
    }
}
