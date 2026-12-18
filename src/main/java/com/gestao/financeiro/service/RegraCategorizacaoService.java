package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.request.RegraCategorizacaoRequest;
import com.gestao.financeiro.dto.response.RegraCategorizacaoResponse;
import com.gestao.financeiro.entity.Categoria;
import com.gestao.financeiro.entity.Conta;
import com.gestao.financeiro.entity.ContaExternaVinculo;
import com.gestao.financeiro.entity.RegraCategorizacao;
import com.gestao.financeiro.entity.enums.AcaoStaging;
import com.gestao.financeiro.entity.enums.DirecaoMovimento;
import com.gestao.financeiro.entity.enums.TipoCorrespondenciaRegra;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.exception.ResourceNotFoundException;
import com.gestao.financeiro.integration.parser.StagingNormalizer;
import com.gestao.financeiro.repository.CategoriaRepository;
import com.gestao.financeiro.repository.ContaExternaVinculoRepository;
import com.gestao.financeiro.repository.ContaRepository;
import com.gestao.financeiro.repository.RegraCategorizacaoRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RegraCategorizacaoService {

    private final RegraCategorizacaoRepository regraRepository;
    private final CategoriaRepository categoriaRepository;
    private final ContaRepository contaRepository;
    private final ContaExternaVinculoRepository vinculoRepository;

    public List<RegraCategorizacaoResponse> listar() {
        Long tenantId = requireTenant();
        return regraRepository.findAllByTenantOrderByPrioridade(tenantId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public RegraCategorizacaoResponse criar(RegraCategorizacaoRequest request) {
        Long tenantId = requireTenant();
        String padrao = StagingNormalizer.normalizarDescricao(request.padraoDescricao());
        if (padrao.isBlank()) {
            throw new BusinessException("O padrão de descrição não pode ficar vazio após normalização.");
        }

        RegraCategorizacao regra = RegraCategorizacao.builder()
                .padraoDescricao(padrao)
                .tipoCorrespondencia(request.tipoCorrespondencia() != null ? request.tipoCorrespondencia() : TipoCorrespondenciaRegra.CONTEM)
                .direcao(request.direcao())
                .vinculo(request.vinculoId() != null ? vinculoRepository.findById(request.vinculoId()).orElse(null) : null)
                .acaoSugerida(request.acaoSugerida() != null ? request.acaoSugerida() : AcaoStaging.CATEGORIZAR)
                .categoria(resolveCategoria(request.categoriaId()))
                .contaDestinoPadrao(resolveConta(request.contaDestinoPadraoId()))
                .prioridade(request.prioridade() != null ? request.prioridade() : 0)
                .ativa(request.ativa() != null ? request.ativa() : true)
                .build();
        regra.setTenantId(tenantId);

        return toResponse(regraRepository.save(regra));
    }

    @Transactional
    public RegraCategorizacaoResponse atualizar(Long id, RegraCategorizacaoRequest request) {
        Long tenantId = requireTenant();
        RegraCategorizacao regra = regraRepository.findById(id)
                .filter(r -> tenantId.equals(r.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("Regra de Categorização", id));

        String padrao = StagingNormalizer.normalizarDescricao(request.padraoDescricao());
        if (padrao.isBlank()) {
            throw new BusinessException("O padrão de descrição não pode ficar vazio.");
        }

        regra.setPadraoDescricao(padrao);
        if (request.tipoCorrespondencia() != null) regra.setTipoCorrespondencia(request.tipoCorrespondencia());
        regra.setDirecao(request.direcao());
        if (request.acaoSugerida() != null) regra.setAcaoSugerida(request.acaoSugerida());
        regra.setCategoria(resolveCategoria(request.categoriaId()));
        regra.setContaDestinoPadrao(resolveConta(request.contaDestinoPadraoId()));
        if (request.prioridade() != null) regra.setPrioridade(request.prioridade());
        if (request.ativa() != null) regra.setAtiva(request.ativa());

        return toResponse(regraRepository.save(regra));
    }

    @Transactional
    public void deletar(Long id) {
        Long tenantId = requireTenant();
        RegraCategorizacao regra = regraRepository.findById(id)
                .filter(r -> tenantId.equals(r.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("Regra de Categorização", id));
        regra.softDelete();
        regraRepository.save(regra);
    }

    /**
     * Aprende (ou reforça) uma regra a partir da aprovação humana na Caixa de Entrada.
     * Regras aprendidas NUNCA aprovam sozinhas na Fase 1 — apenas preenchem sugestões.
     */
    @Transactional
    public RegraCategorizacao aprenderOuAtualizar(
            Long tenantId,
            String descricaoBase,
            DirecaoMovimento direcao,
            AcaoStaging acao,
            Categoria categoria,
            Conta contaDestino
    ) {
        String padrao = StagingNormalizer.extrairPadraoRegra(descricaoBase);
        if (padrao.length() < 3) {
            return null;
        }

        Optional<RegraCategorizacao> existente = regraRepository
                .findFirstByTenantIdAndPadraoDescricaoAndDeletedAtIsNull(tenantId, padrao);

        if (existente.isPresent()) {
            RegraCategorizacao r = existente.get();
            r.setAcaoSugerida(acao);
            r.setCategoria(categoria);
            r.setContaDestinoPadrao(contaDestino);
            r.setDirecao(direcao);
            r.setAtiva(true);
            r.setVezesAplicada((r.getVezesAplicada() != null ? r.getVezesAplicada() : 0) + 1);
            return regraRepository.save(r);
        }

        RegraCategorizacao nova = RegraCategorizacao.builder()
                .padraoDescricao(padrao)
                .tipoCorrespondencia(TipoCorrespondenciaRegra.CONTEM)
                .direcao(direcao)
                .acaoSugerida(acao)
                .categoria(categoria)
                .contaDestinoPadrao(contaDestino)
                .prioridade(10)
                .vezesAplicada(1)
                .ativa(true)
                .build();
        nova.setTenantId(tenantId);
        return regraRepository.save(nova);
    }

    public Optional<RegraCategorizacao> encontrarMelhorRegra(
            List<RegraCategorizacao> regrasAtivas,
            String descricaoOriginal,
            DirecaoMovimento direcao,
            Long vinculoId
    ) {
        String normDesc = StagingNormalizer.normalizarDescricao(descricaoOriginal);
        if (normDesc.isBlank() || regrasAtivas == null || regrasAtivas.isEmpty()) {
            return Optional.empty();
        }

        for (RegraCategorizacao regra : regrasAtivas) {
            if (regra.getDirecao() != null && direcao != null && regra.getDirecao() != direcao) {
                continue;
            }
            if (regra.getVinculo() != null && (vinculoId == null || !regra.getVinculo().getId().equals(vinculoId))) {
                continue;
            }
            String padrao = regra.getPadraoDescricao();
            if (padrao == null || padrao.isBlank()) continue;

            boolean matched = switch (regra.getTipoCorrespondencia()) {
                case EXATO -> normDesc.equals(padrao);
                case COMECA_COM -> normDesc.startsWith(padrao);
                case CONTEM -> normDesc.contains(padrao);
            };
            if (matched) {
                return Optional.of(regra);
            }
        }
        return Optional.empty();
    }

    private Categoria resolveCategoria(Long categoriaId) {
        if (categoriaId == null) return null;
        return categoriaRepository.findById(categoriaId)
                .orElseThrow(() -> new ResourceNotFoundException("Categoria", categoriaId));
    }

    private Conta resolveConta(Long contaId) {
        if (contaId == null) return null;
        return contaRepository.findById(contaId)
                .orElseThrow(() -> new ResourceNotFoundException("Conta", contaId));
    }

    private Long requireTenant() {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException("Tenant não identificado no contexto.");
        }
        return tenantId;
    }

    public RegraCategorizacaoResponse toResponse(RegraCategorizacao r) {
        return new RegraCategorizacaoResponse(
                r.getId(),
                r.getPadraoDescricao(),
                r.getTipoCorrespondencia(),
                r.getDirecao(),
                r.getAcaoSugerida(),
                r.getCategoria() != null ? r.getCategoria().getId() : null,
                r.getCategoria() != null ? r.getCategoria().getNome() : null,
                r.getContaDestinoPadrao() != null ? r.getContaDestinoPadrao().getId() : null,
                r.getContaDestinoPadrao() != null ? r.getContaDestinoPadrao().getNome() : null,
                r.getPrioridade(),
                r.getVezesAplicada(),
                r.getAtiva()
        );
    }
}
