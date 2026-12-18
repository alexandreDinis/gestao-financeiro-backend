package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.response.ItemImportadoResponse;
import com.gestao.financeiro.dto.response.SincronizacaoExecucaoResponse;
import com.gestao.financeiro.entity.*;
import com.gestao.financeiro.entity.enums.*;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.exception.ResourceNotFoundException;
import com.gestao.financeiro.repository.*;
import com.gestao.financeiro.security.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Ponte Segura do Assistente (Sete).
 * Expõe EXCLUSIVAMENTE as 5 operações permitidas (leitura de agregados, disparo de sync,
 * listagem de pendentes, gravação de SUGESTÕES e preparação de lote AGUARDANDO_REVISAO).
 * NUNCA aprova lançamentos, NUNCA cria/edita transações financeiras e NUNCA acessa segredos.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AgenteBridgeService {

    public record SugerirItemRequest(
            AcaoStaging acaoSugerida,
            Long categoriaId,
            Long contaDestinoId,
            String justificativa
    ) {}

    public record PrepararLoteRequest(
            String titulo,
            String observacao,
            List<ItemLoteProposto> itens
    ) {
        public record ItemLoteProposto(
                Long itemId,
                AcaoStaging acaoProposta,
                Long categoriaId,
                Long contaDestinoId,
                String justificativa
        ) {}
    }

    public record LotePreparadoResponse(
            Long loteId,
            String titulo,
            StatusLoteAssistente status,
            int totalItens
    ) {}

    private final ConexaoExternaRepository conexaoRepository;
    private final SincronizacaoService sincronizacaoService;
    private final CaixaEntradaService caixaEntradaService;
    private final ItemImportadoRepository itemRepository;
    private final CategoriaRepository categoriaRepository;
    private final ContaRepository contaRepository;
    private final TokenAssistenteRepository tokenRepository;
    private final LoteAprovacaoAssistenteRepository loteRepository;
    private final LoteAprovacaoItemRepository loteItemRepository;
    private final ContextoIaBuilder contextoIaBuilder;
    private final AuditoriaService auditoriaService;

    @Transactional
    public List<SincronizacaoExecucaoResponse> dispararSincronizacao(Long conexaoIdOpcional) {
        requireScope("SYNC_DISPARAR");
        Long tenantId = requireTenant();
        Long tokenId = currentTokenId();

        List<ConexaoExterna> alvos;
        if (conexaoIdOpcional != null) {
            ConexaoExterna c = conexaoRepository.findById(conexaoIdOpcional)
                    .filter(x -> tenantId.equals(x.getTenantId()))
                    .orElseThrow(() -> new ResourceNotFoundException("Conexão externa", conexaoIdOpcional));
            alvos = List.of(c);
        } else {
            alvos = conexaoRepository.findByStatusAndSincronizacaoAutomaticaTrue(StatusConexao.ATIVA).stream()
                    .filter(c -> tenantId.equals(c.getTenantId()))
                    .toList();
        }

        List<SincronizacaoExecucaoResponse> resultados = new ArrayList<>();
        for (ConexaoExterna c : alvos) {
            resultados.add(sincronizacaoService.sincronizarConexao(c.getId(), null, OrigemSync.MANUAL));
        }

        auditoriaService.registrarComAssistente(
                "AGENTE_SYNC_DISPARADA", "ASSISTENTE_SETE", tokenId,
                "CONEXAO_EXTERNA", conexaoIdOpcional, "conexoes=" + resultados.size()
        );
        return resultados;
    }

    public Page<ItemImportadoResponse> listarPendentes(Pageable pageable) {
        requireScope("INBOX_LER");
        Page<ItemImportadoResponse> page = caixaEntradaService.listar(
                StatusItemImportado.PENDENTE, null, null, null, null, null, null, pageable
        );
        auditoriaService.registrarComAssistente(
                "AGENTE_INBOX_LIDA", "ASSISTENTE_SETE", currentTokenId(),
                "CAIXA_ENTRADA", null, "itensRetornados=" + page.getNumberOfElements()
        );
        return page;
    }

    /**
     * Grava sugestão marcada como ASSISTENTE_SETE mantendo OBRIGATORIAMENTE status = PENDENTE.
     */
    @Transactional
    public ItemImportadoResponse sugerirItem(Long itemId, SugerirItemRequest req) {
        requireScope("INBOX_SUGERIR");
        Long tenantId = requireTenant();
        ItemImportado item = itemRepository.findDetailedByIdAndTenantId(itemId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Item da Caixa de Entrada", itemId));

        if (item.getStatus() != StatusItemImportado.PENDENTE) {
            throw new BusinessException("Somente itens PENDENTES podem receber sugestão do assistente.");
        }

        AcaoStaging acao = (req != null && req.acaoSugerida() != null && req.acaoSugerida() != AcaoStaging.IGNORAR)
                ? req.acaoSugerida()
                : AcaoStaging.CATEGORIZAR;

        item.setAcaoSugerida(acao);
        if (req != null && req.categoriaId() != null) {
            Categoria cat = categoriaRepository.findById(req.categoriaId())
                    .orElseThrow(() -> new ResourceNotFoundException("Categoria", req.categoriaId()));
            item.setCategoriaSugerida(cat);
        }
        if (req != null && req.contaDestinoId() != null) {
            Conta contaDest = contaRepository.findById(req.contaDestinoId())
                    .orElseThrow(() -> new ResourceNotFoundException("Conta destino", req.contaDestinoId()));
            item.setContaDestinoSugerida(contaDest);
        }

        item.setOrigemSugestao(OrigemSugestaoStaging.ASSISTENTE_SETE);
        String just = (req != null && req.justificativa() != null && !req.justificativa().isBlank())
                ? "Sete: " + req.justificativa().trim()
                : "Sugestão preparada pelo assistente Sete (aguardando sua aprovação).";
        item.setJustificativaSugestao(just.length() > 255 ? just.substring(0, 255) : just);
        // Garantia estrutural: assistente NUNCA muda status de PENDENTE para APROVADO
        item.setStatus(StatusItemImportado.PENDENTE);
        itemRepository.save(item);

        auditoriaService.registrarComAssistente(
                "AGENTE_SUGESTAO_GRAVADA", "ASSISTENTE_SETE", currentTokenId(),
                "ITEM_IMPORTADO", item.getId(), "acaoSugerida=" + acao
        );

        return caixaEntradaService.listar(StatusItemImportado.PENDENTE, null, null, null, null, null, null,
                        org.springframework.data.domain.PageRequest.of(0, 200))
                .getContent().stream()
                .filter(r -> r.id().equals(item.getId()))
                .findFirst()
                .orElseThrow();
    }

    @Transactional
    public LotePreparadoResponse prepararLote(PrepararLoteRequest req) {
        requireScope("INBOX_PREPARAR_LOTE");
        Long tenantId = requireTenant();
        Long tokenId = currentTokenId();

        if (req == null || req.itens() == null || req.itens().isEmpty()) {
            throw new BusinessException("Informe ao menos um item para montar o lote de revisão.");
        }

        TokenAssistente token = tokenRepository.findById(tokenId)
                .orElseThrow(() -> new ResourceNotFoundException("Token do assistente", tokenId));

        LoteAprovacaoAssistente lote = LoteAprovacaoAssistente.builder()
                .tokenAssistente(token)
                .titulo(req.titulo() != null && !req.titulo().isBlank() ? req.titulo().trim() : "Lote sugerido pelo Sete")
                .observacao(req.observacao())
                .status(StatusLoteAssistente.AGUARDANDO_REVISAO)
                .totalItens(0)
                .build();
        lote.setTenantId(tenantId);
        lote = loteRepository.save(lote);

        int count = 0;
        for (PrepararLoteRequest.ItemLoteProposto p : req.itens()) {
            ItemImportado item = itemRepository.findDetailedByIdAndTenantId(p.itemId(), tenantId).orElse(null);
            if (item == null || item.getStatus() != StatusItemImportado.PENDENTE) continue;

            AcaoStaging acao = p.acaoProposta() != null ? p.acaoProposta() : AcaoStaging.CATEGORIZAR;
            Categoria cat = p.categoriaId() != null ? categoriaRepository.findById(p.categoriaId()).orElse(null) : null;
            Conta contaDest = p.contaDestinoId() != null ? contaRepository.findById(p.contaDestinoId()).orElse(null) : null;

            item.setAcaoSugerida(acao);
            if (cat != null) item.setCategoriaSugerida(cat);
            if (contaDest != null) item.setContaDestinoSugerida(contaDest);
            item.setOrigemSugestao(OrigemSugestaoStaging.ASSISTENTE_SETE);
            item.setJustificativaSugestao(p.justificativa() != null ? "Sete (Lote): " + p.justificativa() : "Preparado em lote pelo Sete");
            item.setStatus(StatusItemImportado.PENDENTE);
            itemRepository.save(item);

            LoteAprovacaoItem li = LoteAprovacaoItem.builder()
                    .lote(lote)
                    .itemImportado(item)
                    .acaoProposta(acao)
                    .categoriaProposta(cat)
                    .contaDestinoProposta(contaDest)
                    .justificativa(p.justificativa())
                    .build();
            li.setTenantId(tenantId);
            loteItemRepository.save(li);
            count++;
        }

        lote.setTotalItens(count);
        loteRepository.save(lote);

        auditoriaService.registrarComAssistente(
                "AGENTE_LOTE_PREPARADO", "ASSISTENTE_SETE", tokenId,
                "LOTE_ASSISTENTE", lote.getId(), "itens=" + count
        );

        return new LotePreparadoResponse(lote.getId(), lote.getTitulo(), lote.getStatus(), count);
    }

    public Map<String, Object> lerResumoAgregado(TipoAnaliseIa tipo, String referenciaPeriodo) {
        requireScope("RESUMO_LER");
        Map<String, Object> resumo = contextoIaBuilder.montarAgregado(tipo, referenciaPeriodo);
        auditoriaService.registrarComAssistente(
                "AGENTE_RESUMO_LIDO", "ASSISTENTE_SETE", currentTokenId(),
                "RESUMO_AGREGADO", null, "tipo=" + tipo
        );
        return resumo;
    }

    private void requireScope(String scope) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities().stream().noneMatch(a -> ("SCOPE_" + scope).equals(a.getAuthority()))) {
            throw new AccessDeniedException("Token do assistente não possui o escopo necessário: " + scope);
        }
    }

    private Long currentTokenId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthPrincipal ap) {
            return ap.getId();
        }
        return null;
    }

    private Long requireTenant() {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) throw new BusinessException("Tenant não identificado no contexto.");
        return tenantId;
    }
}
