package com.tcm.automation.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/** Keeps StepCraft's files in data/automation/ on this computer. */
@Service
public class LocalAutomationStore implements AutomationStore {

    private static final int MOVE_TRIES = 40;

    private final Path root;

    public LocalAutomationStore(@Value("${tcm.data-dir:data}") String dataDir) {
        this.root = Paths.get(dataDir).toAbsolutePath().normalize().resolve("automation");
    }

    /** The file for a key. A key can't reach outside the automation folder. */
    private Path path(String key) {
        if (key == null || key.isBlank()) throw new IllegalArgumentException("Bad file key: " + key);
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root) || p.equals(root)) throw new IllegalArgumentException("Bad file key: " + key);
        return p;
    }

    @Override
    public void save(String key, byte[] content) {
        Path target = path(key);
        Path tmp = target.resolveSibling(target.getFileName() + "." + UUID.randomUUID() + ".tmp");
        try {
            Files.createDirectories(target.getParent());
            Files.write(tmp, content);
            moveIntoPlace(tmp, target);
        } catch (IOException e) {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
            throw new UncheckedIOException("Could not save " + key, e);
        }
    }

    /** Windows refuses to replace a file while anything has it open, even for a moment, so this tries again for a while. */
    private static void moveIntoPlace(Path tmp, Path target) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                try {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return;
            } catch (FileSystemException e) {
                if (attempt >= MOVE_TRIES) throw e;
                try {
                    Thread.sleep(25L * Math.min(attempt, 8));
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    @Override
    public Optional<byte[]> read(String key) {
        Path p = path(key);
        try {
            return Files.isRegularFile(p) ? Optional.of(Files.readAllBytes(p)) : Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + key, e);
        }
    }

    @Override
    public boolean delete(String key) {
        try {
            return Files.deleteIfExists(path(key));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete " + key, e);
        }
    }

    @Override
    public void deleteFolder(String folder) {
        Path dir = path(folder);
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path p : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete " + folder, e);
        }
    }

    @Override
    public List<String> list(String folder) {
        Path dir = path(folder);
        if (!Files.isDirectory(dir)) return List.of();
        List<String> keys = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path p : files) {
                String name = p.getFileName().toString();
                if (Files.isRegularFile(p) && !name.endsWith(".tmp")) keys.add(folder.replaceAll("/+$", "") + "/" + name);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not list " + folder, e);
        }
        Collections.sort(keys);
        return keys;
    }
}
