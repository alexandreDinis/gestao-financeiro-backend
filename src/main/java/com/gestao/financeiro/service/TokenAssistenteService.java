package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.entity.TokenAssistente;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.exception.ResourceNotFoundException;
import com.gestao.financeiro.repository.TokenAssistenteRepository;
import com.gestao.financeiro.security.AgentTokenAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TokenAssistenteService {

    public static final Set<String> ESCOPOS_PERMITIDOS = Set.of(
            "SYNC_DISPARAR",
            "INBOX_IMPORTAR",
            "INBOX_LER",
            "INBOX_SUGERIR",
            "INBOX_PREPARAR_LOTE",
            "RESUMO_LER",
            "SALDOS_LER",
            "LANCAMENTOS_LER",
            "RECORRENCIAS_LER",
            "METAS_LER",
            "SAUDE_LER"
    );

    public record CriarTokenRequest(
            String nome,
            List<String> escopos,
            Integer diasValidade
    ) {}

    public record TokenCriadoResponse(
            Long id,
            String nome,
            String prefixoToken,
            String tokenPuroExibirUmaVez,
            List<String> escopos,
            LocalDateTime expiraEm
    ) {}

    public record TokenResumoResponse(
            Long id,
            String nome,
            String prefixoToken,
            List<String> escopos,
            Boolean ativo,
            LocalDateTime expiraEm,
            LocalDateTime ultimoUsoEm,
            String ultimoIp,
            LocalDateTime revogadoEm,
            LocalDateTime criadoEm
    ) {}

    private final TokenAssistenteRepository tokenRepository;
    private final AuditoriaService auditoriaService;
    private final SecureRandom secureRandom = new SecureRandom();

    public List<TokenResumoResponse> listar() {
        Long tenantId = requireTenant();
        return tokenRepository.findByTenantIdOrderByAtivoDescCreatedAtDesc(tenantId)
                .stream()
                .map(this::toResumo)
                .toList();
    }

    @Transactional
    public TokenCriadoResponse criar(CriarTokenRequest req) {
        Long tenantId = requireTenant();
        String nome = (req.nome() != null && !req.nome().isBlank()) ? req.nome().trim() : "Assistente Sete";

        List<String> escoposFiltrados = (req.escopos() == null || req.escopos().isEmpty())
                ? new ArrayList<>(ESCOPOS_PERMITIDOS)
                : req.escopos().stream()
                        .map(s -> s.trim().toUpperCase(Locale.ROOT))
                        .filter(ESCOPOS_PERMITIDOS::contains)
                        .distinct()
                        .toList();

        if (escoposFiltrados.isEmpty()) {
            throw new BusinessException("Selecione ao menos um escopo permitido: " + ESCOPOS_PERMITIDOS);
        }

        byte[] randomBytes = new byte[24];
        secureRandom.nextBytes(randomBytes);
        String rawToken = AgentTokenAuthenticationFilter.TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String prefixo = rawToken.substring(0, Math.min(12, rawToken.length()));
        String hash = AgentTokenAuthenticationFilter.sha256(rawToken);

        LocalDateTime expiraEm = (req.diasValidade() != null && req.diasValidade() > 0)
                ? LocalDateTime.now().plusDays(req.diasValidade())
                : null;

        TokenAssistente entity = TokenAssistente.builder()
                .nome(nome)
                .prefixoToken(prefixo)
                .tokenHash(hash)
                .escopos(String.join(",", escoposFiltrados))
                .ativo(true)
                .expiraEm(expiraEm)
                .build();
        entity.setTenantId(tenantId);
        entity = tokenRepository.save(entity);

        auditoriaService.registrar("TOKEN_ASSISTENTE_CRIADO", "USUARIO", "TOKEN_ASSISTENTE", entity.getId(),
                "prefixo=" + prefixo + " escopos=" + entity.getEscopos());

        return new TokenCriadoResponse(entity.getId(), entity.getNome(), prefixo, rawToken, escoposFiltrados, expiraEm);
    }

    @Transactional
    public void revogar(Long id) {
        Long tenantId = requireTenant();
        TokenAssistente t = tokenRepository.findById(id)
                .filter(x -> tenantId.equals(x.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("Token do assistente", id));
        t.setAtivo(false);
        t.setRevogadoEm(LocalDateTime.now());
        tokenRepository.save(t);

        auditoriaService.registrar("TOKEN_ASSISTENTE_REVOGADO", "USUARIO", "TOKEN_ASSISTENTE", t.getId(),
                "prefixo=" + t.getPrefixoToken() + " revogado imediatamente");
    }

    private Long requireTenant() {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) throw new BusinessException("Tenant não identificado no contexto.");
        return tenantId;
    }

    private TokenResumoResponse toResumo(TokenAssistente t) {
        List<String> escopos = t.getEscopos() == null ? List.of() : Arrays.asList(t.getEscopos().split(","));
        return new TokenResumoResponse(
                t.getId(), t.getNome(), t.getPrefixoToken(), escopos,
                t.getAtivo(), t.getExpiraEm(), t.getUltimoUsoEm(), t.getUltimoIp(),
                t.getRevogadoEm(), t.getCreatedAt()
        );
    }
}
