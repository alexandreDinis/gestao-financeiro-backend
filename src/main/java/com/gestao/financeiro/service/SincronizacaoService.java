package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.response.ImportacaoArquivoResponse;
import com.gestao.financeiro.dto.response.SincronizacaoExecucaoResponse;
import com.gestao.financeiro.entity.ConexaoExterna;
import com.gestao.financeiro.entity.ContaExternaVinculo;
import com.gestao.financeiro.entity.SincronizacaoExecucao;
import com.gestao.financeiro.entity.enums.*;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.exception.ConflictException;
import com.gestao.financeiro.exception.ExternalProviderException;
import com.gestao.financeiro.integration.parser.ImportedRawTransaction;
import com.gestao.financeiro.integration.parser.StagingNormalizer;
import com.gestao.financeiro.integration.pluggy.PluggyClient;
import com.gestao.financeiro.integration.pluggy.PluggyDtos;
import com.gestao.financeiro.repository.ConexaoExternaRepository;
import com.gestao.financeiro.repository.ContaExternaVinculoRepository;
import com.gestao.financeiro.repository.SincronizacaoExecucaoRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Orquestrador de sincronização do Meu Pluggy para a Caixa de Entrada (Staging).
 * - Trava concorrente atômica por conexão (409 Conflict).
 * - Respeita Data de Corte inicial e ignora contas sem vínculo interno.
 * - Reutiliza CaixaEntradaService.ingerirTransacoesBrutas (idempotência total + StagingMatchEngine).
 * - Consentimento expirado nunca entra em retry infinito: marca EXPIRADA e pausa sync automática.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SincronizacaoService {

    private final ConexaoExternaRepository conexaoRepository;
    private final ContaExternaVinculoRepository vinculoRepository;
    private final SincronizacaoExecucaoRepository execucaoRepository;
    private final ConexaoExternaService conexaoService;
    private final CaixaEntradaService caixaEntradaService;
    private final PluggyClient pluggyClient;
    private final AuditoriaService auditoriaService;

    @Transactional(readOnly = true)
    public Page<SincronizacaoExecucaoResponse> listarExecucoes(Long conexaoId, Pageable pageable) {
        ConexaoExterna conexao = conexaoService.findConexaoById(conexaoId);
        return execucaoRepository.findByConexaoIdOrderByInicioEmDesc(conexao.getId(), pageable)
                .map(this::toResponse);
    }

    @Transactional
    public SincronizacaoExecucaoResponse sincronizarConexao(Long conexaoId, Integer janelaDiasOpcional, OrigemSync origem) {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException("Tenant não identificado no contexto.");
        }

        ConexaoExterna conexao = conexaoService.findConexaoById(conexaoId);
        if (conexao.getStatus() == StatusConexao.REVOGADA) {
            throw new BusinessException("Esta conexão foi revogada e não pode ser sincronizada.");
        }
        if (conexao.getStatus() == StatusConexao.EXPIRADA && origem == OrigemSync.AGENDADA) {
            throw new BusinessException("Conexão expirada — aguardando renovação manual.");
        }

        if (execucaoRepository.existsByConexaoIdAndStatus(conexao.getId(), StatusSyncExecucao.RODANDO)) {
            throw new ConflictException("Já existe uma sincronização em andamento para esta conexão.");
        }

        SincronizacaoExecucao execucao = SincronizacaoExecucao.builder()
                .conexao(conexao)
                .inicioEm(LocalDateTime.now())
                .status(StatusSyncExecucao.RODANDO)
                .origem(origem != null ? origem : OrigemSync.MANUAL)
                .build();
        execucao.setTenantId(tenantId);

        try {
            execucao = execucaoRepository.saveAndFlush(execucao);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException("Já existe uma sincronização em andamento para esta conexão.");
        }

        int totalLidos = 0;
        int totalNovos = 0;
        int totalDuplicados = 0;
        int totalErros = 0;

        try {
            // 1. Verifica saúde/expiração do item no Pluggy
            PluggyDtos.PluggyItem itemRemoto = pluggyClient.buscarItem(conexao.getItemIdExterno());
            StatusConexao novoStatus = conexaoService.mapearStatusPluggy(itemRemoto.status(), itemRemoto.executionStatus());
            conexao.setStatus(novoStatus);
            conexao.setConsentimentoExpiraEm(itemRemoto.consentExpiresAt());
            conexao.setUltimoErroCodigo(itemRemoto.errorCode());
            conexao.setUltimoErroMensagem(itemRemoto.errorMessage());

            if (novoStatus == StatusConexao.EXPIRADA) {
                conexao.setSincronizacaoAutomatica(false);
                conexaoRepository.save(conexao);
                execucao.setStatus(StatusSyncExecucao.ERRO);
                execucao.setCodigoErro("CONSENTIMENTO_EXPIRADO");
                execucao.setMensagemErro("Consentimento expirado no Meu Pluggy. Renove a autorização para voltar a sincronizar.");
                execucao.setFimEm(LocalDateTime.now());
                execucaoRepository.save(execucao);
                auditoriaService.registrar("CONSENTIMENTO_EXPIRADO", origem.name(), "CONEXAO_EXTERNA", conexao.getId(),
                        "Sync automática pausada por expiração de consentimento.");
                return toResponse(execucao);
            }

            // 2. Atualiza descoberta de vínculos e filtra apenas os vinculados (sem vínculo NÃO importa)
            List<ContaExternaVinculo> vinculos = vinculoRepository.findByConexaoId(conexao.getId()).stream()
                    .filter(v -> Boolean.TRUE.equals(v.getAtivo())
                            && !Boolean.TRUE.equals(v.getIgnorar())
                            && (v.getContaInterna() != null || v.getCartaoInterno() != null))
                    .toList();

            if (vinculos.isEmpty()) {
                throw new BusinessException("Nenhuma conta/cartão interno vinculado nesta conexão. Mapeie os vínculos antes de sincronizar.");
            }

            LocalDate hoje = LocalDate.now();
            int janela = janelaDiasOpcional != null ? Math.min(Math.max(janelaDiasOpcional, 1), 365) : 30;
            LocalDate from = hoje.minusDays(janela);
            // Na sync agendada (ou quando janela padrão é usada), respeita a Data de Corte inicial
            if (janelaDiasOpcional == null && conexao.getDataCorteInicial() != null && from.isBefore(conexao.getDataCorteInicial())) {
                from = conexao.getDataCorteInicial();
            }

            for (ContaExternaVinculo vinculo : vinculos) {
                try {
                    boolean isCartao = vinculo.getCartaoInterno() != null;
                    List<PluggyDtos.PluggyTransaction> txs = pluggyClient.listarTransacoes(
                            vinculo.getContaExternaId(), from, hoje
                    );

                    List<ImportedRawTransaction> rawList = txs.stream()
                            .map(tx -> toImportedRaw(tx, isCartao))
                            .toList();

                    String alvoKey = isCartao
                            ? "CARTAO:" + vinculo.getCartaoInterno().getId()
                            : "CONTA:" + vinculo.getContaInterna().getId();

                    ImportacaoArquivoResponse res = caixaEntradaService.ingerirTransacoesBrutas(
                            tenantId,
                            ProvedorConexao.PLUGGY,
                            alvoKey,
                            vinculo.getContaInterna(),
                            vinculo.getCartaoInterno(),
                            conexao,
                            vinculo,
                            janelaDiasOpcional == null ? conexao.getDataCorteInicial() : null,
                            rawList
                    );

                    totalLidos += res.itensLidos();
                    totalNovos += res.itensNovos();
                    totalDuplicados += res.itensDuplicados();
                } catch (ExternalProviderException epe) {
                    if (epe.isConsentimentoExpirado()) {
                        throw epe;
                    }
                    totalErros++;
                    log.warn("[tenant={}] Erro parcial ao sincronizar vínculo id={}: {}", tenantId, vinculo.getId(), epe.getErrorCode());
                }
            }

            conexao.setUltimaSincronizacaoEm(LocalDateTime.now());
            conexao.setUltimoErroCodigo(null);
            conexao.setUltimoErroMensagem(null);
            conexaoRepository.save(conexao);

            execucao.setItensLidos(totalLidos);
            execucao.setItensNovos(totalNovos);
            execucao.setItensDuplicados(totalDuplicados);
            execucao.setItensErro(totalErros);
            execucao.setStatus(totalErros > 0 ? StatusSyncExecucao.PARCIAL : StatusSyncExecucao.SUCESSO);
            execucao.setFimEm(LocalDateTime.now());
            execucaoRepository.save(execucao);

            auditoriaService.registrar(
                    "SYNC_EXECUTADA",
                    origem.name(),
                    "CONEXAO_EXTERNA",
                    conexao.getId(),
                    String.format("status=%s lidos=%d novos=%d dup=%d erros=%d",
                            execucao.getStatus(), totalLidos, totalNovos, totalDuplicados, totalErros)
            );

            log.info("[tenant={}] Sync conexão id={} finalizada: status={} lidos={} novos={} dup={} erros={}",
                    tenantId, conexao.getId(), execucao.getStatus(), totalLidos, totalNovos, totalDuplicados, totalErros);

            return toResponse(execucao);

        } catch (ExternalProviderException epe) {
            if (epe.isConsentimentoExpirado()) {
                conexao.setStatus(StatusConexao.EXPIRADA);
                conexao.setSincronizacaoAutomatica(false);
            } else {
                conexao.setStatus(StatusConexao.ERRO);
            }
            conexao.setUltimoErroCodigo(epe.getErrorCode());
            conexao.setUltimoErroMensagem(epe.getMessage());
            conexaoRepository.save(conexao);

            execucao.setStatus(StatusSyncExecucao.ERRO);
            execucao.setCodigoErro(epe.getErrorCode());
            execucao.setMensagemErro(epe.getMessage());
            execucao.setFimEm(LocalDateTime.now());
            execucaoRepository.save(execucao);

            auditoriaService.registrar("SYNC_FALHA", origem.name(), "CONEXAO_EXTERNA", conexao.getId(),
                    "erro=" + epe.getErrorCode());
            throw epe;
        } catch (BusinessException be) {
            execucao.setStatus(StatusSyncExecucao.ERRO);
            execucao.setCodigoErro("BUSINESS_RULE");
            execucao.setMensagemErro(be.getMessage());
            execucao.setFimEm(LocalDateTime.now());
            execucaoRepository.save(execucao);
            throw be;
        }
    }

    private ImportedRawTransaction toImportedRaw(PluggyDtos.PluggyTransaction tx, boolean isCartao) {
        int[] parcela = (tx.installmentNumber() != null && tx.totalInstallments() != null && tx.totalInstallments() > 1)
                ? new int[]{tx.installmentNumber(), tx.totalInstallments()}
                : StagingNormalizer.detectarParcela(tx.description());

        TipoMovimentoImportado tipoMov = StagingNormalizer.inferirTipoMovimento(tx.description(), tx.amount(), isCartao);
        String idExt = (tx.id() != null && !tx.id().isBlank()) ? "PLUGGY:" + tx.id().trim() : null;
        String totalAmtJson = (tx.totalAmount() != null && tx.totalAmount().compareTo(java.math.BigDecimal.ZERO) > 0)
                ? ",\"totalAmount\":" + tx.totalAmount().toPlainString()
                : "";
        String resumo = "{\"fonte\":\"PLUGGY\",\"status\":\"" + safe(tx.status()) + "\",\"catExt\":\"" + safe(tx.category()) + "\"" + totalAmtJson + "}";

        return new ImportedRawTransaction(
                idExt,
                tx.date(),
                tx.description(),
                tx.amount(),
                tipoMov,
                parcela != null ? parcela[0] : null,
                parcela != null ? parcela[1] : null,
                resumo
        );
    }

    private String safe(String v) {
        return v == null ? "" : v.replace("\"", "'");
    }

    private SincronizacaoExecucaoResponse toResponse(SincronizacaoExecucao e) {
        return new SincronizacaoExecucaoResponse(
                e.getId(),
                e.getConexao().getId(),
                e.getInicioEm(),
                e.getFimEm(),
                e.getStatus(),
                e.getOrigem(),
                e.getItensLidos(),
                e.getItensNovos(),
                e.getItensDuplicados(),
                e.getItensErro(),
                e.getCodigoErro(),
                e.getMensagemErro()
        );
    }
}
