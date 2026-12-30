package com.genshin.kb.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * W4 P0 够用版安全护栏（§10 / §9.1）：
 * 1) 统一安全响应头；2) /api/v1/admin/** 管理令牌保护（fail-closed）；
 * 3) /api/v1/chat/stream 每客户端 30 req/min 滑动窗口限流。
 * 限流与令牌校验均为单实例内存态；P1 多副本部署时应上移到网关或 Redis。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ApiGuardFilter extends OncePerRequestFilter {
    private static final long WINDOW_MS = 60_000L;
    private static final int MAX_TRACKED_CLIENTS = 10_000;

    private final String adminToken;
    private final int rateLimitPerMinute;
    private final Map<String, ArrayDeque<Long>> requestWindows = new ConcurrentHashMap<>();

    public ApiGuardFilter(
            @Value("${app.kb.security.admin-token:}") String adminToken,
            @Value("${app.kb.security.rate-limit-per-minute:30}") int rateLimitPerMinute) {
        this.adminToken = adminToken == null ? "" : adminToken.trim();
        this.rateLimitPerMinute = Math.max(1, rateLimitPerMinute);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        if (path.startsWith("/api/")) {
            response.setHeader("Cache-Control", "no-store");
        }

        if (path.startsWith("/api/v1/admin/")) {
            if (!checkAdmin(request, response)) {
                return;
            }
        } else if (path.equals("/api/v1/chat/stream") && "POST".equalsIgnoreCase(request.getMethod())) {
            if (!allowRateLimit(request, response)) {
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private boolean checkAdmin(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (adminToken.isEmpty()) {
            writeError(response, HttpStatus.SERVICE_UNAVAILABLE.value(),
                    "admin endpoint disabled: set KB_ADMIN_TOKEN");
            return false;
        }
        String provided = extractToken(request);
        byte[] expected = adminToken.getBytes(StandardCharsets.UTF_8);
        byte[] actual = provided == null ? new byte[0] : provided.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            writeError(response, HttpStatus.FORBIDDEN.value(), "invalid admin token");
            return false;
        }
        return true;
    }

    private static String extractToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return auth.substring(7).trim();
        }
        return request.getHeader("X-Admin-Token");
    }

    private boolean allowRateLimit(HttpServletRequest request, HttpServletResponse response) throws IOException {
        long now = System.currentTimeMillis();
        String client = clientIp(request);
        ArrayDeque<Long> hits = requestWindows.computeIfAbsent(client, ignored -> new ArrayDeque<>());
        synchronized (hits) {
            while (!hits.isEmpty() && now - hits.peekFirst() >= WINDOW_MS) {
                hits.pollFirst();
            }
            if (hits.size() >= rateLimitPerMinute) {
                response.setHeader("Retry-After", "60");
                writeError(response, HttpStatus.TOO_MANY_REQUESTS.value(),
                        "rate limit exceeded: " + rateLimitPerMinute + " req/min");
                return false;
            }
            hits.addLast(now);
        }
        if (requestWindows.size() > MAX_TRACKED_CLIENTS) {
            requestWindows.entrySet().removeIf(entry -> {
                synchronized (entry.getValue()) {
                    return entry.getValue().isEmpty();
                }
            });
        }
        return true;
    }

    /** 不信任客户端自带 X-Forwarded-For，避免伪造 IP 绕过限流；经可信反代时由网关层另做限流。 */
    private static String clientIp(HttpServletRequest request) {
        return request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
    }

    private static void writeError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}
