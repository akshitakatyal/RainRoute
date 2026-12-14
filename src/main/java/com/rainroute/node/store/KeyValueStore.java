package com.rainroute.node.store;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class KeyValueStore {

    private final ConcurrentHashMap<String, String> map = new ConcurrentHashMap<>();
    private final WriteAheadLog wal;

    public KeyValueStore(WriteAheadLog wal) {
        this.wal = wal;
    }

    @PostConstruct
    public void init() throws IOException {
        wal.init();
        // Replay whatever was logged before this node last stopped/crashed.
        for (String line : wal.readAllLines()) {
            String[] parts = line.split("\t", 3);
            if (parts[0].equals("SET") && parts.length == 3) {
                map.put(parts[1], parts[2]);
            } else if (parts[0].equals("DEL") && parts.length >= 2) {
                map.remove(parts[1]);
            }
        }
    }

    // synchronized so a write is fully logged + applied before another thread's write interleaves
    public synchronized void set(String key, String value) throws IOException {
        wal.appendSet(key, value);
        map.put(key, value);
    }

    public String get(String key) {
        return map.get(key);
    }

    public synchronized void delete(String key) throws IOException {
        wal.appendDelete(key);
        map.remove(key);
    }

    // Atomic read-modify-write for numeric counters. Needed because doing
    // get() + parse + set() as three separate calls from the CALLER is not
    // atomic even though each individual method is synchronized — another
    // thread could interleave between the get and the set. This method does
    // the whole read-modify-write inside one synchronized block instead.
    public synchronized long increment(String key) throws IOException {
        String current = map.get(key);
        long next = (current == null ? 0L : Long.parseLong(current)) + 1;
        set(key, Long.toString(next)); // reentrant: synchronized allows this from the same thread
        return next;
    }

    public Map<String, String> snapshot() {
        return Map.copyOf(map);
    }
}
