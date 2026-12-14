# RainRoute — Full Phase Roadmap (Single Reference File)

This file is the single source of truth for the project's phase-by-phase plan:
what's built, what's designed but not yet coded, and how each future phase
should be implemented. Keep this updated as you build further phases.

Status legend: ✅ Done  🚧 Partially done  ❌ Not started

---

## Phase 0 — Setup
**Status: ✅ Done**
Spring Boot project (`spring-boot-starter-web`, `spring-boot-starter-actuator`),
repo structure with `node/` service, `Dockerfile`, `docker-compose.yml`.

---

## Phase 1 — Single-Node Storage Engine
**Status: ✅ Done**
- `KeyValueStore.java` — `ConcurrentHashMap<String,String>` in memory.
- `WriteAheadLog.java` — every write appended to a log file on disk and
  flushed *before* being applied in memory. On startup, `KeyValueStore.init()`
  replays the log to rebuild state after a crash/restart.
- Endpoints: `PUT/GET/DELETE /store/{key}`.

---

## Phase 2 — Sharding
**Status: ✅ Done**
- `ShardRouter.java` — consistent hashing ring (`TreeMap<Long,String>`),
  100 virtual points per physical node for even key distribution.
- `ownerOf(key)` — hashes the key with MD5, finds the next node clockwise
  on the ring.
- `StoreController.java` — any node can receive a request; if it's not the
  owner, it forwards internally to `/internal/store/{key}` on the owner.

---

## Phase 3 — Replication
**Status: ✅ Done**
- `ShardRouter.replicaOf(key)` — next *distinct* physical node clockwise
  from the owner.
- On write, the owner pushes a copy to the replica via
  `/internal/replicate/{key}` (eventual, not synchronous — client gets acked
  first, replication happens right after; failures are logged, not fatal).
- On read, if the owner is unreachable, the request automatically falls back
  to the replica (`StoreController.get()`).
- **Known limitation:** this is *temporary* fault tolerance. If the owner
  comes back online, it's still considered the owner (the ring doesn't
  change) — there's no permanent promotion of the replica. That gap is
  exactly what Phase 4 (leader election) closes.

---

## Phase 4 — Leader Election
**Status: ✅ Done**

**What's actually implemented (simplified vs. the original bully-algorithm design):**
- `ClusterState.java` — tracks which nodes are currently marked down, and a
  down-node → promoted-replacement map.
- `HeartbeatService.java` — `@Scheduled` task, pings every peer's
  `/actuator/health` every 3 seconds. After 3 consecutive misses, marks that
  node down and promotes the lexicographically-highest remaining alive node
  as its replacement (this is the "bully" part — simplified to sort by
  address string rather than maintaining separate numeric IDs).
- `ShardRouter.ownerOf(key)` now resolves through `ClusterState` — so once a
  node is marked down, ALL keys that would have routed to it are silently
  redirected to its promoted replacement, cluster-wide, automatically.
- New endpoint `GET /debug/cluster-state` — shows live down-node and
  promotion state, useful for demoing.

**Known simplifications vs. a "real" implementation (worth naming if asked):**
- No quorum / consensus — each node forms its own view of who's down purely
  from its own heartbeat pings. In a genuine network partition (rather than
  a node actually crashing), different nodes could disagree about who's
  down. Fine for a demo, not production-grade.
- Recovery is passive: when a down node starts responding again, it's marked
  "up" but does NOT automatically reclaim ownership (avoids flapping) — the
  promoted node keeps serving those keys until a restart/manual reset.
- Promotion picks *any* alive node by address sort, not specifically "the
  replica that already has a copy of the data" — in a 3-node cluster this
  usually IS the replica (from Phase 3) since there are only 2 other nodes,
  but it's not guaranteed by construction. Worth tightening if you want to
  claim "failover always reads consistent data" rather than "failover always
  keeps the cluster available."

---

## Phase 5 — Concurrency Hardening
**Status: ✅ Done**

**What's actually implemented:**
- `KeyValueStore.increment(key)` — a new atomic read-modify-write method.
  Needed because calling `get()` + parse + `set()` as three separate calls
  from a caller is NOT atomic even though each individual method is
  synchronized — another thread can interleave between the read and the
  write. `increment()` does the whole thing inside one synchronized block.
- `ConcurrencyStressTest.java` — plain JUnit test (no Spring context needed,
  `KeyValueStore`/`WriteAheadLog` wired up manually against a temp file):
  - **Test 1** — 16 threads × 200 writes each to distinct keys, asserts all
    3,200 writes are preserved with zero loss/corruption.
  - **Test 2** — 20 threads × 500 increments each to the SAME counter key,
    asserts the final value is exactly 10,000 — proving `increment()` doesn't
    drop updates under real contention.
- Run with `mvn test`.

**Known limitation:** the whole store uses one coarse-grained lock (via
`synchronized` on the store object) rather than per-key locks. Fine at this
scale/demo size; a `ReentrantLock` per key would reduce contention under
heavier load but wasn't necessary to make the stress test pass — noted here
so it's a deliberate choice, not an oversight, if it comes up.

---

## Phase 6 — AI Natural-Language Query Layer
**Status: ✅ Done**

**What's actually implemented:**
- `QueryController.java` — new endpoint `POST /query` accepting `{"question": "..."}`.
  Any node can answer a query (it gathers a cluster-wide snapshot itself — a query
  has no single target key ahead of time, unlike `/store/{key}`).
- `QueryTranslator.java` — interface: `QueryPlan translate(String question, Set<String> sampleKeys)`.
- `QueryConfig.java` — picks the implementation once at startup:
  - `ANTHROPIC_API_KEY` set → `AnthropicQueryTranslator` (real call to
    `POST https://api.anthropic.com/v1/messages`, model configurable via
    `ANTHROPIC_MODEL`, default `claude-3-5-haiku-20241022`). Any failure
    (network, bad JSON, unexpected output) degrades to the heuristic
    translator rather than failing the request.
  - Unset → `SimpleQueryTranslator` (regex heuristic, zero network calls) —
    this is the default in `docker-compose.yml`, so `/query` works out of the
    box with no API key at all.
- `QueryPlan.java` — the structured output of a translation: `{op, field, value}`
  where `op` is `EQUALS | CONTAINS | PREFIX | ALL` and `field` is `KEY | VALUE`.
- `ClusterQueryService.java` — merges this node's snapshot with every reachable
  peer's `/debug/snapshot` (skipping unreachable peers rather than failing),
  then applies the `QueryPlan` as a filter over the merged data.

**Known limitation:** the query layer only supports simple filters (equals /
contains / prefix / all) over keys or values — no aggregation, sorting, or
multi-condition queries. That's a deliberate scope match for a flat
String→String store, not a shortcut; extending it would mean growing
`QueryPlan` into a small expression tree.

---

## Phase 7 — Testing
**Status: ✅ Done**

**What's actually implemented:**
- `ShardRouterTest.java` — plain JUnit (no Spring context): `ownerOf()`
  determinism, owner is always a real cluster node, replica is never the
  same node as the owner, virtual nodes spread ~3,000 random keys reasonably
  evenly across all 3 nodes, single-node cluster has no replica, and —
  the Phase 4 wiring check — marking a node down in `ClusterState` and
  promoting another actually changes what `ownerOf()` returns.
- `SimpleQueryTranslatorTest.java` — covers the heuristic translator's
  recognised phrasings ("everything", "starting with X", "containing X")
  plus its last-word fallback and blank-input handling.
- `RainRouteClusterIT.java` — Testcontainers integration test. Spins up the
  **real** 3-node cluster as actual Docker containers via the project's own
  `docker-compose.yml`, then: writes through node1 and reads through node3;
  confirms a key exists on exactly 2 of 3 nodes (owner + replica); kills
  node1's container outright and confirms the cluster still accepts new
  writes and marks node1 down in `/debug/cluster-state` within ~12s.
  Requires a local Docker daemon — run explicitly with
  `mvn test -Dtest=RainRouteClusterIT`. **Not yet run against a live Docker
  daemon** (written and reviewed by hand in a sandboxed environment with no
  Docker access) — run it once locally before relying on it for a demo.

**New dependencies:** `org.testcontainers:testcontainers` and
`org.testcontainers:junit-jupiter` (test scope only, via `testcontainers-bom`
in `pom.xml`) — the running application has no new runtime dependencies.

---

## Phase 8 — Dockerize + Deploy
**Status: 🚧 Partially done**
- ✅ `Dockerfile` (multi-stage Maven build) and `docker-compose.yml` (3 nodes,
  wired via `CLUSTER_NODES` env var) — done, tested locally.
- ❌ Actual deployment to a live, reachable URL — not done yet. Two documented
  free paths in `README.md`:
  - **Oracle Cloud Always Free** (recommended — free forever, one VM runs
    all 3 containers via `docker compose up -d`).
  - **Fly.io** (multi-region, good if you want nodes in physically different
    regions for the "patchy hill connectivity" story).

---

## Quick status table

| Phase | Name | Status |
|---|---|---|
| 0 | Setup | ✅ |
| 1 | Single-node storage | ✅ |
| 2 | Sharding | ✅ |
| 3 | Replication | ✅ |
| 4 | Leader election | ✅ |
| 5 | Concurrency hardening | ✅ |
| 6 | AI query layer | ✅ |
| 7 | Testing | ✅ (unit tests reviewed; Testcontainers IT not yet run against a live Docker daemon) |
| 8 | Dockerize + Deploy | 🚧 (code done, live deploy pending) |
