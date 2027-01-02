package com.gestao.financeiro.security;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.entity.TokenAssistente;
import com.gestao.financeiro.repository.TokenAssistenteRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Filtro de autenticação dedicado para tokens da Ponte Segura do Assistente (Sete).
 * - Reconhece apenas tokens com prefixo "gf_ag_" (Authorization: Bearer gf_ag_... ou X-Agent-Token).
 * - Valida hash SHA-256 no banco, expiração e revogação.
 * - Atribui EXCLUSIVAMENTE ROLE_ASSISTANT_LIMITED + escopos mínimos (nunca permissões de escrita financeira).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AgentTokenAuthenticationFilter extends OncePerRequestFilter {

    public static final String TOKEN_PREFIX = "gf_ag_";
    public static final String ROLE_ASSISTANT_LIMITED = "ROLE_ASSISTANT_LIMITED";

    private final TokenAssistenteRepository tokenRepository;
    private final AgentRateLimiter rateLimiter;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String rawToken = extractAgentToken(request);
        if (rawToken == null) {
            filterChain.doFilter(request, response);
            return;
        }

        String hash = sha256(rawToken);
        Optional<TokenAssistente> opt = tokenRepository.findByTokenHash(hash);
        if (opt.isEmpty() || !opt.get().isValidoAgora()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write("{\"errors\":[{\"code\":\"INVALID_AGENT_TOKEN\",\"message\":\"Token do assistente inválido, expirado ou revogado.\"}]}");
            return;
        }

        TokenAssistente token = opt.get();
        if (!rateLimiter.allow(token.getId())) {
            response.setStatus(429);
            response.setContentType("application/json");
            response.getWriter().write("{\"errors\":[{\"code\":\"RATE_LIMIT_EXCEEDED\",\"message\":\"Limite de requisições por minuto excedido para este token.\"}]}");
            return;
        }
        List<SimpleGrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority(ROLE_ASSISTANT_LIMITED));
        if (token.getEscopos() != null) {
            for (String s : token.getEscopos().split(",")) {
                String clean = s.trim();
                if (!clean.isEmpty()) {
                    authorities.add(new SimpleGrantedAuthority("SCOPE_" + clean));
                }
            }
        }

        AuthPrincipal principal = new AuthPrincipal(
                token.getId(),
                "agente:" + token.getPrefixoToken(),
                "ASSISTANT_LIMITED",
                token.getTenantId()
        );
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(principal, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(auth);

        // Registra telemetria leve de último uso
        try {
            token.setUltimoUsoEm(LocalDateTime.now());
            token.setUltimoIp(request.getRemoteAddr());
            tokenRepository.save(token);
        } catch (Exception ignored) {}

        try {
            TenantContext.setTenantId(token.getTenantId());
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private String extractAgentToken(HttpServletRequest request) {
        String header = request.getHeader("X-Agent-Token");
        if (header != null && header.trim().startsWith(TOKEN_PREFIX)) {
            return header.trim();
        }
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            String candidate = auth.substring(7).trim();
            if (candidate.startsWith(TOKEN_PREFIX)) {
                return candidate;
            }
        }
        return null;
    }

    public static String sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 indisponível", e);
        }
    }
}
