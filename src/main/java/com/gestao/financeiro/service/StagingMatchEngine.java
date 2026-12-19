package com.gestao.financeiro.service;

import com.gestao.financeiro.entity.*;
import com.gestao.financeiro.entity.enums.*;
import com.gestao.financeiro.integration.parser.StagingNormalizer;
import com.gestao.financeiro.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

/**
 * Motor inteligente de sugestões e conciliação na Caixa de Entrada.
 * Avalia:
 * 1. Regras aprendidas do usuário
 * 2. Transação já existente no sistema (PAGO ou PENDENTE) na mesma conta (±5 dias e mesmo valor)
 * 3. Faturas de cartão em aberto (pagamento de fatura)
 * 4. Parcelas de dívidas/boletos pendentes (/dividas)
 * 5. Assinaturas e contas fixas (/recorrencias)
 * 6. Movimentações de Cofrinhos / Caixinhas / Reservas (Transferência neutra ↔ Poupança)
 * 7. Transferências / aportes entre contas próprias (incl. Investimentos)
 *
 * IMPORTANTE: Apenas preenche SUGESTÕES — nunca aprova sozinho.
 */
@Service
@RequiredArgsConstructor
public class StagingMatchEngine {

    private static final DateTimeFormatter BR_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final List<String> COFRINHO_KEYWORDS = List.of(
            "COFRINHO",
            "RESERVA POR GASTO",
            "DINHEIRO RESERVADO",
            "DINHEIRO RETIRADO",
            "CAIXINHA",
            "DINHEIRO GUARDADO",
            "RESGATE RDB",
            "APLICACAO RDB"
    );

    private final RegraCategorizacaoService regraService;
    private final FaturaCartaoRepository faturaRepository;
    private final ParcelaDividaRepository parcelaDividaRepository;
    private final TransacaoRecorrenteRepository recorrenteRepository;
    private final ContaRepository contaRepository;
    private final TransacaoRepository transacaoRepository;
    private final ParcelaRepository parcelaRepository;
    private final ItemImportadoRepository itemRepository;

    public void enriquecerComSugestoes(
            ItemImportado item,
            Long tenantId,
            List<RegraCategorizacao> regrasAtivas,
            List<Conta> contasTenant,
            List<FaturaCartao> faturasAbertas,
            List<TransacaoRecorrente> recorrenciasAtivas
    ) {
        BigDecimal valorAbs = item.getValorOriginal().abs();
        boolean isSaida = item.getValorOriginal().compareTo(BigDecimal.ZERO) < 0;
        DirecaoMovimento direcao = isSaida ? DirecaoMovimento.SAIDA : DirecaoMovimento.ENTRADA;
        String descNorm = StagingNormalizer.normalizarDescricao(item.getDescricaoOriginal());
        boolean isContaCorrente = item.getContaDestinoImportacao() != null && item.getCartaoDestinoImportacao() == null;

        // 0. Compras de cartão: se a compra/parcela já existe no sistema, sugere CONCILIAR (evita duplicar),
        // inclusive quando houver regra aprendida (duplicar uma compra é pior do que revisar uma categoria).
        if (item.getCartaoDestinoImportacao() != null && isSaida
                && sugerirConciliacaoCompraCartao(item, tenantId, valorAbs, descNorm)) {
            return;
        }

        // 0b. Entrada na fatura do cartão indicando quitação ("Pagamento recebido", etc.):
        // o pagamento da fatura já é conciliado pela conta corrente / Contas a Pagar (passo 3: CONCILIAR_FATURA).
        if (item.getCartaoDestinoImportacao() != null && !isSaida && isPagamentoRecebidoFatura(descNorm)) {
            item.setAcaoSugerida(AcaoStaging.IGNORAR);
            item.setOrigemSugestao(OrigemSugestaoStaging.MATCH_SISTEMA);
            item.setJustificativaSugestao(
                    "Pagamento de fatura já controlado em Contas a Pagar / extrato da conta corrente — ignorar na fatura do cartão para não duplicar.");
            return;
        }

        // 1. Regras aprendidas têm prioridade quando configuradas explicitamente pelo usuário
        Long vinculoId = item.getVinculo() != null ? item.getVinculo().getId() : null;
        Optional<RegraCategorizacao> regraOpt = regraService.encontrarMelhorRegra(
                regrasAtivas, item.getDescricaoOriginal(), direcao, vinculoId
        );
        if (regraOpt.isPresent()) {
            RegraCategorizacao r = regraOpt.get();
            item.setRegraAplicada(r);
            item.setAcaoSugerida(r.getAcaoSugerida());
            item.setCategoriaSugerida(r.getCategoria());
            item.setContaDestinoSugerida(r.getContaDestinoPadrao());
            item.setOrigemSugestao(OrigemSugestaoStaging.REGRA_APRENDIDA);
            item.setJustificativaSugestao("Regra aprendida: \"" + r.getPadraoDescricao() + "\" (" + r.getVezesAplicada() + "x)");
            return;
        }

        // 2. Match de Transação já lançada no sistema (PAGO ou PENDENTE) na mesma conta (±5 dias, ±R$ 0,05)
        if (isContaCorrente) {
            DirecaoLancamento dirEsperada = isSaida ? DirecaoLancamento.DEBITO : DirecaoLancamento.CREDITO;
            BigDecimal tolerancia = new BigDecimal("0.05");
            List<Transacao> candidatas = transacaoRepository.findCandidatasConciliacaoPorConta(
                    tenantId,
                    item.getContaDestinoImportacao().getId(),
                    dirEsperada,
                    item.getDataOriginal().minusDays(5),
                    item.getDataOriginal().plusDays(5),
                    valorAbs.subtract(tolerancia),
                    valorAbs.add(tolerancia)
            );
            if (!candidatas.isEmpty()) {
                Transacao tx = candidatas.get(0);
                item.setAcaoSugerida(AcaoStaging.CONCILIAR_TRANSACAO);
                item.setMatchSugeridoTipo(TipoMatchStaging.TRANSACAO);
                item.setMatchSugeridoId(tx.getId());
                item.setCategoriaSugerida(tx.getCategoria());
                item.setOrigemSugestao(OrigemSugestaoStaging.MATCH_SISTEMA);
                String dataFmt = tx.getData() != null ? tx.getData().format(BR_DATE) : "";
                if (tx.getStatus() == StatusTransacao.PAGO) {
                    item.setJustificativaSugestao("Lançamento igual já PAGO no sistema (\"" + tx.getDescricao()
                            + "\" em " + dataFmt + ") — conciliar em 1 clique sem duplicar!");
                } else {
                    item.setJustificativaSugestao("Lançamento PENDENTE encontrado (\"" + tx.getDescricao()
                            + "\" em " + dataFmt + ") — confirmar em 1 clique para dar baixa.");
                }
                return;
            }
        }

        // 3. Match de Pagamento de Fatura de Cartão em aberto (em conta corrente/digital)
        if (isContaCorrente && isSaida && faturasAbertas != null && !faturasAbertas.isEmpty()) {
            boolean mencionaFatura = descNorm.contains("FATURA") || descNorm.contains("CARTAO");
            for (FaturaCartao f : faturasAbertas) {
                if (f.getValorTotal() != null && f.getValorTotal().compareTo(BigDecimal.ZERO) > 0) {
                    boolean mesmoValor = f.getValorTotal().subtract(valorAbs).abs().compareTo(new BigDecimal("0.05")) <= 0;
                    long diffDias = Math.abs(ChronoUnit.DAYS.between(item.getDataOriginal(), f.getDataVencimento()));
                    if (mesmoValor && (mencionaFatura || diffDias <= 10)) {
                        item.setAcaoSugerida(AcaoStaging.CONCILIAR_FATURA);
                        item.setMatchSugeridoTipo(TipoMatchStaging.FATURA_CARTAO);
                        item.setMatchSugeridoId(f.getId());
                        item.setOrigemSugestao(OrigemSugestaoStaging.MATCH_SISTEMA);
                        String nomeCartao = f.getCartao() != null && f.getCartao().getConta() != null
                                ? f.getCartao().getConta().getNome() : "Cartão";
                        item.setJustificativaSugestao(String.format(
                                "Bate com Fatura %s %02d/%d (R$ %s) — confirmar quitação em 1 clique sem duplicar.",
                                nomeCartao, f.getMesReferencia(), f.getAnoReferencia(), f.getValorTotal().toPlainString()
                        ));
                        return;
                    }
                }
            }
        }

        // 4. Match de Parcela de Dívida / Boleto pendente (/dividas)
        if (isContaCorrente) {
            TipoDivida tipoDivida = isSaida ? TipoDivida.A_PAGAR : TipoDivida.A_RECEBER;
            LocalDate inicio = item.getDataOriginal().minusDays(10);
            LocalDate fim = item.getDataOriginal().plusDays(10);
            List<ParcelaDivida> parcelas = parcelaDividaRepository.findTodasParcelasPorPeriodoETipo(
                    tenantId, inicio, fim, tipoDivida
            );
            for (ParcelaDivida p : parcelas) {
                if (p.getStatus() != StatusTransacao.PENDENTE || p.getValor() == null) continue;
                boolean mesmoValor = p.getValor().subtract(valorAbs).abs().compareTo(new BigDecimal("0.05")) <= 0;
                String divNorm = StagingNormalizer.normalizarDescricao(p.getDivida().getDescricao());
                boolean descParecida = divNorm.length() >= 4 && (descNorm.contains(divNorm) || divNorm.contains(descNorm));
                if (mesmoValor || descParecida) {
                    item.setAcaoSugerida(AcaoStaging.CONCILIAR_DIVIDA);
                    item.setMatchSugeridoTipo(TipoMatchStaging.PARCELA_DIVIDA);
                    item.setMatchSugeridoId(p.getId());
                    item.setOrigemSugestao(OrigemSugestaoStaging.MATCH_SISTEMA);
                    item.setJustificativaSugestao("Parcela #" + p.getNumeroParcela() + " de \""
                            + p.getDivida().getDescricao() + "\" em Boletos & Dívidas (prev. R$ "
                            + p.getValor().toPlainString() + ") — quitar pelo valor real em 1 clique.");
                    return;
                }
            }
        }

        // 5. Match de Recorrência Ativa (/recorrencias — inclusive contas com valor estimado/variável)
        if (recorrenciasAtivas != null && !recorrenciasAtivas.isEmpty()) {
            TipoTransacao tipoEsperado = isSaida ? TipoTransacao.DESPESA : TipoTransacao.RECEITA;
            for (TransacaoRecorrente rec : recorrenciasAtivas) {
                if (rec.getTipo() != tipoEsperado || rec.getValor() == null) continue;
                boolean mesmoValor = rec.getValor().subtract(valorAbs).abs().compareTo(new BigDecimal("0.05")) <= 0;
                boolean ehValorEstimado = Boolean.TRUE.equals(rec.getValorVariavel());
                String recNorm = StagingNormalizer.normalizarDescricao(rec.getDescricao());
                boolean descParecida = recNorm.length() >= 3 && (descNorm.contains(recNorm) || recNorm.contains(descNorm));
                if (descParecida && (mesmoValor || ehValorEstimado)) {
                    item.setAcaoSugerida(AcaoStaging.CONCILIAR_RECORRENCIA);
                    item.setMatchSugeridoTipo(TipoMatchStaging.RECORRENCIA);
                    item.setMatchSugeridoId(rec.getId());
                    item.setCategoriaSugerida(rec.getCategoria());
                    item.setOrigemSugestao(OrigemSugestaoStaging.MATCH_SISTEMA);
                    item.setJustificativaSugestao(ehValorEstimado
                            ? "Conta fixa \"" + rec.getDescricao() + "\" (valor estimado R$ " + rec.getValor().toPlainString()
                              + ") — conciliar atualizando para o valor real do extrato."
                            : "Combina com conta fixa \"" + rec.getDescricao() + "\" — conciliar recorrência.");
                    return;
                }
            }
        }

        // 6. Detecção automática de Cofrinhos / Caixinhas / Reservas (Transferência neutra ↔ Poupança)
        if (isContaCorrente && isMovimentacaoCofrinho(descNorm)) {
            Long origemId = item.getContaDestinoImportacao().getId();
            Conta contaCofrinho = encontrarContaCofrinhoOuPoupanca(contasTenant, origemId);
            item.setAcaoSugerida(AcaoStaging.TRANSFERENCIA);
            item.setOrigemSugestao(OrigemSugestaoStaging.MATCH_SISTEMA);
            if (contaCofrinho != null) {
                item.setContaDestinoSugerida(contaCofrinho);
                item.setMatchSugeridoTipo(TipoMatchStaging.CONTA_DESTINO);
                item.setMatchSugeridoId(contaCofrinho.getId());
                item.setJustificativaSugestao(isSaida
                        ? "Cofrinho/Reserva detectado → Transferência para \"" + contaCofrinho.getNome() + "\" (não conta como gasto)."
                        : "Resgate de Cofrinho/Reserva → Transferência de \"" + contaCofrinho.getNome() + "\" (não conta como ganho).");
            } else {
                item.setJustificativaSugestao(isSaida
                        ? "Cofrinho/Reserva detectado — selecione sua conta Poupança/Cofrinho para registrar como Transferência neutra."
                        : "Resgate de Cofrinho/Reserva detectado — selecione sua conta Poupança/Cofrinho para registrar como Transferência neutra.");
            }
            return;
        }

        // 7. Detecção de Transferência / Aporte entre contas próprias (incl. Investimentos)
        if (isContaCorrente && contasTenant != null && !contasTenant.isEmpty()) {
            Long origemId = item.getContaDestinoImportacao().getId();
            for (Conta outra : contasTenant) {
                if (outra.getId().equals(origemId) || !Boolean.TRUE.equals(outra.getAtiva())) continue;
                if (outra.getTipo() == TipoConta.CARTAO_CREDITO) continue;

                String nomeOutraNorm = StagingNormalizer.normalizarDescricao(outra.getNome());
                if (nomeOutraNorm.length() >= 3 && descNorm.contains(nomeOutraNorm)) {
                    item.setAcaoSugerida(AcaoStaging.TRANSFERENCIA);
                    item.setContaDestinoSugerida(outra);
                    item.setMatchSugeridoTipo(TipoMatchStaging.CONTA_DESTINO);
                    item.setMatchSugeridoId(outra.getId());
                    item.setOrigemSugestao(OrigemSugestaoStaging.MATCH_SISTEMA);
                    String rotulo = outra.getTipo() == TipoConta.INVESTIMENTO ? "Aporte / Resgate" : "Transferência entre contas próprias";
                    item.setJustificativaSugestao(rotulo + " detectado para \"" + outra.getNome() + "\" — confirmar em 1 clique.");
                    return;
                }
            }
        }
    }

    /**
     * Procura, no mesmo cartão, uma parcela já registrada que corresponda à linha da fatura.
     * - Linha parcelada (N/M): mesma parcela N de M, mesmo valor e mesma compra (descrição ou data compatível).
     * - Linha à vista: compra de 1x com mesmo valor e data a até 5 dias.
     */
    private boolean sugerirConciliacaoCompraCartao(
            ItemImportado item, Long tenantId, BigDecimal valorAbs, String descNorm
    ) {
        BigDecimal tol = new BigDecimal("0.05");
        List<Parcela> candidatas = parcelaRepository.findCandidatasConciliacaoCartao(
                tenantId, item.getCartaoDestinoImportacao().getId(), valorAbs.subtract(tol), valorAbs.add(tol));
        if (candidatas.isEmpty()) return false;

        Integer num = item.getParcelaAtual();
        Integer total = item.getTotalParcelas();
        boolean linhaParcelada = total != null && total > 1 && num != null;
        String base = StagingNormalizer.extrairPadraoRegra(item.getDescricaoOriginal());

        for (Parcela p : candidatas) {
            Transacao t = p.getTransacao();
            if (t == null || t.getData() == null || p.getNumeroParcela() == null || p.getTotalParcelas() == null) continue;
            if (itemRepository.existsParcelaJaConciliada(tenantId, p.getId())) continue;

            String txNorm = StagingNormalizer.extrairPadraoRegra(t.getDescricao());
            boolean descParecida = base.length() >= 4 && txNorm.length() >= 4
                    && (base.contains(txNorm) || txNorm.contains(base));

            boolean combina;
            if (linhaParcelada) {
                long diasCompra = Math.abs(ChronoUnit.DAYS.between(t.getData(), item.getDataOriginal()));
                long diasParcela = Math.abs(ChronoUnit.DAYS.between(t.getData().plusMonths(num - 1L), item.getDataOriginal()));
                combina = p.getTotalParcelas().equals(total) && p.getNumeroParcela().equals(num)
                        && (descParecida || diasCompra <= 7 || diasParcela <= 7);
            } else {
                long dias = Math.abs(ChronoUnit.DAYS.between(t.getData(), item.getDataOriginal()));
                combina = p.getTotalParcelas() == 1 && dias <= 5;
            }
            if (!combina) continue;

            item.setAcaoSugerida(AcaoStaging.CONCILIAR_TRANSACAO);
            item.setMatchSugeridoTipo(TipoMatchStaging.PARCELA_CARTAO);
            item.setMatchSugeridoId(p.getId());
            item.setCategoriaSugerida(t.getCategoria());
            item.setOrigemSugestao(OrigemSugestaoStaging.MATCH_SISTEMA);
            item.setJustificativaSugestao("Compra já registrada no cartão (\"" + t.getDescricao() + "\" "
                    + p.getNumeroParcela() + "/" + p.getTotalParcelas() + ", R$ " + p.getValorParcela().toPlainString()
                    + ") — conciliar em 1 clique sem duplicar!");
            return true;
        }
        return false;
    }

    public boolean isPagamentoRecebidoFatura(String descNorm) {
        if (descNorm == null || descNorm.isBlank()) return false;
        return descNorm.contains("PAGAMENTO RECEBIDO")
                || descNorm.contains("PAGAMENTO EFETUADO")
                || descNorm.contains("OBRIGADO PELO PAGAMENTO")
                || descNorm.contains("PAGAMENTO DE FATURA")
                || descNorm.contains("CREDITO PAGAMENTO")
                || descNorm.contains("PAGAMENTO FATURA");
    }

    public boolean isMovimentacaoCofrinho(String descNorm) {
        if (descNorm == null || descNorm.isBlank()) return false;
        for (String kw : COFRINHO_KEYWORDS) {
            if (descNorm.contains(kw)) return true;
        }
        return false;
    }

    private Conta encontrarContaCofrinhoOuPoupanca(List<Conta> contasTenant, Long origemId) {
        if (contasTenant == null) return null;
        Conta fallbackPoupanca = null;
        for (Conta c : contasTenant) {
            if (c.getId().equals(origemId) || !Boolean.TRUE.equals(c.getAtiva())) continue;
            if (c.getTipo() == TipoConta.CARTAO_CREDITO) continue;
            String nomeNorm = StagingNormalizer.normalizarDescricao(c.getNome());
            if (nomeNorm.contains("COFRINHO") || nomeNorm.contains("RESERVA") || nomeNorm.contains("CAIXINHA")) {
                return c;
            }
            if (c.getTipo() == TipoConta.POUPANCA && fallbackPoupanca == null) {
                fallbackPoupanca = c;
            }
        }
        return fallbackPoupanca;
    }

    public List<FaturaCartao> carregarFaturasAbertas(Long tenantId) {
        return faturaRepository.findByTenantIdAndStatusIn(
                tenantId, List.of(StatusFatura.ABERTA, StatusFatura.FECHADA, StatusFatura.ATRASADA)
        );
    }

    public List<TransacaoRecorrente> carregarRecorrenciasAtivas(Long tenantId) {
        return recorrenteRepository.findByAtivaTrueAndTenantId(tenantId);
    }

    public List<Conta> carregarContasTenant() {
        return contaRepository.findAll();
    }
}
