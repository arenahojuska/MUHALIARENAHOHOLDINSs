package com.tcm.web;

import com.tcm.model.User;
import com.tcm.service.SessionService;
import com.tcm.service.SuiteService;
import com.tcm.service.UserService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;

/** Sign in, sign out, the signed-in user's profile, and changing their password. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserService users;
    private final SessionService sessions;
    private final SuiteService suites;
    /** True on a server reached over HTTPS: the browser then only sends the cookie over HTTPS. */
    private final boolean secureCookie;

    public AuthController(UserService users, SessionService sessions, SuiteService suites,
                          @Value("${tcm.secure-cookie:false}") boolean secureCookie) {
        this.users = users;
        this.sessions = sessions;
        this.suites = suites;
        this.secureCookie = secureCookie;
    }

    /** What the browser gets to know about a user (never the password hash). */
    public record Profile(String id, String name, String email, String jobTitle, String initials,
                          boolean mustChangePassword, Instant lastLoginAt) {
        static Profile of(User u) {
            return new Profile(u.getId(), u.getName(), u.getEmail(), u.getJobTitle(), u.initials(),
                    u.isMustChangePassword(), u.getLastLoginAt());
        }
    }

    public record Login(String email, String password) {}
    public record PasswordChange(String currentPassword, String newPassword) {}
    public record ProfileUpdate(String name, String jobTitle) {}

    @PostMapping("/login")
    public ResponseEntity<Profile> login(@RequestBody Login body) {
        User user = users.authenticate(body.email(), body.password());
        String token = sessions.create(user.getId());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie(token, SessionService.IDLE_LIMIT)).body(Profile.of(user));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestAttribute(AuthInterceptor.TOKEN) String token) {
        sessions.end(token);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    @GetMapping("/me")
    public Profile me(@RequestAttribute(AuthInterceptor.USER) User user) {
        return Profile.of(user);
    }

    @PatchMapping("/me")
    public Profile updateProfile(@RequestAttribute(AuthInterceptor.USER) User user, @RequestBody ProfileUpdate body) {
        return Profile.of(users.updateProfile(user.getId(), body.name(), body.jobTitle()));
    }

    @GetMapping("/stats")
    public SuiteService.Stats stats(@RequestAttribute(AuthInterceptor.USER) User user) {
        return suites.stats(user.getId(), user.getName());
    }

    /** Changes the password and signs this user out of any other browser. */
    @PostMapping("/password")
    public Profile changePassword(@RequestAttribute(AuthInterceptor.USER) User user,
                                  @RequestAttribute(AuthInterceptor.TOKEN) String token,
                                  @RequestBody PasswordChange body) {
        User updated = users.changePassword(user.getId(), body.currentPassword(), body.newPassword());
        sessions.endOthers(user.getId(), token);
        return Profile.of(updated);
    }

    /** HttpOnly so page scripts can't read it; SameSite=Strict so other sites can't use it. */
    private String cookie(String value, Duration maxAge) {
        return ResponseCookie.from(SessionService.COOKIE, value)
                .httpOnly(true).secure(secureCookie).sameSite("Strict").path("/").maxAge(maxAge).build().toString();
    }
}
