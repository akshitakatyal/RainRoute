package com.rainroute.node.query;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Default translator used when no ANTHROPIC_API_KEY is configured (see
// QueryConfig, which is what actually constructs this — NOT component
// scanning, so there's never a second competing QueryTranslator bean).
// Handles a handful of common phrasings with plain regex instead of an
// LLM call, so /query keeps working — with reduced flexibility — even
// with zero external dependencies or cost.
//
// Recognised shapes (case-insensitive):
//   "show/list/get everything" / "show all"        -> ALL
//   "... starting with X" / "... prefixed with X"   -> PREFIX on KEY
//   "... containing X" / "... with X" / "... = X"    -> CONTAINS on VALUE
//   anything else                                    -> CONTAINS on VALUE,
//                                                        using the last
//                                                        meaningful word as
//                                                        a best-effort guess
public class SimpleQueryTranslator implements QueryTranslator {

    private static final Pattern ALL_PATTERN =
            Pattern.compile("\\b(everything|all keys|all values|all entries)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern PREFIX_PATTERN =
            Pattern.compile("(?:starting with|prefixed with|prefix)\\s+\"?([\\w\\-]+)\"?", Pattern.CASE_INSENSITIVE);

    private static final Pattern CONTAINS_PATTERN =
            Pattern.compile("(?:containing|contains|with|is|=|equal to)\\s+\"?([\\w\\-]+)\"?\\s*$", Pattern.CASE_INSENSITIVE);

    @Override
    public QueryPlan translate(String question, Set<String> sampleKeys) {
        if (question == null || question.isBlank()) {
            return QueryPlan.all();
        }
        String q = question.trim();

        if (ALL_PATTERN.matcher(q).find()) {
            return QueryPlan.all();
        }

        Matcher prefixMatch = PREFIX_PATTERN.matcher(q);
        if (prefixMatch.find()) {
            return new QueryPlan(QueryPlan.Op.PREFIX, QueryPlan.Field.KEY, prefixMatch.group(1));
        }

        Matcher containsMatch = CONTAINS_PATTERN.matcher(q);
        if (containsMatch.find()) {
            return new QueryPlan(QueryPlan.Op.CONTAINS, QueryPlan.Field.VALUE, containsMatch.group(1));
        }

        // Fallback: use the last word-like token in the question as a
        // best-effort CONTAINS filter on the value. Not smart, but keeps
        // simple questions like "which regions are high-risk" working
        // without any external call.
        String[] words = q.replaceAll("[?.!]", "").split("\\s+");
        String lastWord = words.length > 0 ? words[words.length - 1] : "";
        if (lastWord.isBlank()) {
            return QueryPlan.all();
        }
        return new QueryPlan(QueryPlan.Op.CONTAINS, QueryPlan.Field.VALUE, lastWord);
    }
}
