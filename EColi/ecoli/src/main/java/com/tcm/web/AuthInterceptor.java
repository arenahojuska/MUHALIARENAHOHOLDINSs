package com.tcm.web;

import com.tcm.model.User;
import com.tcm.service.SessionService;
import com.tcm.service.UserService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

/**
 * Runs before every /api call (except sign-in): finds the session cookie, looks up the user, and puts
 * them on the request as "user". Without a valid session the call is refused with 401.
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String USER = "user";
    public static final String TOKEN = "sessionToken";

    private final SessionService sessions;
    private final UserService users;

    public AuthInterceptor(SessionService sessions, UserService users) {
        this.sessions = sessions;
        this.users = users;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String token = token(request);
        User user = users.byId(sessions.resolve(token)).orElse(null);
        if (user == null) {
            response.setStatus(401);
            response.setContentType("application/json");
            response.getOutputStream().write("{\"error\":\"Please sign in.\"}".getBytes(StandardCharsets.UTF_8));
            return false;
        }
        request.setAttribute(USER, user);
        request.setAttribute(TOKEN, token);
        return true;
    }

    static String token(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie c : cookies) if (SessionService.COOKIE.equals(c.getName())) return c.getValue();
        return null;
    }
}
