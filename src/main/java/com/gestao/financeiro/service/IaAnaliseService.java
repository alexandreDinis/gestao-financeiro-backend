package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.entity.AnaliseIa;
import com.gestao.financeiro.entity.ProvedorIaConfig;
import com.gestao.financeiro.entity.enums.ProvedorIa;
import com.gestao.financeiro.entity.enums.TipoAnaliseIa;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.exception.ResourceNotFoundException;
import com.gestao.financeiro.integration.ia.IaProviderGateway;
import com.gestao.financeiro.repository.AnaliseIaRepository;
import com.gestao.financeiro.repository.ProvedorIaConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class IaAnaliseService {

    public record IaConfigRequest(
            ProvedorIa provedor,
            String modelo,
            String baseUrl,
            String chaveEnvRef,
            Boolean ativo,
            Integer limiteMensalChamadas
    ) {}

    public record IaConfigResponse(
            Long id,
            ProvedorIa provedor,
            String modelo,
            String baseUrl,
            String chaveEnvRef,
            boolean chaveConfiguradaNoAmbiente,
            Boolean ativo,
            Boolean padrao,
            Integer limiteMensalChamadas,
            long chamadasNoMes
    ) {}

    public record CriarAnaliseIaRequest(
            TipoAnaliseIa tipo,
            String referenciaPeriodo,
            String pergunta,
            ProvedorIa provedorOverride
    ) {}

    public record AnaliseIaResponse(
            Long id,
            TipoAnaliseIa tipo,
            String referenciaPeriodo,
            String pergunta,
            String contextoResumoJson,
            String resposta,
            ProvedorIa provedor,
            String modelo,
            Integer tokensEntrada,
            Integer tokensSaida,
            Long duracaoMs,
            LocalDateTime criadoEm
    ) {}

    private final ProvedorIaConfigRepository configRepository;
    private final AnaliseIaRepository analiseRepository;
    private final ContextoIaBuilder contextoBuilder;
    private final IaProviderGateway gateway;
    private final AuditoriaService auditoriaService;

    public IaConfigResponse obterConfig() {
        Long tenantId = requireTenant();
        long usadasMes = analiseRepository.countByTenantIdAndCreatedAtAfter(
                tenantId, LocalDate.now().withDayOfMonth(1).atStartOfDay()
        );
        ProvedorIaConfig cfg = configRepository.findFirstByTenantIdAndPadraoTrueAndAtivoTrue(tenantId)
                .orElseGet(() -> {
                    ProvedorIaConfig def = ProvedorIaConfig.builder()
                            .provedor(ProvedorIa.MUSE)
                            .modelo("muse-default")
                            .chaveEnvRef("IA_MUSE_API_KEY")
                            .ativo(true)
                            .padrao(true)
                            .limiteMensalChamadas(100)
                            .build();
                    def.setTenantId(tenantId);
                    return def;
                });

        return toConfigResponse(cfg, usadasMes);
    }

    @Transactional
    public IaConfigResponse salvarConfig(IaConfigRequest req) {
        Long tenantId = requireTenant();
        ProvedorIa prov = req.provedor() != null ? req.provedor() : ProvedorIa.MUSE;
        String envRef = (req.chaveEnvRef() != null && !req.chaveEnvRef().isBlank())
                ? req.chaveEnvRef().trim()
                : gateway.defaultEnvRef(prov);
        gateway.validarEnvRefPermitida(envRef);

        String modelo = (req.modelo() != null && !req.modelo().isBlank())
                ? req.modelo().trim()
                : defaultModelo(prov);

        List<ProvedorIaConfig> existentes = configRepository.findByTenantIdOrderByPadraoDescIdDesc(tenantId);
        ProvedorIaConfig cfg = existentes.isEmpty() ? new ProvedorIaConfig() : existentes.get(0);
        cfg.setTenantId(tenantId);
        cfg.setProvedor(prov);
        cfg.setModelo(modelo);
        cfg.setBaseUrl(req.baseUrl() != null && !req.baseUrl().isBlank() ? req.baseUrl().trim() : null);
        cfg.setChaveEnvRef(envRef);
        cfg.setAtivo(req.ativo() != null ? req.ativo() : true);
        cfg.setPadrao(true);
        cfg.setLimiteMensalChamadas(req.limiteMensalChamadas() != null && req.limiteMensalChamadas() > 0
                ? req.limiteMensalChamadas() : 100);

        cfg = configRepository.save(cfg);
        auditoriaService.registrar("IA_CONFIG_ALTERADA", "USUARIO", "PROVEDOR_IA", cfg.getId(),
                "provedor=" + prov + " modelo=" + modelo);

        long usadasMes = analiseRepository.countByTenantIdAndCreatedAtAfter(
                tenantId, LocalDate.now().withDayOfMonth(1).atStartOfDay()
        );
        return toConfigResponse(cfg, usadasMes);
    }

    @Transactional
    public AnaliseIaResponse gerarAnalise(CriarAnaliseIaRequest req) {
        Long tenantId = requireTenant();
        if (req.pergunta() == null || req.pergunta().isBlank()) {
            throw new BusinessException("Digite uma pergunta ou escolha um atalho de análise.");
        }

        IaConfigResponse cfg = obterConfig();
        if (!Boolean.TRUE.equals(cfg.ativo())) {
            throw new BusinessException("O módulo de IA está desativado nas configurações.");
        }
        if (cfg.chamadasNoMes() >= cfg.limiteMensalChamadas()) {
            throw new BusinessException("Limite mensal de chamadas de IA atingido (" + cfg.limiteMensalChamadas() + ").");
        }

        ProvedorIa provedorUsar = req.provedorOverride() != null ? req.provedorOverride() : cfg.provedor();
        String envRef = req.provedorOverride() != null ? gateway.defaultEnvRef(provedorUsar) : cfg.chaveEnvRef();
        String modeloUsar = req.provedorOverride() != null ? defaultModelo(provedorUsar) : cfg.modelo();
        TipoAnaliseIa tipo = req.tipo() != null ? req.tipo() : TipoAnaliseIa.GASTOS;

        String contextoJson = contextoBuilder.montarAgregadoJson(tipo, req.referenciaPeriodo());
        IaProviderGateway.IaCompletionResult result = gateway.gerarAnalise(
                provedorUsar, modeloUsar, cfg.baseUrl(), envRef, req.pergunta().trim(), contextoJson
        );

        AnaliseIa saved = AnaliseIa.builder()
                .tipo(tipo)
                .referenciaPeriodo(req.referenciaPeriodo())
                .pergunta(req.pergunta().trim())
                .contextoResumo(contextoJson)
                .resposta(result.resposta())
                .provedor(provedorUsar)
                .modelo(modeloUsar)
                .tokensEntrada(result.tokensEntrada())
                .tokensSaida(result.tokensSaida())
                .duracaoMs(result.duracaoMs())
                .build();
        saved.setTenantId(tenantId);
        saved = analiseRepository.save(saved);

        auditoriaService.registrar("IA_ANALISE_GERADA", "USUARIO", "ANALISE_IA", saved.getId(),
                "tipo=" + tipo + " provedor=" + provedorUsar);

        return toAnaliseResponse(saved);
    }

    public Page<AnaliseIaResponse> listarHistorico(Pageable pageable) {
        Long tenantId = requireTenant();
        return analiseRepository.findByTenantIdOrderByCreatedAtDesc(tenantId, pageable)
                .map(this::toAnaliseResponse);
    }

    @Transactional
    public void deletarAnalise(Long id) {
        Long tenantId = requireTenant();
        AnaliseIa a = analiseRepository.findById(id)
                .filter(x -> tenantId.equals(x.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("Análise IA", id));
        a.softDelete();
        analiseRepository.save(a);
    }

    private String defaultModelo(ProvedorIa p) {
        return switch (p) {
            case MUSE -> "muse-default";
            case CLAUDE -> "claude-sonnet-4-5";
            case GEMINI -> "gemini-2.5-pro";
            case OPENAI -> "gpt-4o";
            case OPENAI_COMPATIBLE -> "llama3.3:70b";
        };
    }

    private Long requireTenant() {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) throw new BusinessException("Tenant não identificado no contexto.");
        return tenantId;
    }

    private IaConfigResponse toConfigResponse(ProvedorIaConfig c, long chamadasMes) {
        return new IaConfigResponse(
                c.getId(),
                c.getProvedor(),
                c.getModelo(),
                c.getBaseUrl(),
                c.getChaveEnvRef(),
                gateway.isChaveConfigurada(c.getChaveEnvRef()),
                c.getAtivo(),
                c.getPadrao(),
                c.getLimiteMensalChamadas(),
                chamadasMes
        );
    }

    private AnaliseIaResponse toAnaliseResponse(AnaliseIa a) {
        return new AnaliseIaResponse(
                a.getId(),
                a.getTipo(),
                a.getReferenciaPeriodo(),
                a.getPergunta(),
                a.getContextoResumo(),
                a.getResposta(),
                a.getProvedor(),
                a.getModelo(),
                a.getTokensEntrada(),
                a.getTokensSaida(),
                a.getDuracaoMs(),
                a.getCreatedAt()
        );
    }
}
