package com.gestao.financeiro.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Rate limiter leve em memória (janela fixa de 60s) para tokens da Ponte do Assistente (Sete).
 * Sem dependências externas e com consumo mínimo de RAM (adequado à Oracle E2.1.Micro).
 */
@Component
public class AgentRateLimiter {

    private static final long WINDOW_MS = 60_000L;
    private static final int MAX_TRACKED_TOKENS = 256;

    private final int maxRequestsPerMinute;
    private final ConcurrentHashMap<Long, WindowCounter> counters = new ConcurrentHashMap<>();

    public AgentRateLimiter(@Value("${app.agente.rate-limit-per-minute:60}") int maxRequestsPerMinute) {
        this.maxRequestsPerMinute = Math.max(1, maxRequestsPerMinute);
    }

    public boolean allow(Long tokenId) {
        if (tokenId == null) return false;
        long now = System.currentTimeMillis();

        if (counters.size() > MAX_TRACKED_TOKENS) {
            counters.entrySet().removeIf(e -> now - e.getValue().windowStartMs >= WINDOW_MS * 2);
        }

        WindowCounter counter = counters.compute(tokenId, (id, existing) -> {
            if (existing == null || now - existing.windowStartMs >= WINDOW_MS) {
                return new WindowCounter(now, new AtomicInteger(0));
            }
            return existing;
        });

        return counter.count.incrementAndGet() <= maxRequestsPerMinute;
    }

    public int getMaxRequestsPerMinute() {
        return maxRequestsPerMinute;
    }

    private record WindowCounter(long windowStartMs, AtomicInteger count) {}
}
