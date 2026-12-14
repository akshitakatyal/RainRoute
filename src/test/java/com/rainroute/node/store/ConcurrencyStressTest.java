package com.rainroute.node.store;

import com.rainroute.node.config.NodeSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Phase 5 — Concurrency Hardening.
// This is a plain JUnit test (no Spring context needed) that wires KeyValueStore
// together manually and hammers it from multiple threads, proving the store
// doesn't lose or corrupt writes under real contention.
class ConcurrencyStressTest {

    private Path walPath;
    private KeyValueStore store;

    @BeforeEach
    void setUp() throws IOException {
        walPath = Files.createTempFile("rainroute-test-wal", ".log");
        NodeSettings settings = new NodeSettings(
                "test-node",
                "localhost:8080",
                List.of("localhost:8080"),
                walPath.toString()
        );
        WriteAheadLog wal = new WriteAheadLog(settings);
        store = new KeyValueStore(wal);
        store.init(); // normally called by Spring via @PostConstruct — done manually here
    }

    @AfterEach
    void tearDown() throws IOException {
        Files.deleteIfExists(walPath);
    }

    @Test
    void concurrentWritesToDistinctKeysAreAllPreserved() throws InterruptedException {
        int threadCount = 16;
        int writesPerThread = 200;
        int totalWrites = threadCount * writesPerThread;

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch done = new CountDownLatch(threadCount);
        AtomicInteger failures = new AtomicInteger(0);

        for (int t = 0; t < threadCount; t++) {
            final int threadId = t;
            pool.submit(() -> {
                try {
                    for (int i = 0; i < writesPerThread; i++) {
                        String key = "thread-" + threadId + "-key-" + i;
                        try {
                            store.set(key, "value-" + i);
                        } catch (IOException e) {
                            failures.incrementAndGet();
                        }
                    }
                } finally {
                    done.countDown();
                }
            });
        }

        boolean finished = done.await(30, TimeUnit.SECONDS);
        pool.shutdown();

        assertEquals(true, finished, "Threads did not finish in time — possible deadlock");
        assertEquals(0, failures.get(), "Some writes threw IOExceptions");
        assertEquals(totalWrites, store.snapshot().size(),
                "Expected every concurrent write to a distinct key to be preserved");
    }

    @Test
    void concurrentIncrementsToTheSameKeyAreNotLost() throws InterruptedException, IOException {
        int threadCount = 20;
        int incrementsPerThread = 500;
        int expectedTotal = threadCount * incrementsPerThread;
        String counterKey = "shared-counter";

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch done = new CountDownLatch(threadCount);

        IntStream.range(0, threadCount).forEach(t -> pool.submit(() -> {
            try {
                for (int i = 0; i < incrementsPerThread; i++) {
                    store.increment(counterKey);
                }
            } catch (IOException e) {
                throw new RuntimeException(e);
            } finally {
                done.countDown();
            }
        }));

        boolean finished = done.await(30, TimeUnit.SECONDS);
        pool.shutdown();

        assertEquals(true, finished, "Threads did not finish in time — possible deadlock");
        assertEquals(String.valueOf(expectedTotal), store.get(counterKey),
                "Lost updates under concurrent increment — synchronized increment() should prevent this");
    }
}
