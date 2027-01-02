package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.request.*;
import com.gestao.financeiro.dto.response.*;
import com.gestao.financeiro.entity.*;
import com.gestao.financeiro.entity.enums.*;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.exception.ResourceNotFoundException;
import com.gestao.financeiro.integration.parser.CsvImportParser;
import com.gestao.financeiro.integration.parser.ImportedRawTransaction;
import com.gestao.financeiro.integration.parser.OfxImportParser;
import com.gestao.financeiro.integration.parser.StagingNormalizer;
import com.gestao.financeiro.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@Slf4j
public class CaixaEntradaService {

    private final ItemImportadoRepository itemRepository;
    private final RegraCategorizacaoRepository regraRepository;
    private final ContaRepository contaRepository;
    private final CartaoCreditoRepository cartaoRepository;
    private final CategoriaRepository categoriaRepository;
    private final TransacaoRepository transacaoRepository;
    private final ParcelaRepository parcelaRepository;
    private final OfxImportParser ofxParser;
    private final CsvImportParser csvParser;
    private final StagingMatchEngine matchEngine;
    private final RegraCategorizacaoService regraService;
    private final TransacaoService transacaoService;
    private final CartaoCreditoService cartaoCreditoService;
    private final DividaService dividaService;
    private final TransacaoRecorrenteService recorrenteService;

    public Page<ItemImportadoResponse> listar(
            StatusItemImportado status,
            AcaoStaging acao,
            Long contaId,
            Long cartaoId,
            LocalDate dataInicio,
            LocalDate dataFim,
            String busca,
            Pageable pageable
    ) {
        Long tenantId = requireTenant();
        String buscaPattern = (busca != null && !busca.isBlank())
                ? "%" + busca.trim().toLowerCase(Locale.ROOT) + "%"
                : "";
        return itemRepository.buscarComFiltros(
                tenantId, status, acao, contaId, cartaoId, dataInicio, dataFim, buscaPattern, pageable
        ).map(this::toResponse);
    }

    public CaixaEntradaResumoResponse resumo() {
        Long tenantId = requireTenant();
        return new CaixaEntradaResumoResponse(
                itemRepository.countByTenantIdAndStatusAndDeletedAtIsNull(tenantId, StatusItemImportado.PENDENTE),
                itemRepository.countProntosParaAprovacao(tenantId),
                itemRepository.countConciliacoesETransferencias(tenantId),
                itemRepository.countByTenantIdAndStatusAndDeletedAtIsNull(tenantId, StatusItemImportado.APROVADO)
                        + itemRepository.countByTenantIdAndStatusAndDeletedAtIsNull(tenantId, StatusItemImportado.CONCILIADO),
                itemRepository.countByTenantIdAndStatusAndDeletedAtIsNull(tenantId, StatusItemImportado.IGNORADO)
        );
    }

    /**
     * Importa extrato OFX ou CSV para a Caixa de Entrada (staging) com deduplicação idempotente.
     */
    @Transactional
    public ImportacaoArquivoResponse importarArquivo(
            MultipartFile file,
            Long contaId,
            Long cartaoId,
            LocalDate dataCorte
    ) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("Selecione um arquivo OFX ou CSV para importar.");
        }
        String filename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "";
        String content = readFileText(file);
        return importarConteudo(filename, content, contaId, cartaoId, dataCorte);
    }

    /**
     * Importa conteúdo textual (OFX ou CSV) diretamente para a Caixa de Entrada (staging).
     * Reutilizado pelo upload multipart da UI e pela Ponte Segura do Assistente (Sete).
     */
    @Transactional
    public ImportacaoArquivoResponse importarConteudo(
            String originalFilename,
            String content,
            Long contaId,
            Long cartaoId,
            LocalDate dataCorte
    ) {
        Long tenantId = requireTenant();
        if (content == null || content.isBlank()) {
            throw new BusinessException("Conteúdo do extrato OFX ou CSV está vazio.");
        }
        if (contaId == null && cartaoId == null) {
            throw new BusinessException("Informe a conta ou o cartão de destino da importação.");
        }

        Conta contaAlvo = contaId != null
                ? contaRepository.findById(contaId).orElseThrow(() -> new ResourceNotFoundException("Conta", contaId))
                : null;
        CartaoCredito cartaoAlvo = cartaoId != null
                ? cartaoRepository.findById(cartaoId).orElseThrow(() -> new ResourceNotFoundException("Cartão", cartaoId))
                : null;

        boolean isCartao = cartaoAlvo != null;
        String alvoKey = isCartao ? "CARTAO:" + cartaoAlvo.getId() : "CONTA:" + contaAlvo.getId();

        String filename = originalFilename != null ? originalFilename.toLowerCase(Locale.ROOT) : "";
        ProvedorConexao provedor;
        List<ImportedRawTransaction> rawList;

        if (filename.endsWith(".ofx") || content.toUpperCase(Locale.ROOT).contains("<OFX>")) {
            provedor = ProvedorConexao.OFX;
            rawList = ofxParser.parse(content, isCartao);
        } else if (filename.endsWith(".csv") || filename.endsWith(".txt") || filename.isBlank()) {
            provedor = ProvedorConexao.CSV;
            rawList = csvParser.parse(content, isCartao);
        } else {
            throw new BusinessException("Formato não suportado. Envie um arquivo .OFX ou .CSV.");
        }

        return ingerirTransacoesBrutas(tenantId, provedor, alvoKey, contaAlvo, cartaoAlvo, null, null, dataCorte, rawList);
    }

    /**
     * Núcleo reutilizável pela Fase 1 (OFX/CSV) e pela Fase 2 (Meu Pluggy).
     * Garante idempotência total via id_externo + hash_conteudo.
     */
    @Transactional
    public ImportacaoArquivoResponse ingerirTransacoesBrutas(
            Long tenantId,
            ProvedorConexao provedor,
            String alvoKey,
            Conta contaAlvo,
            CartaoCredito cartaoAlvo,
            ConexaoExterna conexao,
            ContaExternaVinculo vinculo,
            LocalDate dataCorte,
            List<ImportedRawTransaction> rawList
    ) {
        List<RegraCategorizacao> regrasAtivas = regraRepository.findAtivasByTenant(tenantId);
        List<Conta> contasTenant = matchEngine.carregarContasTenant();
        List<FaturaCartao> faturasAbertas = matchEngine.carregarFaturasAbertas(tenantId);
        List<TransacaoRecorrente> recorrenciasAtivas = matchEngine.carregarRecorrenciasAtivas(tenantId);

        int lidos = rawList.size();
        int novos = 0;
        int duplicados = 0;
        int ignoradosCorte = 0;
        int comSugestao = 0;

        // Contador de ocorrências idênticas no mesmo dia dentro do mesmo arquivo/lote
        Map<String, Integer> ocorrenciaPorDia = new HashMap<>();

        for (ImportedRawTransaction raw : rawList) {
            if (dataCorte != null && raw.data().isBefore(dataCorte)) {
                ignoradosCorte++;
                continue;
            }

            String chaveDia = alvoKey + "|" + raw.data() + "|" + raw.valor().toPlainString() + "|"
                    + StagingNormalizer.normalizarDescricao(raw.descricao());
            int ocorrencia = ocorrenciaPorDia.merge(chaveDia, 1, Integer::sum);

            String hashConteudo = StagingNormalizer.calcularHashConteudo(
                    alvoKey, raw.data(), raw.valor(), raw.descricao(), ocorrencia
            );
            String idExterno = (raw.idExterno() != null && !raw.idExterno().isBlank())
                    ? raw.idExterno()
                    : provedor.name() + ":" + hashConteudo.substring(0, 32);

            boolean existeExt = itemRepository.existsByTenantIdAndProvedorAndIdExternoIgnoreSoftDelete(
                    tenantId, provedor.name(), idExterno
            );
            boolean existeHash = itemRepository.existsByTenantIdAndHashConteudoIgnoreSoftDelete(
                    tenantId, hashConteudo
            );

            if (existeExt || existeHash) {
                duplicados++;
                // Se já existe um item PENDENTE com o mesmo conteúdo (ex.: importado via CSV/Passport sem parcelas)
                // e a nova fonte (ex.: sync interna Pluggy) trouxer parcelas/valor total, enriquece o item sem duplicar.
                boolean temParcelaNova = raw.totalParcelas() != null && raw.totalParcelas() > 1
                        && raw.parcelaAtual() != null && raw.parcelaAtual() >= 1;
                if (temParcelaNova && existeHash) {
                    itemRepository.findFirstByTenantIdAndHashConteudoAndStatusAndDeletedAtIsNull(
                            tenantId, hashConteudo, StatusItemImportado.PENDENTE
                    ).ifPresent(existente -> {
                        boolean semParcela = existente.getTotalParcelas() == null || existente.getTotalParcelas() <= 1
                                || existente.getParcelaAtual() == null;
                        if (semParcela) {
                            existente.setParcelaAtual(raw.parcelaAtual());
                            existente.setTotalParcelas(raw.totalParcelas());
                            if (raw.payloadResumoJson() != null && raw.payloadResumoJson().contains("\"totalAmount\"")) {
                                existente.setPayloadResumo(raw.payloadResumoJson());
                            }
                            matchEngine.enriquecerComSugestoes(
                                    existente, tenantId, regrasAtivas, contasTenant, faturasAbertas, recorrenciasAtivas
                            );
                            itemRepository.save(existente);
                            log.info("[tenant={}] Item pendente id={} enriquecido pela fonte {} com parcela {}/{} (sem duplicar)",
                                    tenantId, existente.getId(), provedor, raw.parcelaAtual(), raw.totalParcelas());
                        }
                    });
                }
                continue;
            }

            ItemImportado item = ItemImportado.builder()
                    .conexao(conexao)
                    .vinculo(vinculo)
                    .contaDestinoImportacao(contaAlvo)
                    .cartaoDestinoImportacao(cartaoAlvo)
                    .provedor(provedor)
                    .idExterno(idExterno)
                    .hashConteudo(hashConteudo)
                    .dataOriginal(raw.data())
                    .descricaoOriginal(truncate(raw.descricao(), 255))
                    .valorOriginal(raw.valor())
                    .tipoMovimento(raw.tipoMovimento() != null ? raw.tipoMovimento() : TipoMovimentoImportado.OUTRO)
                    .parcelaAtual(raw.parcelaAtual())
                    .totalParcelas(raw.totalParcelas())
                    .status(StatusItemImportado.PENDENTE)
                    .acaoSugerida(AcaoStaging.CATEGORIZAR)
                    .payloadResumo(raw.payloadResumoJson())
                    .build();
            item.setTenantId(tenantId);

            matchEngine.enriquecerComSugestoes(
                    item, tenantId, regrasAtivas, contasTenant, faturasAbertas, recorrenciasAtivas
            );

            itemRepository.save(item);
            novos++;
            if (item.getCategoriaSugerida() != null || item.getContaDestinoSugerida() != null || item.getMatchSugeridoId() != null) {
                comSugestao++;
            }
        }

        log.info("[tenant={}] Importação {}: lidos={} novos={} duplicados={} corte={} sugestoes={}",
                tenantId, provedor, lidos, novos, duplicados, ignoradosCorte, comSugestao);

        return new ImportacaoArquivoResponse(provedor.name(), lidos, novos, duplicados, ignoradosCorte, comSugestao);
    }

    /**
     * Aprova um item da Caixa de Entrada, roteando pelo motor financeiro correto em transação única.
     */
    @Transactional
    public ItemImportadoResponse aprovar(Long itemId, AprovarItemImportadoRequest req) {
        Long tenantId = requireTenant();
        ItemImportado item = itemRepository.findDetailedByIdAndTenantId(itemId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Item da Caixa de Entrada", itemId));

        if (item.getStatus() != StatusItemImportado.PENDENTE) {
            throw new BusinessException("Este item já foi processado (status: " + item.getStatus() + ").");
        }

        AcaoStaging acao = (req != null && req.acao() != null)
                ? req.acao()
                : (item.getAcaoSugerida() != null ? item.getAcaoSugerida() : AcaoStaging.CATEGORIZAR);

        if (acao == AcaoStaging.IGNORAR) {
            return ignorar(itemId);
        }

        String descFinal = (req != null && req.descricaoFinal() != null && !req.descricaoFinal().isBlank())
                ? req.descricaoFinal().trim()
                : item.getDescricaoOriginal();
        LocalDate dataFinal = (req != null && req.dataFinal() != null) ? req.dataFinal() : item.getDataOriginal();
        BigDecimal valorFinalSigned = (req != null && req.valorFinal() != null) ? req.valorFinal() : item.getValorOriginal();
        BigDecimal valorAbs = valorFinalSigned.abs();
        if (valorAbs.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("Valor do lançamento deve ser maior que zero.");
        }
        boolean isSaida = valorFinalSigned.compareTo(BigDecimal.ZERO) < 0;

        Long categoriaId = (req != null && req.categoriaId() != null)
                ? req.categoriaId()
                : (item.getCategoriaSugerida() != null ? item.getCategoriaSugerida().getId() : null);
        Long contaDestinoId = (req != null && req.contaDestinoId() != null)
                ? req.contaDestinoId()
                : (item.getContaDestinoSugerida() != null ? item.getContaDestinoSugerida().getId() : null);
        Long matchId = (req != null && req.matchId() != null) ? req.matchId() : item.getMatchSugeridoId();

        Conta contaOrigem = resolveContaOrigem(item);
        CartaoCredito cartaoOrigem = resolveCartaoOrigem(item);
        String idempotencyKey = "IMPORT:" + tenantId + ":" + item.getId();

        Transacao transacaoGerada = null;
        StatusItemImportado statusFinal = StatusItemImportado.APROVADO;
        Categoria categoriaEscolhida = categoriaId != null
                ? categoriaRepository.findById(categoriaId).orElseThrow(() -> new ResourceNotFoundException("Categoria", categoriaId))
                : null;
        Conta contaDestinoEscolhida = contaDestinoId != null
                ? contaRepository.findById(contaDestinoId).orElseThrow(() -> new ResourceNotFoundException("Conta destino", contaDestinoId))
                : null;

        switch (acao) {
            case CATEGORIZAR -> {
                if (categoriaEscolhida == null) {
                    throw new BusinessException("Selecione uma categoria para aprovar o lançamento.");
                }
                if (cartaoOrigem != null) {
                    YearMonth mesFatura = null;
                    if (req != null && req.mesFatura() != null && !req.mesFatura().isBlank()) {
                        try {
                            mesFatura = YearMonth.parse(req.mesFatura().trim());
                        } catch (Exception e) {
                            throw new BusinessException("Mês da fatura inválido: use o formato AAAA-MM.");
                        }
                    }

                    FaturaCartaoResponse fatResp;
                    if (!isSaida) {
                        // Entrada positiva na fatura do cartão = estorno / reembolso (abate o total da fatura)
                        fatResp = cartaoCreditoService.registrarEstorno(
                                cartaoOrigem.getId(),
                                categoriaEscolhida.getId(),
                                descFinal,
                                valorAbs,
                                dataFinal,
                                mesFatura
                        );
                    } else {
                        Integer pAtual = item.getParcelaAtual();
                        Integer pTotal = item.getTotalParcelas();
                        boolean linhaParcelada = pTotal != null && pTotal > 1 && pAtual != null;
                        boolean usuarioDefiniuParcelas = req != null && req.parcelas() != null && req.parcelas() > 1;
                        boolean somenteEstaLinha = req != null && "UNICA".equalsIgnoreCase(req.modoParcelamento());
                        boolean valorEhParcela = req != null && Boolean.TRUE.equals(req.valorInformadoEhParcela());

                        if (usuarioDefiniuParcelas && valorEhParcela && !somenteEstaLinha) {
                            int totalManual = req.parcelas();
                            int atualManual = (req.parcelaAtual() != null && req.parcelaAtual() >= 1 && req.parcelaAtual() <= totalManual)
                                    ? req.parcelaAtual()
                                    : 1;
                            item.setParcelaAtual(atualManual);
                            item.setTotalParcelas(totalManual);
                            fatResp = cartaoCreditoService.comprarParcelasRestantes(
                                    cartaoOrigem.getId(),
                                    categoriaEscolhida.getId(),
                                    descFinal,
                                    valorAbs,
                                    totalManual,
                                    atualManual,
                                    dataFinal,
                                    mesFatura
                            );
                        } else if (linhaParcelada && !usuarioDefiniuParcelas && !somenteEstaLinha) {
                            // Linha "N/M" da fatura: registra as parcelas N..M com o valor exato da fatura
                            fatResp = cartaoCreditoService.comprarParcelasRestantes(
                                    cartaoOrigem.getId(),
                                    categoriaEscolhida.getId(),
                                    descFinal,
                                    valorAbs,
                                    pTotal,
                                    pAtual,
                                    dataFinal,
                                    mesFatura
                            );
                        } else {
                            int numParcelas = usuarioDefiniuParcelas ? req.parcelas() : 1;
                            if (usuarioDefiniuParcelas) {
                                item.setParcelaAtual(1);
                                item.setTotalParcelas(numParcelas);
                            }
                            fatResp = cartaoCreditoService.comprar(new CompraCartaoRequest(
                                    cartaoOrigem.getId(),
                                    categoriaEscolhida.getId(),
                                    descFinal,
                                    valorAbs,
                                    numParcelas,
                                    dataFinal
                            ));
                        }
                    }
                    // Busca a última transação criada no cartão para vincular ao staging
                    List<Transacao> recentes = transacaoRepository.findUltimaTransacaoCadastrada(
                            tenantId, cartaoOrigem.getConta().getId(), TipoTransacao.DESPESA, org.springframework.data.domain.PageRequest.of(0, 1)
                    );
                    if (!recentes.isEmpty()) {
                        transacaoGerada = recentes.get(0);
                    }
                    log.info("[tenant={}] Item {} aprovado no cartão {} (fatura {})", tenantId, itemId, cartaoOrigem.getId(), fatResp.id());
                } else {
                    if (contaOrigem == null) {
                        throw new BusinessException("Conta de origem não vinculada a este item.");
                    }
                    TipoTransacao tipoTx = isSaida ? TipoTransacao.DESPESA : TipoTransacao.RECEITA;
                    TransacaoResponse resp = transacaoService.criar(new TransacaoRequest(
                            descFinal,
                            valorAbs,
                            dataFinal,
                            dataFinal,
                            tipoTx,
                            null,
                            categoriaEscolhida.getId(),
                            contaOrigem.getId(),
                            null,
                            "Importado via Caixa de Entrada (" + item.getProvedor() + ")",
                            idempotencyKey,
                            false,
                            null,
                            YearMonth.from(dataFinal),
                            StatusTransacao.PAGO,
                            null
                    ));
                    transacaoGerada = transacaoRepository.findById(resp.id()).orElse(null);
                }
            }
            case TRANSFERENCIA -> {
                if (contaOrigem == null || contaDestinoEscolhida == null) {
                    throw new BusinessException("Informe a conta de origem e a conta de destino para confirmar a transferência.");
                }
                Long origemReal = isSaida ? contaOrigem.getId() : contaDestinoEscolhida.getId();
                Long destinoReal = isSaida ? contaDestinoEscolhida.getId() : contaOrigem.getId();
                TransacaoResponse resp = transacaoService.criar(new TransacaoRequest(
                        descFinal,
                        valorAbs,
                        dataFinal,
                        dataFinal,
                        TipoTransacao.TRANSFERENCIA,
                        null,
                        null,
                        origemReal,
                        destinoReal,
                        "Transferência confirmada via Caixa de Entrada",
                        idempotencyKey,
                        false,
                        null,
                        YearMonth.from(dataFinal),
                        StatusTransacao.PAGO,
                        null
                ));
                transacaoGerada = transacaoRepository.findById(resp.id()).orElse(null);
                statusFinal = StatusItemImportado.CONCILIADO;
            }
            case CONCILIAR_FATURA -> {
                if (contaOrigem == null || matchId == null) {
                    throw new BusinessException("Conta pagadora e fatura são obrigatórias para conciliar pagamento de fatura.");
                }
                cartaoCreditoService.pagarFatura(matchId, new PagarFaturaRequest(contaOrigem.getId(), dataFinal, idempotencyKey));
                statusFinal = StatusItemImportado.CONCILIADO;
            }
            case CONCILIAR_DIVIDA -> {
                if (contaOrigem == null || matchId == null) {
                    throw new BusinessException("Conta e parcela da dívida são obrigatórias para conciliar.");
                }
                dividaService.pagarParcela(matchId, new PagarParcelaDividaRequest(
                        contaOrigem.getId(),
                        categoriaEscolhida != null ? categoriaEscolhida.getId() : null,
                        dataFinal,
                        valorAbs,
                        null,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        null
                ));
                statusFinal = StatusItemImportado.CONCILIADO;
            }
            case CONCILIAR_RECORRENCIA -> {
                if (matchId == null) {
                    throw new BusinessException("Recorrência não informada para conciliação.");
                }
                TransacaoResponse mat = recorrenteService.materializarParaPagamento(matchId, YearMonth.from(dataFinal));
                TransacaoResponse paga = transacaoService.pagar(
                        mat.id(), valorAbs, contaOrigem != null ? contaOrigem.getId() : null, dataFinal
                );
                transacaoGerada = transacaoRepository.findById(paga.id()).orElse(null);
                statusFinal = StatusItemImportado.CONCILIADO;
            }
            case CONCILIAR_TRANSACAO -> {
                if (matchId == null) {
                    throw new BusinessException("Transação existente não informada para conciliação.");
                }
                if (cartaoOrigem != null) {
                    // Compra de cartão: o vínculo é com a PARCELA já registrada (sem baixa; quita-se pela fatura)
                    Parcela parcelaExistente = parcelaRepository.findById(matchId)
                            .orElseThrow(() -> new ResourceNotFoundException("Parcela de cartão", matchId));
                    item.setParcela(parcelaExistente);
                    transacaoGerada = parcelaExistente.getTransacao();
                    statusFinal = StatusItemImportado.CONCILIADO;
                } else {
                    Transacao txExistente = transacaoRepository.findById(matchId)
                            .orElseThrow(() -> new ResourceNotFoundException("Transação", matchId));
                    if (txExistente.getStatus() == StatusTransacao.PENDENTE) {
                        transacaoService.pagar(txExistente.getId(), valorAbs, contaOrigem != null ? contaOrigem.getId() : null, dataFinal);
                    }
                    transacaoGerada = txExistente;
                    statusFinal = StatusItemImportado.CONCILIADO;
                }
            }
            case IGNORAR -> statusFinal = StatusItemImportado.IGNORADO;
        }

        item.setDescricaoFinal(descFinal);
        item.setDataFinal(dataFinal);
        item.setValorFinal(valorFinalSigned);
        item.setCategoria(categoriaEscolhida);
        item.setTransacao(transacaoGerada);
        item.setStatus(statusFinal);
        itemRepository.save(item);

        // Aprendizado de regra (apenas sugestão para próximos itens)
        boolean lembrar = req != null && Boolean.TRUE.equals(req.lembrarRegra());
        if (lembrar && (acao == AcaoStaging.CATEGORIZAR || acao == AcaoStaging.TRANSFERENCIA)) {
            String padraoBase = (req.padraoRegraCustom() != null && !req.padraoRegraCustom().isBlank())
                    ? req.padraoRegraCustom()
                    : item.getDescricaoOriginal();
            regraService.aprenderOuAtualizar(
                    tenantId,
                    padraoBase,
                    isSaida ? DirecaoMovimento.SAIDA : DirecaoMovimento.ENTRADA,
                    acao,
                    categoriaEscolhida,
                    contaDestinoEscolhida
            );
        }

        return toResponse(item);
    }

    @Transactional
    public AprovarLoteResponse aprovarLote(AprovarLoteRequest request) {
        List<AprovarLoteResponse.ResultadoItem> resultados = new ArrayList<>();
        int aprovados = 0;
        int erros = 0;

        for (AprovarLoteRequest.ItemLote entry : request.itens()) {
            try {
                ItemImportadoResponse resp = aprovar(entry.itemId(), entry.dados());
                aprovados++;
                resultados.add(new AprovarLoteResponse.ResultadoItem(entry.itemId(), true, resp.transacaoId(), "OK"));
            } catch (Exception e) {
                erros++;
                resultados.add(new AprovarLoteResponse.ResultadoItem(entry.itemId(), false, null, e.getMessage()));
            }
        }
        return new AprovarLoteResponse(request.itens().size(), aprovados, erros, resultados);
    }

    @Transactional
    public ItemImportadoResponse ignorar(Long itemId) {
        Long tenantId = requireTenant();
        ItemImportado item = itemRepository.findDetailedByIdAndTenantId(itemId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Item da Caixa de Entrada", itemId));
        item.setStatus(StatusItemImportado.IGNORADO);
        itemRepository.save(item);
        return toResponse(item);
    }

    /**
     * Reavalia todos os itens PENDENTES com as regras, contas (ex. Cofrinhos/Poupança)
     * e transações/faturas atuais do sistema.
     */
    @Transactional
    public int reprocessarSugestoes() {
        Long tenantId = requireTenant();
        List<ItemImportado> pendentes = itemRepository.findByTenantIdAndStatusAndDeletedAtIsNull(
                tenantId, StatusItemImportado.PENDENTE
        );
        if (pendentes.isEmpty()) return 0;

        List<RegraCategorizacao> regrasAtivas = regraRepository.findAtivasByTenant(tenantId);
        List<Conta> contasTenant = matchEngine.carregarContasTenant();
        List<FaturaCartao> faturasAbertas = matchEngine.carregarFaturasAbertas(tenantId);
        List<TransacaoRecorrente> recorrenciasAtivas = matchEngine.carregarRecorrenciasAtivas(tenantId);

        int atualizados = 0;
        for (ItemImportado item : pendentes) {
            item.setAcaoSugerida(AcaoStaging.CATEGORIZAR);
            item.setOrigemSugestao(null);
            item.setJustificativaSugestao(null);
            item.setCategoriaSugerida(null);
            item.setContaDestinoSugerida(null);
            item.setRegraAplicada(null);
            item.setMatchSugeridoTipo(null);
            item.setMatchSugeridoId(null);

            matchEngine.enriquecerComSugestoes(
                    item, tenantId, regrasAtivas, contasTenant, faturasAbertas, recorrenciasAtivas
            );
            itemRepository.save(item);
            if (item.getOrigemSugestao() != null) {
                atualizados++;
            }
        }
        return atualizados;
    }

    private Conta resolveContaOrigem(ItemImportado item) {
        if (item.getContaDestinoImportacao() != null) return item.getContaDestinoImportacao();
        if (item.getVinculo() != null) return item.getVinculo().getContaInterna();
        return null;
    }

    private CartaoCredito resolveCartaoOrigem(ItemImportado item) {
        if (item.getCartaoDestinoImportacao() != null) return item.getCartaoDestinoImportacao();
        if (item.getVinculo() != null) return item.getVinculo().getCartaoInterno();
        return null;
    }

    private String readFileText(MultipartFile file) {
        try {
            byte[] bytes = file.getBytes();
            String utf8 = new String(bytes, StandardCharsets.UTF_8);
            // OFX brasileiros frequentemente usam ISO-8859-1 / Windows-1252
            if (utf8.contains("\uFFFD")) {
                return new String(bytes, Charset.forName("windows-1252"));
            }
            return utf8;
        } catch (Exception e) {
            throw new BusinessException("Erro ao ler o arquivo enviado.");
        }
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private Long requireTenant() {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException("Tenant não identificado no contexto.");
        }
        return tenantId;
    }

    private BigDecimal calcularValorTotalCompra(ItemImportado i) {
        if (i.getTotalParcelas() == null || i.getTotalParcelas() <= 1) {
            return null;
        }
        String resumo = i.getPayloadResumo();
        if (resumo != null && resumo.contains("\"totalAmount\"")) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"totalAmount\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)")
                    .matcher(resumo);
            if (m.find()) {
                try {
                    return new BigDecimal(m.group(1));
                } catch (NumberFormatException ignored) {}
            }
        }
        if (i.getValorOriginal() == null) {
            return null;
        }
        return i.getValorOriginal().abs().multiply(BigDecimal.valueOf(i.getTotalParcelas()));
    }

    private ItemImportadoResponse toResponse(ItemImportado i) {
        Conta conta = resolveContaOrigem(i);
        CartaoCredito cartao = resolveCartaoOrigem(i);
        return new ItemImportadoResponse(
                i.getId(),
                i.getProvedor(),
                i.getDataOriginal(),
                i.getDataFinal(),
                i.getDescricaoOriginal(),
                i.getDescricaoFinal(),
                i.getValorOriginal(),
                i.getValorFinal(),
                i.getTipoMovimento(),
                i.getParcelaAtual(),
                i.getTotalParcelas(),
                calcularValorTotalCompra(i),
                i.getStatus(),
                i.getAcaoSugerida(),
                i.getOrigemSugestao(),
                i.getJustificativaSugestao(),
                conta != null ? conta.getId() : null,
                conta != null ? conta.getNome() : null,
                cartao != null ? cartao.getId() : null,
                cartao != null && cartao.getConta() != null ? cartao.getConta().getNome() : null,
                i.getCategoriaSugerida() != null ? i.getCategoriaSugerida().getId() : null,
                i.getCategoriaSugerida() != null ? i.getCategoriaSugerida().getNome() : null,
                i.getContaDestinoSugerida() != null ? i.getContaDestinoSugerida().getId() : null,
                i.getContaDestinoSugerida() != null ? i.getContaDestinoSugerida().getNome() : null,
                i.getMatchSugeridoTipo(),
                i.getMatchSugeridoId(),
                i.getCategoria() != null ? i.getCategoria().getId() : null,
                i.getCategoria() != null ? i.getCategoria().getNome() : null,
                i.getTransacao() != null ? i.getTransacao().getId() : null,
                i.getParcela() != null ? i.getParcela().getId() : null
        );
    }
}
