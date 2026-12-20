package com.tcm.automation.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.model.AutomationScript;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A script's Test Files: files the tester uploads for Upload File. Kept as data/automation/files/&lt;scriptId&gt;/&lt;name&gt;
 * with a list of them in files/&lt;scriptId&gt;.json. Only the script's owner can see, add or delete them.
 * An Upload File action that uses one stores "test:&lt;name&gt;"; a plain name still means a practice site file.
 */
@Service
public class TestFiles {

    public static final String PREFIX = "test:";
    public static final long MAX_BYTES = 20L * 1024 * 1024;
    public static final int MAX_FILES = 50;
    private static final String FOLDER = "files";
    private static final TypeReference<List<Info>> LIST = new TypeReference<>() {};

    /** One file in the list. */
    public record Info(String name, long size, Instant uploadedAt, String uploadedBy) {}

    private final AutomationStore store;
    private final ScriptService scripts;
    private final ObjectMapper mapper;

    public TestFiles(AutomationStore store, ScriptService scripts, ObjectMapper mapper) {
        this.store = store;
        this.scripts = scripts;
        this.mapper = mapper;
        scripts.onDelete(s -> deleteAll(s.id));
        scripts.onDuplicate(this::copyAll);
    }

    public List<Info> list(String ownerId, String scriptId) {
        scripts.owned(scriptId, ownerId);
        return index(scriptId);
    }

    public synchronized Info upload(String ownerId, String by, String scriptId, String originalName, byte[] bytes, boolean replace) {
        scripts.owned(scriptId, ownerId);
        String name = cleanName(originalName);
        if (name.isEmpty()) throw new ValidationException("The file needs a name.");
        if (bytes.length > MAX_BYTES) {
            throw new ValidationException(name + " is " + megabytes(bytes.length) + ". Test files can be 20 MB at most.");
        }
        if (bytes.length == 0) throw new ValidationException(name + " is empty. Choose a file with something in it.");
        List<Info> list = index(scriptId);
        boolean there = list.stream().anyMatch(i -> i.name().equals(name));
        if (there && !replace) throw new ValidationException("A file called " + name + " is already in Test Files.");
        if (!there && list.size() >= MAX_FILES) throw new ValidationException("A script can have at most " + MAX_FILES + " test files.");
        store.save(key(scriptId, name), bytes);
        list.removeIf(i -> i.name().equals(name));
        Info info = new Info(name, bytes.length, Instant.now(), by);
        list.add(info);
        writeIndex(scriptId, list);
        return info;
    }

    public synchronized void delete(String ownerId, String scriptId, String name) {
        scripts.owned(scriptId, ownerId);
        List<Info> list = index(scriptId);
        if (!list.removeIf(i -> i.name().equals(name))) throw new java.util.NoSuchElementException("Test file not found");
        store.delete(key(scriptId, name));
        writeIndex(scriptId, list);
    }

    /** A file for its owner (the download link). */
    public Optional<byte[]> read(String ownerId, String scriptId, String name) {
        scripts.owned(scriptId, ownerId);
        return read(store, scriptId, name);
    }

    /** For the runner, which already checked who owns the script. */
    public static Optional<byte[]> read(AutomationStore store, String scriptId, String name) {
        if (name == null || !name.equals(cleanName(name))) return Optional.empty();
        return store.read(key(scriptId, name));
    }

    public boolean exists(String scriptId, String name) {
        return index(scriptId).stream().anyMatch(i -> i.name().equals(name));
    }

    /** No folders, no characters Windows can't have in a file name. */
    static String cleanName(String raw) {
        if (raw == null) return "";
        String n = raw.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1);
        n = n.replaceAll("[\\p{Cntrl}:*?\"<>|]", "").trim();
        while (n.startsWith(".")) n = n.substring(1);
        if (n.length() > 120) {
            int dot = n.lastIndexOf('.');
            String ext = dot > 0 && n.length() - dot <= 10 ? n.substring(dot) : "";
            n = n.substring(0, 120 - ext.length()) + ext;
        }
        return n;
    }

    private void deleteAll(String scriptId) {
        store.deleteFolder(FOLDER + "/" + scriptId);
        store.delete(FOLDER + "/" + scriptId + ".json");
    }

    private synchronized void copyAll(AutomationScript from, AutomationScript to) {
        List<Info> list = index(from.id);
        for (Info i : list) store.read(key(from.id, i.name())).ifPresent(b -> store.save(key(to.id, i.name()), b));
        if (!list.isEmpty()) writeIndex(to.id, list);
    }

    private List<Info> index(String scriptId) {
        try {
            Optional<byte[]> raw = store.read(FOLDER + "/" + scriptId + ".json");
            List<Info> list = raw.isEmpty() ? new ArrayList<>() : new ArrayList<>(mapper.readValue(raw.get(), LIST));
            list.sort(Comparator.comparing(Info::name, String.CASE_INSENSITIVE_ORDER));
            return list;
        } catch (IOException e) {
            throw new IllegalStateException("Could not read the list of test files", e);
        }
    }

    private void writeIndex(String scriptId, List<Info> list) {
        try {
            store.save(FOLDER + "/" + scriptId + ".json", mapper.writeValueAsBytes(list));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not save the list of test files", e);
        }
    }

    private static String key(String scriptId, String name) {
        return FOLDER + "/" + scriptId + "/" + name;
    }

    static String megabytes(long bytes) {
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0);
    }
}
