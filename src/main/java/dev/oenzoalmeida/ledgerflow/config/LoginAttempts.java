package dev.oenzoalmeida.ledgerflow.config;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/** Limite simples de tentativas de login por IP e e-mail, em memoria (instancia unica). */
public class LoginAttempts {
    private final int max;
    private final Duration window;
    private final ConcurrentHashMap<String, Deque<Instant>> fails = new ConcurrentHashMap<>();

    public LoginAttempts(int max, Duration window) { this.max = max; this.window = window; }

    public boolean blocked(String key) {
        Deque<Instant> d = fails.get(key);
        if (d == null) return false;
        synchronized (d) { prune(d); return d.size() >= max; }
    }
    public void fail(String key) {
        Deque<Instant> d = fails.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (d) { prune(d); d.add(Instant.now()); }
    }
    public void clear(String key) { fails.remove(key); }
    private void prune(Deque<Instant> d) { Instant cut = Instant.now().minus(window); while (!d.isEmpty() && d.peekFirst().isBefore(cut)) d.pollFirst(); }

    public static String key(String ip, String email) { return ip + "|" + (email == null ? "" : email.trim().toLowerCase()); }
}
