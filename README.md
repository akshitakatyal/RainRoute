# RainRoute — Distributed, Fault-Tolerant, AI-Powered Key-Value Store

[![Java 17](https://img.shields.io/badge/Java-17-orange?logo=openjdk&logoColor=white)](https://adoptium.net/)
[![Spring Boot 3.3.0](https://img.shields.io/badge/Spring%20Boot-3.3.0-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Maven](https://img.shields.io/badge/Maven-3.9+-C71A36?logo=apachemaven&logoColor=white)](https://maven.apache.org/)
[![Docker Compose](https://img.shields.io/badge/Docker%20Compose-3--Node%20Cluster-2496ED?logo=docker&logoColor=white)](https://docs.docker.com/compose/)
[![JUnit 5](https://img.shields.io/badge/Tested%20With-JUnit%205%20%26%20Testcontainers-25A162?logo=junit5&logoColor=white)](https://junit.org/junit5/)
[![Anthropic Claude](https://img.shields.io/badge/AI%20Query-Anthropic%20Claude%20%2B%20Heuristic%20Fallback-191919)](https://www.anthropic.com/)

**RainRoute** is a distributed, fault-tolerant, AI-powered key-value storage system built from scratch in **Java 17** and **Spring Boot 3.3.0**. Designed around a 3-node cluster topology, any node can act as a client entry point: requests are routed via consistent hashing (`ShardRouter`), persisted to disk with a Write-Ahead Log (`WriteAheadLog`), replicated across distinct physical nodes, protected by heartbeat-based failure detection and automatic failover (`HeartbeatService` + `ClusterState`), and queried in plain English through an LLM-backed natural-language query layer (`AnthropicQueryTranslator` with automatic fallback to `SimpleQueryTranslator`).

---

## Table of Contents

1. [Problem Statement](#1-problem-statement)
2. [Why RainRoute Was Developed](#2-why-rainroute-was-developed)
3. [Key Features](#3-key-features)
4. [Technology Stack](#4-technology-stack)
5. [System Architecture](#5-system-architecture)
6. [Architecture Diagram](#6-architecture-diagram)
7. [Distributed Nodes Explained](#7-distributed-nodes-explained)
8. [Consistent Hashing & Sharding](#8-consistent-hashing--sharding)
9. [Replication Strategy](#9-replication-strategy)
10. [Leader Election & Failure Detection](#10-leader-election--failure-detection)
11. [Write-Ahead Logging & Persistence](#11-write-ahead-logging--persistence)
12. [Concurrency Handling](#12-concurrency-handling)
13. [AI Query Architecture](#13-ai-query-architecture)
14. [API Documentation](#14-api-documentation)
15. [Project Directory Structure](#15-project-directory-structure)
16. [Prerequisites](#16-prerequisites)
17. [Installation Instructions](#17-installation-instructions)
18. [Running the Project Locally](#18-running-the-project-locally)
19. [Running the 3-Node Cluster with Docker Compose](#19-running-the-3-node-cluster-with-docker-compose)
20. [Testing Instructions](#20-testing-instructions)
21. [Anthropic API Configuration](#21-anthropic-api-configuration)
22. [Example `curl` Commands](#22-example-curl-commands)
23. [Failure Simulation & Recovery Demonstration](#23-failure-simulation--recovery-demonstration)
24. [Known Limitations & Future Improvements](#24-known-limitations--future-improvements)

---

## 1. Problem Statement

Modern edge, telemetry, and regional monitoring workloads (such as tracking rainfall/flood risk across distributed hill-station regions) require a storage layer that:

- Remains **available** when individual nodes crash or become unreachable.
- **Scales horizontally** across nodes without requiring clients to track shard ownership manually.
- **Survives restarts** without losing acknowledged writes held in memory.
- Supports **human-friendly querying** across distributed shards without requiring operators to know which node holds which key.

---

## 2. Why RainRoute Was Developed

RainRoute was engineered as a clean, transparent, end-to-end distributed systems implementation without hiding core primitives behind third-party coordination frameworks (such as ZooKeeper, etcd, or Redis Cluster). Every foundational mechanism—consistent hash ring placement, virtual nodes, request forwarding, replica propagation, heartbeat failure detection, bully-style replacement promotion, WAL crash recovery, thread-safe concurrency, and LLM-assisted query planning—is implemented directly in readable Java code with explicit design trade-offs documented in [`PHASES.md`](PHASES.md).

---

## 3. Key Features

- **Any-Node Entry Point & Request Forwarding**: Clients can send `PUT`, `GET`, or `DELETE` requests to any node (`node1`, `node2`, or `node3`); non-owning nodes route internally to `/internal/store/{key}`.
- **Consistent Hashing with Virtual Nodes**: `ShardRouter` maps keys onto a 64-bit MD5 ring (`TreeMap<Long, String>`) with `100` virtual nodes per physical node for balanced key distribution.
- **Eventual Replica Propagation & Read Fallback**: Owners push writes/deletes to the next distinct clockwise physical node (`/internal/replicate/{key}`); `GET /store/{key}` falls back to the replica if the owner fails.
- **Heartbeat Monitoring & Automatic Failover**: `HeartbeatService` polls `/actuator/health` on all peers every `3` seconds; after `3` consecutive misses, `ClusterState` marks the node down and promotes the lexicographically highest alive node to serve all of its keys.
- **Write-Ahead Log (WAL) Persistence**: `WriteAheadLog` flushes every `SET` and `DEL` operation to disk before updating the in-memory `ConcurrentHashMap`, replaying the log on startup via `@PostConstruct`.
- **Thread-Safe Storage & Atomic Counters**: Synchronized write paths and `KeyValueStore.increment(key)` prevent lost updates under multi-threaded contention.
- **AI Natural-Language Query Layer**: `POST /query` aggregates a cluster-wide snapshot and translates plain-English questions into a structured `QueryPlan` (`EQUALS`, `CONTAINS`, `PREFIX`, `ALL` over `KEY` or `VALUE`) using the Anthropic Messages API—with an automatic zero-dependency `SimpleQueryTranslator` regex fallback.
- **Dockerized 3-Node Cluster**: Multi-stage `Dockerfile` and `docker-compose.yml` spin up `node1`, `node2`, and `node3` with persistent volumes.

---

## 4. Technology Stack

| Layer | Technology |
|---|---|
| **Language** | Java 17 |
| **Framework** | Spring Boot 3.3.0 (`spring-boot-starter-web`, `spring-boot-starter-actuator`) |
| **Build Tool** | Apache Maven (`com.rainroute:rainroute-node:0.1.0`) |
| **In-Memory Store** | `ConcurrentHashMap<String, String>` + synchronized `KeyValueStore` |
| **Persistence** | Custom append-only `WriteAheadLog` (tab-delimited disk log with flush-before-apply) |
| **Distribution & Routing** | Consistent Hashing (`TreeMap<Long, String>`, MD5, 100 virtual nodes/node) |
| **Failure Detection** | `@Scheduled` HTTP health heartbeats (`/actuator/health`) + simplified bully promotion |
| **AI / NLP** | Anthropic Messages API (`java.net.http.HttpClient`, default `claude-3-5-haiku-20241022`) + regex heuristic fallback |
| **Containers** | Docker (multi-stage `maven:3.9-eclipse-temurin-17` → `eclipse-temurin:17-jre`) & Docker Compose |
| **Testing** | JUnit 5, `ExecutorService` / `CountDownLatch` stress tests, Testcontainers `1.20.1` (`ComposeContainer`) |

---

## 5. System Architecture

Each RainRoute instance runs the exact same Spring Boot application (`NodeApplication`) configured via environment variables (`NODE_ID`, `NODE_ADDRESS`, `CLUSTER_NODES`, `WAL_PATH`, and optional `ANTHROPIC_API_KEY` / `ANTHROPIC_MODEL`):

1. **Ingress Layer (`StoreController`, `QueryController`)**: Exposes public `/store/{key}` and `/query` endpoints, internal node-to-node endpoints (`/internal/store/{key}`, `/internal/replicate/{key}`), and observability endpoints (`/debug/snapshot`, `/debug/cluster-state`, `/actuator/health`).
2. **Routing & Membership Layer (`ShardRouter`, `ClusterState`, `HeartbeatService`)**: Computes key ownership and replica placement, monitors peer health every 3 seconds, and dynamically resolves failed owners to promoted stand-ins.
3. **Storage & Durability Layer (`KeyValueStore`, `WriteAheadLog`)**: Guarantees durability by appending and flushing mutations to the WAL file before mutating the `ConcurrentHashMap`.
4. **Query Layer (`ClusterQueryService`, `QueryConfig`, `AnthropicQueryTranslator`, `SimpleQueryTranslator`)**: Merges `/debug/snapshot` across reachable nodes, translates natural-language questions into a `QueryPlan`, and filters the merged dataset.

---

## 6. Architecture Diagram

```mermaid
flowchart TB
    Client["Client (curl / App)"]

    subgraph Cluster["RainRoute 3-Node Cluster (Docker Network)"]
        direction LR
        subgraph N1["node1:8080 (host :8081)"]
            SC1["StoreController & QueryController"]
            SR1["ShardRouter + ClusterState"]
            HB1["HeartbeatService (3s)"]
            KV1["KeyValueStore + WAL (/data/wal.log)"]
            QS1["ClusterQueryService"]
        end

        subgraph N2["node2:8080 (host :8082)"]
            SC2["StoreController & QueryController"]
            SR2["ShardRouter + ClusterState"]
            HB2["HeartbeatService (3s)"]
            KV2["KeyValueStore + WAL (/data/wal.log)"]
            QS2["ClusterQueryService"]
        end

        subgraph N3["node3:8080 (host :8083)"]
            SC3["StoreController & QueryController"]
            SR3["ShardRouter + ClusterState"]
            HB3["HeartbeatService (3s)"]
            KV3["KeyValueStore + WAL (/data/wal.log)"]
            QS3["ClusterQueryService"]
        end
    end

    Anthropic["Anthropic Messages API\n(Optional: if ANTHROPIC_API_KEY set)"]
    Fallback["SimpleQueryTranslator\n(Local Regex Fallback)"]

    Client -->|"PUT/GET/DELETE /store/{key}\nPOST /query"| SC1
    SC1 -->|"Route lookup"| SR1
    SC1 -->|"Forward /internal/store/{key}"| SC2
    SC1 -->|"Replicate /internal/replicate/{key}"| SC3
    HB1 <-->|"GET /actuator/health (every 3s)"| N2
    HB2 <-->|"GET /actuator/health (every 3s)"| N3
    HB1 <-->|"GET /actuator/health (every 3s)"| N3
    SC1 --> KV1
    SC1 --> QS1
    QS1 -->|"Gather /debug/snapshot"| N2
    QS1 -->|"Gather /debug/snapshot"| N3
    QS1 -->|"Translate question"| Anthropic
    Anthropic -.->|"On error or unset key"| Fallback
```

---

## 7. Distributed Nodes Explained

All nodes are symmetrical peers configured at startup by `ClusterConfig` into an immutable `NodeSettings` record:

| Environment Variable | Default (if unset) | Docker Compose Value (`node1` example) | Purpose |
|---|---|---|---|
| `NODE_ID` | `"1"` | `"1"` / `"2"` / `"3"` | Logical node identifier (used in default WAL filename) |
| `NODE_ADDRESS` | `"localhost:8080"` | `"node1:8080"` / `"node2:8080"` / `"node3:8080"` | Address peers use to reach this node over HTTP |
| `CLUSTER_NODES` | Same as `NODE_ADDRESS` | `"node1:8080,node2:8080,node3:8080"` | Comma-separated list of all cluster members |
| `WAL_PATH` | `"/data/wal-" + NODE_ID + ".log"` | `"/data/wal.log"` | Filesystem path for the Write-Ahead Log |

Because every node knows the complete `CLUSTER_NODES` list, each builds an identical consistent hashing ring at startup and can serve or route any key request independently.

---

## 8. Consistent Hashing & Sharding

`ShardRouter` implements consistent hashing backed by a `TreeMap<Long, String>`:

1. **Hash Function**: Computes an MD5 digest of the input string (`UTF-8`) and packs the first 8 bytes (big-endian) into a signed 64-bit `long`.
2. **Virtual Nodes**: Each physical node in `CLUSTER_NODES` is inserted `100` times at `hash(node + "#" + v)` for `v = 0..99`. This avoids skewed key ownership across a small 3-node cluster.
3. **Owner Resolution**:
   - `rawOwnerOf(key)` hashes `key` and calls `ring.ceilingEntry(h)`, wrapping around to `ring.firstEntry()` if `h` exceeds the highest ring point.
   - `ownerOf(key)` passes `rawOwnerOf(key)` through `ClusterState.resolve(rawOwner)` so that failed nodes transparently redirect to their promoted replacement.

---

## 9. Replication Strategy

- **Replica Selection (`ShardRouter.replicaOf(key)`)**: Starting strictly after the key's hash (`ring.tailMap(h, false)`), `ShardRouter` walks clockwise (wrapping to `ring.values()` if needed) until it encounters the first physical node different from `ownerOf(key)`. In a single-node cluster, `replicaOf(key)` returns `null`.
- **Write Replication**: When the owning node handles `PUT /store/{key}` or `DELETE /store/{key}` locally, it applies the change to `KeyValueStore` and immediately calls `pushWriteToReplica` / `pushDeleteToReplica` against `http://<replica>/internal/replicate/{key}`.
  - *Trade-off*: Replication is **eventual / best-effort after acknowledging the local write**. If the replica push throws an exception, the error is logged to `System.err` and the write still succeeds on the owner, prioritizing availability and low write latency over strong synchronous quorum.
  - *Note*: Replica endpoints (`/internal/replicate/{key}`) apply changes locally only and never re-forward or re-replicate, preventing replication loops.
- **Read Fallback**: On `GET /store/{key}`, if forwarding to `http://<owner>/internal/store/{key}` throws an exception, `StoreController` catches it and reads from `http://<replica>/internal/store/{key}`.

---

## 10. Leader Election & Failure Detection

RainRoute uses a decentralized heartbeat monitor paired with a simplified bully-style promotion rule:

- **Periodic Health Checks (`HeartbeatService`)**: Scheduled via `@EnableScheduling` at `fixedRate = 3000` ms. Every node skips `selfAddress` and sends `GET http://<peer>/actuator/health`, treating HTTP `200 OK` as healthy.
- **Failure Detection**: Consecutive failures per peer are tracked in `ConcurrentHashMap<String, Integer> missedCounts`. Reaching `MISS_THRESHOLD = 3` (~9 seconds) triggers failure handling (once per outage).
- **Bully-Style Promotion**: `pickReplacement(failedNode)` filters `CLUSTER_NODES` for nodes that are neither `failedNode` nor currently marked down in `ClusterState`, sorts them in reverse lexicographical order (`Comparator.reverseOrder()`), and picks the highest address string.
- **Live Rerouting**: `ClusterState.markDown(peer, promoted)` records the replacement so `ShardRouter.ownerOf(key)` immediately routes all keys belonging to the dead node to the promoted node.
- **Recovery Behavior**: When a previously down node responds `200 OK` again, `HeartbeatService` calls `ClusterState.markUp(peer)`, which clears both `downNodes` and `promotedReplacement` for that peer so ring ownership resolves back to the node. (See [Known Limitations](#24-known-limitations--future-improvements) regarding data resync on recovery.)

---

## 11. Write-Ahead Logging & Persistence

`WriteAheadLog` and `KeyValueStore` guarantee durability across process restarts:

- **Format**: Append-only, tab-delimited text file (`BufferedWriter` over `FileWriter(path, true)`):
  - `SET\t<key>\t<value>`
  - `DEL\t<key>`
- **Write Ordering**: Both `KeyValueStore.set()` and `KeyValueStore.delete()` append and **flush** (`writer.flush()`) to the WAL *before* mutating the in-memory `ConcurrentHashMap`.
- **Crash Recovery Replay**: `KeyValueStore.init()` (`@PostConstruct`) initializes the WAL parent directories/file and replays every line from `wal.readAllLines()` in order to reconstruct the exact in-memory state before serving traffic.

---

## 12. Concurrency Handling

- **In-Memory Structure**: `ConcurrentHashMap<String, String>` allows non-blocking concurrent `get(key)` and immutable `snapshot()` (`Map.copyOf(map)`) reads.
- **Serialized Mutations**: `set(key, value)` and `delete(key)` are `synchronized` on the `KeyValueStore` instance (and `WriteAheadLog` methods are also `synchronized`), ensuring WAL entries and memory updates never interleave out of order.
- **Atomic Read-Modify-Write**: `KeyValueStore.increment(key)` performs the entire read → `Long.parseLong` (defaulting to `0L` if absent) → `+ 1` → `set()` sequence inside a single `synchronized` block (relying on Java intrinsic lock reentrancy), preventing lost updates under concurrent counter contention.
- **Verified Stress Behavior**: `ConcurrencyStressTest` exercises `16 threads × 200 distinct keys` (3,200 writes) and `20 threads × 500 increments` on one shared counter (exact total `10,000`).

---

## 13. AI Query Architecture

Because natural-language queries do not target a single key ahead of time, `QueryController` (`POST /query`) delegates to `ClusterQueryService`:

1. **Cluster-Wide Snapshot Merge**: Copies this node's `store.snapshot()`, then queries `GET http://<peer>/debug/snapshot` on every other node in `CLUSTER_NODES`. Unreachable peers are logged and skipped (staying available during partial outages), and entries are merged via `Map.putIfAbsent`.
2. **Question Translation (`QueryTranslator`)**: Selected once at startup by `QueryConfig`:
   - If `ANTHROPIC_API_KEY` is non-blank: registers `AnthropicQueryTranslator`, which sends a structured JSON prompt (plus up to 15 sample keys for context) to `POST https://api.anthropic.com/v1/messages` (`anthropic-version: 2023-06-01`, `max_tokens: 200`). If the API returns non-200 or throws any exception (network timeout, invalid JSON, unexpected enum), it transparently falls back to `SimpleQueryTranslator`.
   - If `ANTHROPIC_API_KEY` is unset/blank: registers `SimpleQueryTranslator` (pure regex heuristic, zero network calls).
3. **Structured Query Plan & Execution**:
   - `QueryPlan(Op op, Field field, String value)` where `Op` is `EQUALS | CONTAINS | PREFIX | ALL` and `Field` is `KEY | VALUE`.
   - `ClusterQueryService.applyPlan()` performs case-insensitive filtering over the merged snapshot and returns `QueryResult(question, plan, matches)` so callers can inspect both the matches and the exact translated filter plan.

---

## 14. API Documentation

### Public Key-Value Endpoints (`StoreController`)

#### `PUT /store/{key}` — Store or update a key
- **Request Body**:
  ```json
  { "value": "high-risk" }
  ```
- **Response (`200 OK` when served locally by the owner)**:
  ```json
  { "key": "chamba", "value": "high-risk", "servedBy": "node1:8080" }
  ```
- **Response (`200 OK` when forwarded to the owner's `/internal/store/{key}`)**:
  ```json
  { "key": "chamba", "value": "high-risk" }
  ```

#### `GET /store/{key}` — Retrieve a key
- **Response (`200 OK` when served locally)**:
  ```json
  { "key": "chamba", "value": "high-risk", "servedBy": "node1:8080" }
  ```
- **Response (`200 OK` when forwarded to owner or replica)**:
  ```json
  { "key": "chamba", "value": "high-risk" }
  ```
- **Response (`404 Not Found`)**: Returned when the key does not exist.

#### `DELETE /store/{key}` — Delete a key
- **Response (`200 OK`)**:
  ```json
  { "key": "chamba", "deleted": true, "servedBy": "node1:8080" }
  ```

### AI Natural-Language Query Endpoint (`QueryController`)

#### `POST /query` — Query across the cluster in plain English
- **Request Body**:
  ```json
  { "question": "which regions are high-risk" }
  ```
- **Response (`200 OK`)**:
  ```json
  {
    "question": "which regions are high-risk",
    "plan": {
      "op": "CONTAINS",
      "field": "VALUE",
      "value": "high-risk"
    },
    "matches": {
      "chamba": "high-risk"
    }
  }
  ```
- **Response (`400 Bad Request`)** when `question` is missing or blank:
  ```json
  { "error": "\"question\" is required" }
  ```

### Internal Cluster Endpoints (`StoreController`)

| Method | Path | Purpose |
|---|---|---|
| `PUT` | `/internal/store/{key}` | Direct local write on the resolved owner (no re-routing) |
| `GET` | `/internal/store/{key}` | Direct local read on the resolved owner or fallback replica |
| `DELETE` | `/internal/store/{key}` | Direct local delete on the resolved owner |
| `PUT` | `/internal/replicate/{key}` | Applies a replicated write locally (`"role": "replica"`) |
| `DELETE` | `/internal/replicate/{key}` | Applies a replicated delete locally (`"role": "replica"`) |

### Debug & Health Endpoints

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/debug/snapshot` | Returns a JSON map of all keys/values stored locally on that node |
| `GET` | `/debug/cluster-state` | Returns `{"downNodes": [...], "promotions": {...}}` from `ClusterState` |
| `GET` | `/actuator/health` | Spring Boot Actuator health check (polled every 3s by `HeartbeatService`) |
| `GET` | `/actuator/info` | Spring Boot Actuator info endpoint |

---

## 15. Project Directory Structure

```text
RainRoute/
├── .gitignore
├── Dockerfile
├── docker-compose.yml
├── pom.xml
├── PHASES.md
├── README.md
└── src/
    ├── main/
    │   ├── java/com/rainroute/node/
    │   │   ├── NodeApplication.java              # Spring Boot entry point (@EnableScheduling)
    │   │   ├── cluster/
    │   │   │   ├── ClusterState.java             # Tracks down nodes & promoted stand-ins
    │   │   │   ├── HeartbeatService.java         # 3s peer health pings & bully promotion
    │   │   │   └── ShardRouter.java              # MD5 consistent hashing ring (100 vnodes)
    │   │   ├── config/
    │   │   │   ├── ClusterConfig.java            # RestTemplate & NodeSettings beans
    │   │   │   └── NodeSettings.java             # Immutable node/cluster configuration record
    │   │   ├── controller/
    │   │   │   ├── QueryController.java          # POST /query endpoint
    │   │   │   └── StoreController.java          # Public, internal, replica & debug endpoints
    │   │   ├── query/
    │   │   │   ├── AnthropicQueryTranslator.java # Anthropic Messages API translator + fallback
    │   │   │   ├── ClusterQueryService.java      # Cluster snapshot merge & QueryPlan execution
    │   │   │   ├── QueryConfig.java              # Selects Anthropic vs Simple translator at startup
    │   │   │   ├── QueryPlan.java                # Structured plan (Op, Field, value)
    │   │   │   ├── QueryResult.java              # Response DTO (question, plan, matches)
    │   │   │   ├── QueryTranslator.java          # Translator interface
    │   │   │   └── SimpleQueryTranslator.java    # Zero-dependency regex heuristic translator
    │   │   └── store/
    │   │       ├── KeyValueStore.java            # Thread-safe ConcurrentHashMap + atomic increment
    │   │       └── WriteAheadLog.java            # Append-only WAL with flush & startup replay
    │   └── resources/
    │       └── application.yml                   # Server port (8080) & actuator exposure
    └── test/
        └── java/com/rainroute/node/
            ├── cluster/
            │   └── ShardRouterTest.java          # Ring determinism, distribution & failover tests
            ├── integration/
            │   └── RainRouteClusterIT.java       # Testcontainers 3-node Docker Compose IT
            ├── query/
            │   └── SimpleQueryTranslatorTest.java# Regex heuristic translator unit tests
            └── store/
                └── ConcurrencyStressTest.java    # Multi-threaded write & atomic increment tests
```

---

## 16. Prerequisites

- **For running the 3-node cluster (recommended)**:
  - [Docker](https://docs.docker.com/get-docker/) & [Docker Compose](https://docs.docker.com/compose/) (Docker Desktop or Docker Engine + Compose plugin)
- **For local Maven builds / running unit tests outside Docker**:
  - **Java 17** (or higher, e.g. Eclipse Temurin 17/21)
  - **Apache Maven 3.9+**

---

## 17. Installation Instructions

```bash
git clone https://github.com/akshitakatyal/RainRoute.git
cd RainRoute
```

To verify compilation and package the executable JAR locally with Maven:

```bash
mvn clean package -DskipTests
```

---

## 18. Running the Project Locally

### Single-Node Local Run (no Docker)

Set `WAL_PATH` to a writable local path (since the default `/data/wal-1.log` targets `/data/`), then start the Spring Boot application:

```bash
# Linux / macOS
WAL_PATH=./data/wal-1.log NODE_ID=1 NODE_ADDRESS=localhost:8080 mvn spring-boot:run
```

```powershell
# Windows PowerShell
$env:WAL_PATH="./data/wal-1.log"
$env:NODE_ID="1"
$env:NODE_ADDRESS="localhost:8080"
mvn spring-boot:run
```

### Multi-Node Local Run (without Docker)

You can run three separate JVM processes on ports `8081`, `8082`, and `8083` by passing `SERVER_PORT`, `NODE_ID`, `NODE_ADDRESS`, `WAL_PATH`, and `CLUSTER_NODES=localhost:8081,localhost:8082,localhost:8083` to each process:

```bash
SERVER_PORT=8081 NODE_ID=1 NODE_ADDRESS=localhost:8081 CLUSTER_NODES=localhost:8081,localhost:8082,localhost:8083 WAL_PATH=./data/wal-1.log java -jar target/rainroute-node.jar
SERVER_PORT=8082 NODE_ID=2 NODE_ADDRESS=localhost:8082 CLUSTER_NODES=localhost:8081,localhost:8082,localhost:8083 WAL_PATH=./data/wal-2.log java -jar target/rainroute-node.jar
SERVER_PORT=8083 NODE_ID=3 NODE_ADDRESS=localhost:8083 CLUSTER_NODES=localhost:8081,localhost:8082,localhost:8083 WAL_PATH=./data/wal-3.log java -jar target/rainroute-node.jar
```

---

## 19. Running the 3-Node Cluster with Docker Compose

`docker-compose.yml` builds the multi-stage `Dockerfile` once and starts three connected nodes (`node1`, `node2`, `node3`) mapped to host ports `8081`, `8082`, and `8083`:

```bash
docker compose up --build
```

To run in detached mode and inspect logs:

```bash
docker compose up --build -d
docker compose logs -f
```

To stop and clean up containers (and optionally named WAL volumes):

```bash
docker compose down          # keeps node1-data, node2-data, node3-data volumes
docker compose down -v       # removes WAL volumes as well
```

---

## 20. Testing Instructions

### Unit & Concurrency Tests

Run the Maven Surefire test suite (`ShardRouterTest`, `SimpleQueryTranslatorTest`, `ConcurrencyStressTest`):

```bash
mvn clean test
```

> **Windows Note on `ConcurrencyStressTest`**: On Windows, `ConcurrencyStressTest` executes all multi-threaded assertions cleanly, but `@AfterEach tearDown()` (`Files.deleteIfExists(walPath)`) can throw `FileSystemException: The process cannot access the file because it is being used by another process` because `WriteAheadLog` keeps its `BufferedWriter` open for the lifetime of the store without a `close()` hook. On Linux/macOS (and inside the Linux Docker container), `Files.deleteIfExists` succeeds on open file descriptors.

### End-to-End Integration Test (Testcontainers)

`RainRouteClusterIT` uses Testcontainers `ComposeContainer` to launch the real 3-node cluster from `docker-compose.yml`, verify cross-node routing and 2-copy replication, kill `node1` mid-test, and assert automatic failover in `/debug/cluster-state`.

Run explicitly with a running Docker daemon:

```bash
mvn test -Dtest=RainRouteClusterIT
```

> **Verification Status**: `RainRouteClusterIT` compiles cleanly with Maven, **but has not yet been executed against a live Docker daemon** because no running Docker daemon was available during verification. Run `mvn test -Dtest=RainRouteClusterIT` in an environment with Docker running to verify it end-to-end.

---

## 21. Anthropic API Configuration

By default, `ANTHROPIC_API_KEY` is unset in `docker-compose.yml`, so `QueryConfig` activates `SimpleQueryTranslator` (local regex heuristic, zero external network calls).

To enable the Claude-backed translator (`AnthropicQueryTranslator`):

```bash
export ANTHROPIC_API_KEY="your-anthropic-api-key"
export ANTHROPIC_MODEL="claude-3-5-haiku-20241022"   # optional (this is the default)
docker compose up --build
```

Or on Windows PowerShell:

```powershell
$env:ANTHROPIC_API_KEY="your-anthropic-api-key"
$env:ANTHROPIC_MODEL="claude-3-5-haiku-20241022"
docker compose up --build
```

Never commit `.env` files or API keys to version control (`.env` is excluded in `.gitignore`). If the Anthropic API call fails or returns an unexpected response, `AnthropicQueryTranslator` automatically degrades to `SimpleQueryTranslator` rather than failing the user's request.

---

## 22. Example `curl` Commands

```bash
# 1. Write keys through any node (automatically routed to the consistent-hash owner)
curl -X PUT http://localhost:8081/store/chamba \
  -H "Content-Type: application/json" \
  -d '{"value":"high-risk"}'

curl -X PUT http://localhost:8082/store/nainital \
  -H "Content-Type: application/json" \
  -d '{"value":"safe"}'

curl -X PUT http://localhost:8083/store/dehradun-north \
  -H "Content-Type: application/json" \
  -d '{"value":"moderate-rain"}'

# 2. Read a key from a different node
curl http://localhost:8083/store/chamba

# 3. Run natural-language queries across the entire cluster
curl -X POST http://localhost:8081/query \
  -H "Content-Type: application/json" \
  -d '{"question":"which regions are high-risk"}'

curl -X POST http://localhost:8082/query \
  -H "Content-Type: application/json" \
  -d '{"question":"find keys starting with dehradun"}'

curl -X POST http://localhost:8083/query \
  -H "Content-Type: application/json" \
  -d '{"question":"show me everything"}'

# 4. Inspect per-node local storage and live cluster membership
curl http://localhost:8081/debug/snapshot
curl http://localhost:8082/debug/snapshot
curl http://localhost:8083/debug/snapshot
curl http://localhost:8082/debug/cluster-state

# 5. Delete a key
curl -X DELETE http://localhost:8081/store/nainital
```

---

## 23. Failure Simulation & Recovery Demonstration

Follow these steps against a running `docker compose up --build` cluster to observe replication and automatic failover live:

```bash
# 1. Write a key and verify cluster is initially healthy
curl -X PUT http://localhost:8081/store/chamba -H "Content-Type: application/json" -d '{"value":"high-risk"}'
curl http://localhost:8082/debug/cluster-state
# Expected: {"downNodes":[],"promotions":{}}

# 2. Check which nodes hold the key (should appear on 2 of 3 nodes: owner + replica)
curl http://localhost:8081/debug/snapshot
curl http://localhost:8082/debug/snapshot
curl http://localhost:8083/debug/snapshot

# 3. Stop node1 to simulate a sudden node crash
docker compose stop node1

# 4. Wait ~10 seconds (3 missed heartbeat cycles × 3s) and inspect cluster state on node2
curl http://localhost:8082/debug/cluster-state
# Expected: node1:8080 listed in downNodes with a promoted replacement in promotions

# 5. Read existing keys and write new keys via surviving nodes
curl http://localhost:8083/store/chamba
curl -X PUT http://localhost:8082/store/rishikesh -H "Content-Type: application/json" -d '{"value":"alert"}'

# 6. Restart node1 and watch WAL replay + heartbeat recovery
docker compose start node1
curl http://localhost:8081/debug/snapshot
curl http://localhost:8082/debug/cluster-state
```

---

## 24. Known Limitations & Future Improvements

RainRoute intentionally documents its current distributed-systems trade-offs (see also [`PHASES.md`](PHASES.md)):

1. **Forwarded Writes Bypass Replica Push**: When a client sends `PUT /store/{key}` or `DELETE /store/{key}` to a non-owning node, `StoreController` forwards the request to `/internal/store/{key}` on the owner. `internalSet` / `internalDelete` persist locally to the owner's `KeyValueStore` + WAL without invoking `pushWriteToReplica` / `pushDeleteToReplica` (currently only triggered when the client hits the owner directly). Moving replica push into `internalSet` / `internalDelete` (or having the coordinator replicate) would make replication uniform regardless of entry node.
2. **Eventual Best-Effort Replication**: Replication runs after the local write succeeds; failed replica pushes are logged rather than failing the client write. Supporting configurable `W`/`R` quorums would enable tunable consistency.
3. **No Consensus / Split-Brain Protection**: Each node evaluates peer liveness independently via HTTP heartbeats without Raft/Paxos quorum. Under an asymmetric network partition, nodes could disagree on membership.
4. **Lexicographical Promotion & No Anti-Entropy Resync on Recovery**: `HeartbeatService` promotes the lexicographically highest alive node rather than guaranteeing the Phase 3 replica is chosen, and when a recovered node passes heartbeats again (`markUp`), routing returns to it without syncing missed writes from the stand-in.
5. **Coarse-Grained Write Lock & Open WAL Handle**: `KeyValueStore` synchronizes writes at the store instance level rather than using per-key locks, and `WriteAheadLog` does not implement `AutoCloseable` / `@PreDestroy` to close its `BufferedWriter` (causing `ConcurrencyStressTest.tearDown` to hit a Windows file-lock error on temp file deletion).
6. **Single-Condition Query Plans**: `QueryPlan` models one `Op`/`Field`/`value` filter rather than compound `AND`/`OR` expressions, sorting, or aggregations.
7. **Live Integration Test Execution**: `RainRouteClusterIT` requires running `mvn test -Dtest=RainRouteClusterIT` against an active Docker daemon to verify Testcontainers behavior end-to-end.
