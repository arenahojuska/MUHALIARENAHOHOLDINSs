package com.tcm.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.model.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.IOException;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * The five accounts. They live in data/users.json, which is created on first start with the five
 * people below and the temporary password from application.properties (tcm.initial-password).
 * Everyone must choose their own password at first sign-in.
 *
 * To change a name or email: stop the app, edit data/users.json, start the app.
 * To reset a forgotten password: stop the app, set that user's "passwordHash" to null in
 * data/users.json, start the app. They can then sign in with the temporary password again.
 */
@Service
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    /** The five accounts created on first start. Names and emails can be changed in data/users.json. */
    static final List<User> DEFAULT_USERS = List.of(
            new User("u1", "Arenaho Muhali", "arenaho.muhali@testflow.local", "Test Analyst"),
            new User("u2", "John Smith", "john.smith@testflow.local", "Test Analyst"),
            new User("u3", "Maria Doe", "maria.doe@testflow.local", "Test Analyst"),
            new User("u4", "Thabo Nkosi", "thabo.nkosi@testflow.local", "Test Analyst"),
            new User("u5", "Priya Naidoo", "priya.naidoo@testflow.local", "Test Analyst"));

    /** Before the app was called TestFlow, the emails ended in @qis.local and the temporary password was this. */
    static final String OLD_DOMAIN = "@qis.local";
    static final String DOMAIN = "@testflow.local";
    static final String OLD_TEMP_PASSWORD = "Welcome@QIS1";

    private static final int ITERATIONS = 120_000;
    private static final int MAX_FAILURES = 5;
    private static final Duration LOCKOUT = Duration.ofMinutes(5);
    private static final int MIN_PASSWORD_LENGTH = 8;

    private final Map<String, User> users = new LinkedHashMap<>();
    private final Map<String, Deque<Instant>> failures = new HashMap<>();
    private final ObjectMapper mapper;
    private final Path file;
    private final String initialPassword;
    private final SecureRandom random = new SecureRandom();

    public UserService(ObjectMapper mapper, @Value("${tcm.data-dir:data}") String dataDir,
                       @Value("${tcm.initial-password:Welcome@TestFlow1}") String initialPassword) {
        this.mapper = mapper;
        this.file = Paths.get(dataDir).toAbsolutePath().resolve("users.json");
        this.initialPassword = initialPassword;
        load();
    }

    /** The account that suites uploaded before sign-in existed are given to (Arenaho Muhali). */
    public String firstUserId() {
        return users.keySet().iterator().next();
    }

    public synchronized Optional<User> byId(String id) {
        return Optional.ofNullable(id == null ? null : users.get(id));
    }

    public synchronized List<User> all() {
        return new ArrayList<>(users.values());
    }

    /** Checks the email and password. Locks the email for 5 minutes after 5 wrong passwords. */
    public synchronized User authenticate(String email, String password) {
        String typed = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        // The old @qis.local addresses still work
        String key = typed.endsWith(OLD_DOMAIN) ? typed.substring(0, typed.length() - OLD_DOMAIN.length()) + DOMAIN : typed;
        Deque<Instant> recent = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
        Instant now = Instant.now();
        while (!recent.isEmpty() && recent.peekFirst().isBefore(now.minus(LOCKOUT))) recent.pollFirst();
        if (recent.size() >= MAX_FAILURES) {
            long mins = Math.max(1, Duration.between(now, recent.peekFirst().plus(LOCKOUT)).toMinutes() + 1);
            throw new AuthException(429, "Too many wrong passwords. Try again in " + mins + " minute" + (mins == 1 ? "" : "s") + ".");
        }
        User user = users.values().stream().filter(u -> u.getEmail().equalsIgnoreCase(key)).findFirst().orElse(null);
        if (user == null || password == null || !matches(user, password)) {
            recent.addLast(now);
            throw new AuthException(401, "Wrong email or password.");
        }
        recent.clear();
        user.setLastLoginAt(now);
        save();
        return user;
    }

    public synchronized User changePassword(String userId, String current, String next) {
        User user = byId(userId).orElseThrow(() -> new AuthException(401, "Please sign in."));
        if (current == null || !matches(user, current)) throw new IllegalArgumentException("Your current password isn't right.");
        if (next == null || next.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("Use at least " + MIN_PASSWORD_LENGTH + " characters for your new password.");
        }
        if (!next.matches(".*[A-Za-z].*") || !next.matches(".*\\d.*")) {
            throw new IllegalArgumentException("Use at least one letter and one number in your new password.");
        }
        if (next.equals(current)) throw new IllegalArgumentException("Choose a password different from your current one.");
        if (next.equals(initialPassword) || next.equals(OLD_TEMP_PASSWORD)) {
            throw new IllegalArgumentException("Choose your own password, not the temporary one.");
        }
        setPassword(user, next);
        user.setMustChangePassword(false);
        save();
        return user;
    }

    public synchronized User updateProfile(String userId, String name, String jobTitle) {
        User user = byId(userId).orElseThrow(() -> new AuthException(401, "Please sign in."));
        if (name != null) {
            if (name.isBlank()) throw new IllegalArgumentException("Enter your name.");
            user.setName(name.trim());
        }
        if (jobTitle != null) user.setJobTitle(jobTitle.isBlank() ? null : jobTitle.trim());
        save();
        return user;
    }

    // ------------------------------------------------------------------ passwords

    private void setPassword(User user, String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        user.setSalt(Base64.getEncoder().encodeToString(salt));
        user.setIterations(ITERATIONS);
        user.setPasswordHash(Base64.getEncoder().encodeToString(hash(password, salt, ITERATIONS)));
    }

    private boolean matches(User user, String password) {
        if (user.getPasswordHash() == null || user.getSalt() == null) return false;
        byte[] expected = Base64.getDecoder().decode(user.getPasswordHash());
        byte[] actual = hash(password, Base64.getDecoder().decode(user.getSalt()), user.getIterations());
        return MessageDigest.isEqual(expected, actual);
    }

    private static byte[] hash(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Password hashing is not available", e);
        }
    }

    // ------------------------------------------------------------------ persistence

    private void load() {
        List<User> list = null;
        if (Files.exists(file)) {
            try {
                list = mapper.readValue(file.toFile(), new TypeReference<List<User>>() {});
            } catch (IOException e) {
                throw new IllegalStateException("Could not read " + file + ": " + e.getMessage(), e);
            }
        }
        if (list == null || list.isEmpty()) {
            list = new ArrayList<>();
            for (User d : DEFAULT_USERS) list.add(new User(d.getId(), d.getName(), d.getEmail(), d.getJobTitle()));
            log.info("Created the five AJM Holdings accounts in {}", file);
        }
        boolean changed = false;
        for (User u : list) {
            if (u.getPasswordHash() == null) {
                setPassword(u, initialPassword);
                u.setMustChangePassword(true);
                changed = true;
            }
            // Renamed from QIS to TestFlow: new email domain, and the new temporary password for anyone
            // who hasn't chosen their own yet. Passwords people chose themselves are kept.
            if (u.getEmail() != null && u.getEmail().toLowerCase(Locale.ROOT).endsWith(OLD_DOMAIN)) {
                u.setEmail(u.getEmail().substring(0, u.getEmail().length() - OLD_DOMAIN.length()) + DOMAIN);
                changed = true;
            }
            if (u.isMustChangePassword() && !initialPassword.equals(OLD_TEMP_PASSWORD) && matches(u, OLD_TEMP_PASSWORD)) {
                setPassword(u, initialPassword);
                changed = true;
            }
            users.put(u.getId(), u);
        }
        if (changed || !Files.exists(file)) save();
    }

    private synchronized void save() {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling("users.json.tmp");
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), new ArrayList<>(users.values()));
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.error("Could not save {}: {}", file, e.getMessage());
        }
    }
}
