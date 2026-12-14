package com.rainroute.node.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.testcontainers.containers.ComposeContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

// Phase 7 — the integration test the README always said was "planned but
// not yet built": this spins up the REAL 3-node cluster as actual Docker
// containers (via the project's own docker-compose.yml, through
// Testcontainers), kills one node mid-test, and asserts against the live
// HTTP API — proving replication and failover end-to-end rather than only
// inside one JVM, unlike ConcurrencyStressTest and ShardRouterTest.
//
// HOW TO RUN:
//   Requires a working local Docker daemon. Not run as part of `mvn test`
//   by default in CI-less setups since it needs Docker; run explicitly with:
//     mvn test -Dtest=RainRouteClusterIT
//   or through your IDE. Expect ~30-60s: image build + cluster startup +
//   heartbeat-cycle waits.
//
// This could NOT be executed inside the sandboxed environment this file was
// authored in (no Docker daemon, no Maven Central access there) — treat it
// as reviewed-by-hand, not proven-by-CI, until it's actually run once
// locally.
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RainRouteClusterIT {

    private static ComposeContainer environment;
    private static final HttpClient http = HttpClient.newHttpClient();
    private static final ObjectMapper mapper = new ObjectMapper();

    private static String node1Url;
    private static String node2Url;
    private static String node3Url;

    @BeforeAll
    static void startCluster() {
        environment = new ComposeContainer(new File("docker-compose.yml"))
                .withExposedService("node1", 8080, Wait.forHttp("/actuator/health").forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(3)))
                .withExposedService("node2", 8080, Wait.forHttp("/actuator/health").forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(3)))
                .withExposedService("node3", 8080, Wait.forHttp("/actuator/health").forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(3)));
        environment.start();

        node1Url = "http://" + environment.getServiceHost("node1", 8080) + ":"
                + environment.getServicePort("node1", 8080);
        node2Url = "http://" + environment.getServiceHost("node2", 8080) + ":"
                + environment.getServicePort("node2", 8080);
        node3Url = "http://" + environment.getServiceHost("node3", 8080) + ":"
                + environment.getServicePort("node3", 8080);
    }

    @AfterAll
    static void stopCluster() {
        if (environment != null) {
            environment.stop();
        }
    }

    @Test
    @Order(1)
    void writeThroughOneNodeIsReadableFromAnother() throws Exception {
        put(node1Url, "chamba", "high-risk");

        JsonNode read = get(node3Url, "chamba");
        assertEquals("high-risk", read.path("value").asText(),
                "A write sent to node1 should be readable via node3, regardless of which node actually owns the key");
    }

    @Test
    @Order(2)
    void keyIsReplicatedToExactlyTwoOfTheThreeNodes() throws Exception {
        put(node1Url, "nainital", "safe");

        int copies = 0;
        for (String nodeUrl : new String[]{node1Url, node2Url, node3Url}) {
            JsonNode snapshot = getJson(nodeUrl + "/debug/snapshot");
            if (snapshot.has("nainital")) copies++;
        }
        assertEquals(2, copies,
                "Each key should exist on exactly two physical nodes: the owner and its one replica");
    }

    @Test
    @Order(3)
    void clusterSurvivesANodeBeingKilled() throws Exception {
        put(node1Url, "rishikesh", "monitor");

        // Kill node1's container outright to simulate a hard crash.
        // NOTE: the getContainerByServiceName() suffix format ("node1-1" vs
        // "node1_1") depends on the Testcontainers / Docker Compose version
        // in use — if this line can't find the container when you actually
        // run this locally, try "node1_1" instead.
        var node1Container = environment.getContainerByServiceName("node1-1")
                .orElseThrow(() -> new AssertionError("Could not find node1 container"));
        node1Container.getDockerClient()
                .killContainerCmd(node1Container.getContainerId())
                .exec();

        // Give the heartbeat mechanism time to notice (3 missed pings at
        // 3s each) and promote a replacement — see HeartbeatService.
        Thread.sleep(12_000);

        // A fresh write for a brand-new key should still succeed, served by
        // whichever surviving node was promoted to take over.
        JsonNode written = post(node2Url + "/store/new-after-failure",
                "{\"value\":\"still-works\"}");
        assertEquals("still-works", written.path("value").asText(),
                "The cluster should keep accepting writes after one node is killed");

        JsonNode clusterState = getJson(node2Url + "/debug/cluster-state");
        assertTrue(clusterState.path("downNodes").toString().contains("node1"),
                "node2's cluster-state view should show node1 as down after the kill");
    }

    // ---- tiny HTTP helpers to keep the test bodies focused on behaviour ----

    private static void put(String baseUrl, String key, String value) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/store/" + key))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"value\":\"" + value + "\"}"))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), "PUT " + key + " failed: " + response.body());
    }

    private static JsonNode post(String url, String jsonBody) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), "POST " + url + " failed: " + response.body());
        return mapper.readTree(response.body());
    }

    private static JsonNode get(String baseUrl, String key) throws Exception {
        return getJson(baseUrl + "/store/" + key);
    }

    private static JsonNode getJson(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create(url)).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), "GET " + url + " failed: " + response.body());
        return mapper.readTree(response.body());
    }
}
