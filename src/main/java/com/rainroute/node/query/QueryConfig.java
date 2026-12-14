package com.rainroute.node.query;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// Chooses the QueryTranslator implementation once at startup based on
// environment configuration, so exactly one bean of this type ever exists
// (neither implementation class is itself a @Component — this is the only
// place either gets constructed).
//
//   ANTHROPIC_API_KEY set   -> AnthropicQueryTranslator (real LLM call)
//   ANTHROPIC_API_KEY unset -> SimpleQueryTranslator (regex heuristic, no network)
//
// This is what lets /query work immediately after `docker compose up` with
// zero configuration, and get smarter the moment a real key is supplied —
// without touching any other code.
@Configuration
public class QueryConfig {

    @Bean
    public QueryTranslator queryTranslator() {
        String apiKey = System.getenv("ANTHROPIC_API_KEY");
        if (apiKey != null && !apiKey.isBlank()) {
            String model = System.getenv().getOrDefault("ANTHROPIC_MODEL", "claude-3-5-haiku-20241022");
            System.out.println("[query] ANTHROPIC_API_KEY found — using AnthropicQueryTranslator (model="
                    + model + ").");
            return new AnthropicQueryTranslator(apiKey, model);
        }
        System.out.println("[query] No ANTHROPIC_API_KEY configured — using SimpleQueryTranslator (heuristic, no LLM).");
        return new SimpleQueryTranslator();
    }
}
