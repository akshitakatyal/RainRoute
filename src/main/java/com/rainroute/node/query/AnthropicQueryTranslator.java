package com.rainroute.node.query;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;

// Real LLM-backed translator. Only constructed by QueryConfig when
// ANTHROPIC_API_KEY is set in the environment — otherwise the app never
// touches the network for this feature at all (see SimpleQueryTranslator).
//
// Not a Spring @Component on purpose: QueryConfig decides at startup which
// single implementation to register as the QueryTranslator bean, so there's
// never ambiguity about which one is active.
public class AnthropicQueryTranslator implements QueryTranslator {

    private static final String API_URL = "https://api.anthropic.com/v1/messages";
    private static final String ANTHROPIC_VERSION = "2023-06-01";

    private static final String SYSTEM_PROMPT = """
            You translate a natural-language question about a simple key-value \
            store into a JSON query plan. The store only has flat string keys \
            and string values - there is no other schema.

            Respond with ONLY a single JSON object, no prose, no markdown fences, \
            matching exactly this shape:
              {"op": "EQUALS" | "CONTAINS" | "PREFIX" | "ALL",
               "field": "KEY" | "VALUE",
               "value": "..."}

            Guidance:
            - Use ALL when the question asks for everything, with field "VALUE" \
              and value "" (value is ignored for ALL).
            - Use PREFIX + field "KEY" when the question is about keys starting \
              with something (e.g. a region-name prefix).
            - Use CONTAINS + field "VALUE" for most "which entries are X" style \
              questions (this is the most common case).
            - Use EQUALS when the question clearly wants an exact match, not a \
              substring match.
            """;

    private final String apiKey;
    private final String model;
    private final HttpClient httpClient;
    private final ObjectMapper mapper = new ObjectMapper();
    private final QueryTranslator fallback = new SimpleQueryTranslator();

    public AnthropicQueryTranslator(String apiKey, String model) {
        this.apiKey = apiKey;
        this.model = model;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    @Override
    public QueryPlan translate(String naturalLanguageQuestion, Set<String> sampleKeys) {
        try {
            String userContent = "Question: " + naturalLanguageQuestion
                    + "\nExample existing keys (may be empty or unrepresentative): "
                    + String.join(", ", sampleKeys.stream().limit(15).toList());

            ObjectNode requestBody = mapper.createObjectNode();
            requestBody.put("model", model);
            requestBody.put("max_tokens", 200);
            requestBody.put("system", SYSTEM_PROMPT);
            var messages = mapper.createArrayNode();
            var userMessage = mapper.createObjectNode();
            userMessage.put("role", "user");
            userMessage.put("content", userContent);
            messages.add(userMessage);
            requestBody.set("messages", messages);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(API_URL))
                    .timeout(Duration.ofSeconds(15))
                    .header("content-type", "application/json")
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", ANTHROPIC_VERSION)
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(requestBody)))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                System.err.println("[query] Anthropic API returned " + response.statusCode()
                        + " — falling back to heuristic translator. Body: " + response.body());
                return fallback.translate(naturalLanguageQuestion, sampleKeys);
            }

            JsonNode root = mapper.readTree(response.body());
            String text = root.path("content").path(0).path("text").asText("");
            String jsonText = stripCodeFences(text).trim();

            JsonNode plan = mapper.readTree(jsonText);
            QueryPlan.Op op = QueryPlan.Op.valueOf(plan.path("op").asText("CONTAINS").toUpperCase());
            QueryPlan.Field field = QueryPlan.Field.valueOf(plan.path("field").asText("VALUE").toUpperCase());
            String value = plan.path("value").asText("");

            return new QueryPlan(op, field, value);
        } catch (Exception e) {
            // Network hiccup, bad JSON, unexpected model output, etc. Never
            // fail the request just because the LLM call had a bad day —
            // degrade to the heuristic translator instead.
            System.err.println("[query] Anthropic translation failed (" + e.getMessage()
                    + ") — falling back to heuristic translator.");
            return fallback.translate(naturalLanguageQuestion, sampleKeys);
        }
    }

    private String stripCodeFences(String text) {
        String t = text.trim();
        if (t.startsWith("```")) {
            t = t.replaceFirst("^```[a-zA-Z]*\\s*", "");
            t = t.replaceFirst("```\\s*$", "");
        }
        return t;
    }
}
