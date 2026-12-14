package com.rainroute.node.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.util.Arrays;
import java.util.List;

@Configuration
public class ClusterConfig {

    @Bean
    public RestTemplate restTemplate() {
        return new RestTemplate();
    }

    @Bean
    public NodeSettings nodeSettings() {
        String selfId = System.getenv().getOrDefault("NODE_ID", "1");
        String selfAddress = System.getenv().getOrDefault("NODE_ADDRESS", "localhost:8080");
        String clusterNodesEnv = System.getenv().getOrDefault("CLUSTER_NODES", selfAddress);
        List<String> clusterNodes = Arrays.asList(clusterNodesEnv.split(","));
        String walPath = System.getenv().getOrDefault("WAL_PATH", "/data/wal-" + selfId + ".log");
        return new NodeSettings(selfId, selfAddress, clusterNodes, walPath);
    }
}
