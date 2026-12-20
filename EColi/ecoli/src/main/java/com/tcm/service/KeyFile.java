package com.tcm.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * keys.properties: the one file that holds every key the app uses, as name=value lines. It stays on the machine
 * running the app and nothing in it is sent to the browser. The file is read again when it changes, so a new key
 * works without a restart.
 */
@Component
public class KeyFile {

    private static final Logger log = LoggerFactory.getLogger(KeyFile.class);

    private final String location;
    private Path readFrom;
    private long readAt;
    private Properties keys = new Properties();

    public KeyFile(@Value("${tcm.keys-file:keys.properties}") String location) {
        this.location = location;
    }

    /** The value of a key, or "" when it's missing or blank. */
    public synchronized String get(String name) {
        refresh();
        return keys.getProperty(name, "").trim();
    }

    /** Where the file is: the folder the app started in, or ecoli/ when it was started from the folder above. */
    private Path path() {
        Path given = Paths.get(location);
        if (given.isAbsolute() || Files.exists(given)) return given.toAbsolutePath();
        Path inProject = Paths.get("ecoli").resolve(given);
        return (Files.exists(inProject) ? inProject : given).toAbsolutePath();
    }

    private void refresh() {
        Path p = path();
        try {
            long changed = Files.exists(p) ? Files.getLastModifiedTime(p).toMillis() : 0;
            if (p.equals(readFrom) && changed == readAt) return;
            Properties fresh = new Properties();
            if (changed != 0) {
                try (Reader in = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                    fresh.load(in);
                }
            }
            keys = fresh;
            readFrom = p;
            readAt = changed;
        } catch (IOException | IllegalArgumentException e) {
            log.error("Could not read {}: {}", p, e.getMessage());
        }
    }
}
