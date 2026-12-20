package com.tcm.automation.service;

import java.util.List;
import java.util.Optional;

/**
 * Where StepCraft keeps its files. Every file has a key, like "scripts/a1b2.json" or "runs/r1/shot-1.png".
 * All file access goes through here, so the files can move to S3 later without changing other code.
 */
public interface AutomationStore {

    /** Saves a file, replacing any file with this key. Readers never see a half-written file. */
    void save(String key, byte[] content);

    Optional<byte[]> read(String key);

    /** Deletes one file. Returns false if it wasn't there. */
    boolean delete(String key);

    /** Deletes every file under a folder, like "runs/r1". */
    void deleteFolder(String folder);

    /** The keys directly inside a folder (files only, sorted). */
    List<String> list(String folder);
}
