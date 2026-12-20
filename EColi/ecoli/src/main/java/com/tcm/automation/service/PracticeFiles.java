package com.tcm.automation.service;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/** The sample files on the practice site, which Upload File picks from in Phase 1. */
@Component
public class PracticeFiles {

    private static final String FOLDER = "classpath:/static/practice/files/";

    private final PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

    public List<String> names() {
        List<String> out = new ArrayList<>();
        try {
            for (Resource r : resolver.getResources(FOLDER + "*")) {
                if (r.isReadable() && r.getFilename() != null) out.add(r.getFilename());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not list the practice files", e);
        }
        Collections.sort(out);
        return out;
    }

    public Optional<byte[]> read(String name) {
        if (name == null || !names().contains(name)) return Optional.empty();
        try (var in = resolver.getResource(FOLDER + name).getInputStream()) {
            return Optional.of(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + name, e);
        }
    }
}
