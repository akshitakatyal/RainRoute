package com.rainroute.node.store;

import com.rainroute.node.config.NodeSettings;
import org.springframework.stereotype.Component;

import java.io.BufferedWriter;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

@Component
public class WriteAheadLog {

    private final String path;
    private BufferedWriter writer;

    public WriteAheadLog(NodeSettings settings) {
        this.path = settings.walPath();
    }

    // Opens the log file for appending. Called once at startup (see KeyValueStore.init).
    public synchronized void init() throws IOException {
        Path p = Paths.get(path);
        if (p.getParent() != null) {
            Files.createDirectories(p.getParent());
        }
        writer = new BufferedWriter(new FileWriter(path, true));
    }

    public synchronized void appendSet(String key, String value) throws IOException {
        writer.write("SET\t" + key + "\t" + value);
        writer.newLine();
        writer.flush(); // durability over raw speed — fine for a learning/demo project
    }

    public synchronized void appendDelete(String key) throws IOException {
        writer.write("DEL\t" + key);
        writer.newLine();
        writer.flush();
    }

    // Used on startup to rebuild in-memory state from whatever was written before a restart/crash.
    public List<String> readAllLines() throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) return List.of();
        return Files.readAllLines(p);
    }
}
