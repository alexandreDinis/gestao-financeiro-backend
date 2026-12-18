package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.request.AtualizarVinculoRequest;
import com.gestao.financeiro.dto.request.CriarConexaoRequest;
import com.gestao.financeiro.dto.response.ConexaoExternaResponse;
import com.gestao.financeiro.dto.response.ContaExternaVinculoResponse;
import com.gestao.financeiro.dto.response.PluggyStatusAmbienteResponse;
import com.gestao.financeiro.entity.CartaoCredito;
import com.gestao.financeiro.entity.ConexaoExterna;
import com.gestao.financeiro.entity.Conta;
import com.gestao.financeiro.entity.ContaExternaVinculo;
import com.gestao.financeiro.entity.enums.ProvedorConexao;
import com.gestao.financeiro.entity.enums.StatusConexao;
import com.gestao.financeiro.entity.enums.TipoVinculoExterno;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.exception.ResourceNotFoundException;
import com.gestao.financeiro.integration.pluggy.PluggyClient;
import com.gestao.financeiro.integration.pluggy.PluggyDtos;
import com.gestao.financeiro.repository.CartaoCreditoRepository;
import com.gestao.financeiro.repository.ConexaoExternaRepository;
import com.gestao.financeiro.repository.ContaExternaVinculoRepository;
import com.gestao.financeiro.repository.ContaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@Slf4j
public class ConexaoExternaService {

    private final ConexaoExternaRepository conexaoRepository;
    private final ContaExternaVinculoRepository vinculoRepository;
    private final ContaRepository contaRepository;
    private final CartaoCreditoRepository cartaoRepository;
    private final PluggyClient pluggyClient;
    private final AuditoriaService auditoriaService;

    public PluggyStatusAmbienteResponse statusAmbiente() {
        boolean configured = pluggyClient.isConfigurado();
        return new PluggyStatusAmbienteResponse(
                configured,
                configured ? "MEU_PLUGGY_ATIVO" : "AGUARDANDO_ENV"
        );
    }

    public Map<String, String> criarConnectToken(String itemIdOpcional) {
        requireTenant();
        String token = pluggyClient.criarConnectToken(itemIdOpcional);
        return Map.of("connectToken", token);
    }

    public List<ConexaoExternaResponse> listar() {
        Long tenantId = requireTenant();
        return conexaoRepository.findAll().stream()
                .filter(c -> tenantId.equals(c.getTenantId()))
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public ConexaoExternaResponse criar(CriarConexaoRequest request) {
        Long tenantId = requireTenant();
        ProvedorConexao provedor = request.provedor() != null ? request.provedor() : ProvedorConexao.PLUGGY;
        String itemId = request.itemIdExterno().trim();

        Optional<ConexaoExterna> existente = conexaoRepository
                .findByTenantIdAndProvedorAndItemIdExterno(tenantId, provedor, itemId);
        if (existente.isPresent() && existente.get().getStatus() != StatusConexao.REVOGADA) {
            throw new BusinessException("Esta conexão (Item ID) já está cadastrada no sistema.");
        }

        // Valida o Item ID direto no Pluggy (somente leitura)
        PluggyDtos.PluggyItem remote = pluggyClient.buscarItem(itemId);
        StatusConexao statusInicial = mapearStatusPluggy(remote.status(), remote.executionStatus());

        ConexaoExterna conexao = existente.orElseGet(() -> {
            ConexaoExterna c = new ConexaoExterna();
            c.setTenantId(tenantId);
            c.setProvedor(provedor);
            c.setItemIdExterno(itemId);
            return c;
        });

        conexao.setInstituicaoNome(remote.instituicaoNome());
        conexao.setInstituicaoLogoUrl(remote.instituicaoLogoUrl());
        conexao.setStatus(statusInicial);
        conexao.setConsentimentoExpiraEm(remote.consentExpiresAt());
        conexao.setDataCorteInicial(request.dataCorteInicial() != null
                ? request.dataCorteInicial()
                : LocalDate.now().withDayOfMonth(1));
        conexao.setSincronizacaoAutomatica(request.sincronizacaoAutomatica() != null
                ? request.sincronizacaoAutomatica()
                : true);
        conexao.setUltimoErroCodigo(remote.errorCode());
        conexao.setUltimoErroMensagem(remote.errorMessage());

        conexao = conexaoRepository.save(conexao);

        // Descobre automaticamente contas e cartões externos para o usuário vincular
        sincronizarContasExternas(conexao);

        auditoriaService.registrar(
                "CONEXAO_CRIADA",
                "USUARIO",
                "CONEXAO_EXTERNA",
                conexao.getId(),
                "Conexão Pluggy criada: status=" + conexao.getStatus()
        );

        log.info("[tenant={}] Conexão Pluggy cadastrada: id={} status={}", tenantId, conexao.getId(), conexao.getStatus());
        return toResponse(conexao);
    }

    @Transactional
    public void sincronizarContasExternas(ConexaoExterna conexao) {
        List<PluggyDtos.PluggyAccount> contasRemotas = pluggyClient.listarContas(conexao.getItemIdExterno());
        for (PluggyDtos.PluggyAccount acc : contasRemotas) {
            if (acc.id() == null || acc.id().isBlank()) continue;
            ContaExternaVinculo vinculo = vinculoRepository
                    .findByConexaoIdAndContaExternaId(conexao.getId(), acc.id())
                    .orElseGet(() -> {
                        ContaExternaVinculo v = ContaExternaVinculo.builder()
                                .conexao(conexao)
                                .contaExternaId(acc.id())
                                .tipo(mapearTipoVinculo(acc.type()))
                                .ignorar(false)
                                .ativo(true)
                                .build();
                        v.setTenantId(conexao.getTenantId());
                        return v;
                    });
            vinculo.setNomeExterno(acc.name());
            vinculo.setMascaraNumero(acc.number());
            vinculo.setMoeda(acc.currencyCode() != null ? acc.currencyCode() : "BRL");
            vinculo.setTipo(mapearTipoVinculo(acc.type()));
            vinculoRepository.save(vinculo);
        }
    }

    public List<ContaExternaVinculoResponse> listarVinculos(Long conexaoId) {
        ConexaoExterna conexao = findConexaoById(conexaoId);
        return vinculoRepository.findByConexaoId(conexao.getId()).stream()
                .map(this::toVinculoResponse)
                .toList();
    }

    @Transactional
    public ContaExternaVinculoResponse atualizarVinculo(Long conexaoId, Long vinculoId, AtualizarVinculoRequest req) {
        ConexaoExterna conexao = findConexaoById(conexaoId);
        ContaExternaVinculo vinculo = vinculoRepository.findById(vinculoId)
                .filter(v -> v.getConexao().getId().equals(conexao.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Vínculo de conta externa", vinculoId));

        if (Boolean.TRUE.equals(req.ignorar())) {
            vinculo.setIgnorar(true);
            vinculo.setContaInterna(null);
            vinculo.setCartaoInterno(null);
        } else {
            vinculo.setIgnorar(false);
            if (req.cartaoInternoId() != null) {
                CartaoCredito cartao = cartaoRepository.findById(req.cartaoInternoId())
                        .orElseThrow(() -> new ResourceNotFoundException("Cartão", req.cartaoInternoId()));
                vinculo.setCartaoInterno(cartao);
                vinculo.setContaInterna(null);
            } else if (req.contaInternaId() != null) {
                Conta conta = contaRepository.findById(req.contaInternaId())
                        .orElseThrow(() -> new ResourceNotFoundException("Conta", req.contaInternaId()));
                vinculo.setContaInterna(conta);
                vinculo.setCartaoInterno(null);
            } else {
                vinculo.setContaInterna(null);
                vinculo.setCartaoInterno(null);
            }
        }

        return toVinculoResponse(vinculoRepository.save(vinculo));
    }

    @Transactional
    public void revogar(Long conexaoId) {
        ConexaoExterna conexao = findConexaoById(conexaoId);
        conexao.setStatus(StatusConexao.REVOGADA);
        conexao.setSincronizacaoAutomatica(false);
        conexaoRepository.save(conexao);

        auditoriaService.registrar(
                "CONEXAO_REVOGADA",
                "USUARIO",
                "CONEXAO_EXTERNA",
                conexao.getId(),
                "Conexão revogada em 1 clique; histórico mantido."
        );
        log.info("[tenant={}] Conexão id={} revogada (histórico preservado).", conexao.getTenantId(), conexao.getId());
    }

    public ConexaoExterna findConexaoById(Long id) {
        Long tenantId = requireTenant();
        return conexaoRepository.findById(id)
                .filter(c -> tenantId.equals(c.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("Conexão externa", id));
    }

    public StatusConexao mapearStatusPluggy(String status, String executionStatus) {
        String s = status != null ? status.toUpperCase() : "";
        String e = executionStatus != null ? executionStatus.toUpperCase() : "";
        if (s.contains("LOGIN_ERROR") || s.contains("OUTDATED") || e.contains("LOGIN_ERROR")
                || e.contains("INVALID_CREDENTIALS") || e.contains("USER_AUTHORIZATION_REVOKED")) {
            return StatusConexao.EXPIRADA;
        }
        if (s.contains("WAITING_USER_INPUT")) {
            return StatusConexao.AGUARDANDO_AUTORIZACAO;
        }
        if (s.contains("ERROR") || e.contains("ERROR")) {
            return StatusConexao.ERRO;
        }
        return StatusConexao.ATIVA;
    }

    private TipoVinculoExterno mapearTipoVinculo(String pluggyType) {
        if (pluggyType == null) return TipoVinculoExterno.CONTA;
        return switch (pluggyType.toUpperCase()) {
            case "CREDIT" -> TipoVinculoExterno.CARTAO;
            case "INVESTMENT" -> TipoVinculoExterno.INVESTIMENTO;
            default -> TipoVinculoExterno.CONTA;
        };
    }

    private Long requireTenant() {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException("Tenant não identificado no contexto.");
        }
        return tenantId;
    }

    public ConexaoExternaResponse toResponse(ConexaoExterna c) {
        List<ContaExternaVinculo> vinculos = vinculoRepository.findByConexaoId(c.getId());
        long pendentes = vinculos.stream()
                .filter(v -> Boolean.TRUE.equals(v.getAtivo())
                        && !Boolean.TRUE.equals(v.getIgnorar())
                        && v.getContaInterna() == null
                        && v.getCartaoInterno() == null)
                .count();

        boolean expirando = c.getConsentimentoExpiraEm() != null
                && c.getConsentimentoExpiraEm().isBefore(LocalDateTime.now().plusDays(7));

        return new ConexaoExternaResponse(
                c.getId(),
                c.getProvedor(),
                c.getItemIdExterno(),
                c.getInstituicaoNome(),
                c.getInstituicaoLogoUrl(),
                c.getStatus(),
                c.getDataCorteInicial(),
                c.getConsentimentoExpiraEm(),
                expirando,
                c.getUltimaSincronizacaoEm(),
                c.getUltimoErroCodigo(),
                c.getUltimoErroMensagem(),
                c.getSincronizacaoAutomatica(),
                vinculos.size(),
                pendentes
        );
    }

    public ContaExternaVinculoResponse toVinculoResponse(ContaExternaVinculo v) {
        return new ContaExternaVinculoResponse(
                v.getId(),
                v.getConexao().getId(),
                v.getContaExternaId(),
                v.getTipo(),
                v.getNomeExterno(),
                v.getMascaraNumero(),
                v.getMoeda(),
                v.getContaInterna() != null ? v.getContaInterna().getId() : null,
                v.getContaInterna() != null ? v.getContaInterna().getNome() : null,
                v.getCartaoInterno() != null ? v.getCartaoInterno().getId() : null,
                v.getCartaoInterno() != null && v.getCartaoInterno().getConta() != null
                        ? v.getCartaoInterno().getConta().getNome()
                        : null,
                v.getIgnorar(),
                v.getAtivo()
        );
    }
}
