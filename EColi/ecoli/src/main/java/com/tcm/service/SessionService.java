package com.tcm.service;

import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Signed-in sessions, kept in memory: a random token (stored in the browser as an HttpOnly cookie)
 * mapped to a user. A session ends after 12 hours without use, on sign out, or when the app restarts.
 */
@Service
public class SessionService {

    public static final String COOKIE = "QIS_SESSION";
    public static final Duration IDLE_LIMIT = Duration.ofHours(12);

    private record Session(String userId, Instant lastSeen) {}

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public String create(String userId) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.put(token, new Session(userId, Instant.now()));
        return token;
    }

    /** The user id for a token, or null if the session doesn't exist or has expired. Refreshes the timer. */
    public String resolve(String token) {
        if (token == null || token.isBlank()) return null;
        Session s = sessions.get(token);
        if (s == null) return null;
        Instant now = Instant.now();
        if (s.lastSeen().plus(IDLE_LIMIT).isBefore(now)) {
            sessions.remove(token);
            return null;
        }
        sessions.put(token, new Session(s.userId(), now));
        return s.userId();
    }

    public void end(String token) {
        if (token != null) sessions.remove(token);
    }

    /** Signs a user out everywhere except the given session (used after a password change). */
    public void endOthers(String userId, String keepToken) {
        sessions.entrySet().removeIf(e -> e.getValue().userId().equals(userId) && !e.getKey().equals(keepToken));
    }
}
