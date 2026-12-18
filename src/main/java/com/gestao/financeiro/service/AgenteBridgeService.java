package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.response.ImportacaoArquivoResponse;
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
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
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

    public record ImportarConteudoRequest(
            String nomeArquivo,
            String conteudoTexto,
            String conteudoBase64,
            Long contaId,
            Long cartaoId,
            LocalDate dataCorte
    ) {}

    private final ConexaoExternaRepository conexaoRepository;
    private final SincronizacaoService sincronizacaoService;
    private final CaixaEntradaService caixaEntradaService;
    private final ItemImportadoRepository itemRepository;
    private final CategoriaRepository categoriaRepository;
    private final ContaRepository contaRepository;
    private final CartaoCreditoRepository cartaoRepository;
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

    /**
     * Lista apenas IDs e nomes de contas, cartões e categorias ativas (sem saldos ou dados sensíveis)
     * para permitir que o assistente envie extratos OFX/CSV e sugira categorias válidas.
     */
    public Map<String, Object> listarCatalogo() {
        requireScope("INBOX_LER");
        Long tenantId = requireTenant();

        List<Map<String, Object>> contas = contaRepository.findAll().stream()
                .filter(c -> tenantId.equals(c.getTenantId()) && Boolean.TRUE.equals(c.getAtiva()))
                .map(c -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", c.getId());
                    m.put("nome", c.getNome());
                    m.put("tipo", c.getTipo() != null ? c.getTipo().name() : null);
                    return m;
                }).toList();

        List<Map<String, Object>> cartoes = cartaoRepository.findAll().stream()
                .filter(c -> tenantId.equals(c.getTenantId()))
                .map(c -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", c.getId());
                    m.put("nome", c.getConta() != null ? c.getConta().getNome() : "Cartão #" + c.getId());
                    m.put("bandeira", c.getBandeira());
                    m.put("diaFechamento", c.getDiaFechamento());
                    m.put("diaVencimento", c.getDiaVencimento());
                    return m;
                }).toList();

        List<Map<String, Object>> categorias = categoriaRepository.findAll().stream()
                .filter(c -> tenantId.equals(c.getTenantId()))
                .map(c -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", c.getId());
                    m.put("nome", c.getNome());
                    m.put("tipo", c.getTipo() != null ? c.getTipo().name() : null);
                    return m;
                }).toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("contas", contas);
        result.put("cartoes", cartoes);
        result.put("categorias", categorias);
        return result;
    }

    /**
     * Importa arquivo OFX ou CSV diretamente para a Caixa de Entrada (staging = PENDENTE).
     * NUNCA cria lançamentos definitivos sem aprovação humana.
     */
    @Transactional
    public ImportacaoArquivoResponse importarArquivo(
            MultipartFile arquivo,
            Long contaId,
            Long cartaoId,
            LocalDate dataCorte
    ) {
        requireAnyScope("INBOX_IMPORTAR", "SYNC_DISPARAR");
        ImportacaoArquivoResponse resp = caixaEntradaService.importarArquivo(arquivo, contaId, cartaoId, dataCorte);
        String alvo = cartaoId != null ? "cartaoId=" + cartaoId : "contaId=" + contaId;
        auditoriaService.registrarComAssistente(
                "AGENTE_EXTRATO_IMPORTADO", "ASSISTENTE_SETE", currentTokenId(),
                "CAIXA_ENTRADA", cartaoId != null ? cartaoId : contaId,
                alvo + ";novos=" + resp.itensNovos() + ";duplicados=" + resp.itensDuplicados()
        );
        return resp;
    }

    /**
     * Importa extrato OFX/CSV enviado em JSON (texto puro ou base64) para a Caixa de Entrada (PENDENTE).
     */
    @Transactional
    public ImportacaoArquivoResponse importarConteudo(ImportarConteudoRequest req) {
        requireAnyScope("INBOX_IMPORTAR", "SYNC_DISPARAR");
        if (req == null) {
            throw new BusinessException("Corpo da requisição de importação é obrigatório.");
        }
        String content = req.conteudoTexto();
        if ((content == null || content.isBlank()) && req.conteudoBase64() != null && !req.conteudoBase64().isBlank()) {
            byte[] decoded = Base64.getDecoder().decode(req.conteudoBase64().trim());
            content = new String(decoded, StandardCharsets.UTF_8);
        }
        ImportacaoArquivoResponse resp = caixaEntradaService.importarConteudo(
                req.nomeArquivo(), content, req.contaId(), req.cartaoId(), req.dataCorte()
        );
        String alvo = req.cartaoId() != null ? "cartaoId=" + req.cartaoId() : "contaId=" + req.contaId();
        auditoriaService.registrarComAssistente(
                "AGENTE_EXTRATO_IMPORTADO", "ASSISTENTE_SETE", currentTokenId(),
                "CAIXA_ENTRADA", req.cartaoId() != null ? req.cartaoId() : req.contaId(),
                alvo + ";novos=" + resp.itensNovos() + ";duplicados=" + resp.itensDuplicados()
        );
        return resp;
    }

    private void requireScope(String scope) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities().stream().noneMatch(a -> ("SCOPE_" + scope).equals(a.getAuthority()))) {
            throw new AccessDeniedException("Token do assistente não possui o escopo necessário: " + scope);
        }
    }

    private void requireAnyScope(String... scopes) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            throw new AccessDeniedException("Token do assistente não autenticado.");
        }
        for (String scope : scopes) {
            if (auth.getAuthorities().stream().anyMatch(a -> ("SCOPE_" + scope).equals(a.getAuthority()))) {
                return;
            }
        }
        throw new AccessDeniedException("Token do assistente não possui nenhum dos escopos necessários: " + String.join(", ", scopes));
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
