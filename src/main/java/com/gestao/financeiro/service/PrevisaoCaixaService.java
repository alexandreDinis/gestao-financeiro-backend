package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.request.PrevisaoAjusteRequest;
import com.gestao.financeiro.dto.response.AjusteManualDTO;
import com.gestao.financeiro.dto.response.EstimativaPorCategoriaDTO;
import com.gestao.financeiro.dto.response.EstimativaVariavelDTO;
import com.gestao.financeiro.dto.response.ItemPrevisaoDetalhamentoDTO;
import com.gestao.financeiro.dto.response.MarcoPrevisaoDTO;
import com.gestao.financeiro.dto.response.PrevisaoMesResponse;
import com.gestao.financeiro.dto.response.RelatorioPrevisaoResponse;
import com.gestao.financeiro.entity.Conta;
import com.gestao.financeiro.entity.Divida;
import com.gestao.financeiro.entity.Parcela;
import com.gestao.financeiro.entity.ParcelaDivida;
import com.gestao.financeiro.entity.PrevisaoAjuste;
import com.gestao.financeiro.entity.TransacaoRecorrente;
import com.gestao.financeiro.entity.enums.ModalidadeDivida;
import com.gestao.financeiro.entity.enums.StatusDivida;
import com.gestao.financeiro.entity.enums.StatusTransacao;
import com.gestao.financeiro.entity.enums.TipoConta;
import com.gestao.financeiro.entity.enums.TipoDivida;
import com.gestao.financeiro.entity.enums.TipoTransacao;
import com.gestao.financeiro.repository.ContaRepository;
import com.gestao.financeiro.repository.DividaRepository;
import com.gestao.financeiro.repository.ParcelaDividaRepository;
import com.gestao.financeiro.repository.ParcelaRepository;
import com.gestao.financeiro.repository.PrevisaoAjusteRepository;
import com.gestao.financeiro.repository.TransacaoRecorrenteRepository;
import com.gestao.financeiro.repository.TransacaoRepository;
import com.gestao.financeiro.repository.projection.GastoMensalCategoriaProjection;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class PrevisaoCaixaService {

    private final ContaRepository contaRepository;
    private final TransacaoRecorrenteRepository transacaoRecorrenteRepository;
    private final PrevisaoAjusteRepository previsaoAjusteRepository;
    private final TransacaoRepository transacaoRepository;
    private final ParcelaDividaRepository parcelaDividaRepository;
    private final ParcelaRepository parcelaRepository;
    private final DividaRepository dividaRepository;

    @Transactional(readOnly = true)
    public RelatorioPrevisaoResponse gerarPrevisao(int mesesParaFrente) {
        Long tenantId = TenantContext.getTenantId();
        LocalDate hoje = LocalDate.now(ZoneId.of("America/Sao_Paulo"));
        YearMonth mesAtual = YearMonth.from(hoje);

        // 1. Saldo inicial real (contas bancárias ativas, exceto cartão de crédito)
        List<Conta> contas = contaRepository.findByAtivaTrue(Pageable.unpaged()).getContent();
        BigDecimal saldoInicialReal = contas.stream()
                .filter(c -> c.getTipo() != TipoConta.CARTAO_CREDITO && c.getTipo() != TipoConta.INVESTIMENTO)
                .map(c -> {
                    BigDecimal s = contaRepository.calcularSaldo(c.getId());
                    return s != null ? s : nvl(c.getSaldoInicial());
                })
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // 2. Estimativas Variáveis baseadas nos últimos 3 meses fechados
        YearMonth mesPassado = mesAtual.minusMonths(1);
        LocalDate fimVariaveis = mesPassado.atEndOfMonth();
        LocalDate inicioVariaveis = mesPassado.minusMonths(2).atDay(1);

        EstimativaVariavelDTO estimativaDespesaBase = calcularEstimativaPorCategoria(
                transacaoRepository.somarGastosVariaveisMensaisPorCategoria(inicioVariaveis, fimVariaveis),
                inicioVariaveis,
                fimVariaveis
        );
        EstimativaVariavelDTO estimativaReceitaBase = calcularEstimativaPorCategoria(
                transacaoRepository.somarReceitasVariaveisMensaisPorCategoria(inicioVariaveis, fimVariaveis),
                inicioVariaveis,
                fimVariaveis
        );

        // 3. Dados fixos / dívidas recorrentes e saldo aberto
        List<TransacaoRecorrente> recorrencias = transacaoRecorrenteRepository.findByAtivaTrueAndTenantId(tenantId);
        List<Divida> dividasRecorrentes = dividaRepository.findByRecorrenteTrue();
        List<Divida> dividasSaldoAberto = dividaRepository.findByModalidadeAndStatusNot(
                ModalidadeDivida.SALDO_ABERTO,
                StatusDivida.PAGA
        );
        Map<Long, BigDecimal> saldoAbertoRestanteMap = new HashMap<>();
        for (Divida d : dividasSaldoAberto) {
            saldoAbertoRestanteMap.put(d.getId(), nvl(d.getValorRestante()));
        }

        // Mapa de última parcela por dívida (para detectar marcos de alívio)
        Map<Long, Integer> maxParcelaPorDivida = new HashMap<>();

        List<PrevisaoMesResponse> meses = new ArrayList<>();
        List<MarcoPrevisaoDTO> marcos = new ArrayList<>();
        Set<String> marcosKeys = new HashSet<>();
        BigDecimal saldoCorrente = saldoInicialReal;

        for (int i = 0; i < mesesParaFrente; i++) {
            YearMonth ref = mesAtual.plusMonths(i);
            String mesKey = ref.getYear() + "-" + String.format("%02d", ref.getMonthValue());
            LocalDate inicio = ref.atDay(1);
            LocalDate fim = ref.atEndOfMonth();
            boolean isMesAtual = (i == 0);
            int diasNoMes = ref.lengthOfMonth();
            int diasRestantes = isMesAtual ? Math.max(0, diasNoMes - hoje.getDayOfMonth()) : diasNoMes;

            List<ItemPrevisaoDetalhamentoDTO> detalhamentoReceitas = new ArrayList<>();
            List<ItemPrevisaoDetalhamentoDTO> detalhamentoDespesas = new ArrayList<>();
            List<ItemPrevisaoDetalhamentoDTO> detalhamentoCartao = new ArrayList<>();

            // ── Camada 1: Dívidas & Financiamentos ────────────────────────────
            BigDecimal entradasDividas = BigDecimal.ZERO;
            BigDecimal saidasDividas = BigDecimal.ZERO;

            List<ParcelaDivida> listDividasReceber = parcelaDividaRepository.findTodasParcelasPorPeriodoETipo(
                    tenantId, inicio, fim, TipoDivida.A_RECEBER);
            for (ParcelaDivida pd : listDividasReceber) {
                if (Boolean.TRUE.equals(pd.getDivida().getPausarPrevisao())) continue;
                if (isMesAtual && pd.getStatus() == StatusTransacao.PAGO) continue;
                BigDecimal val = nvl(pd.getValor());
                entradasDividas = entradasDividas.add(val);
                String pessoaNome = pd.getDivida().getPessoa() != null ? pd.getDivida().getPessoa().getNome() : "Pessoa";
                detalhamentoReceitas.add(new ItemPrevisaoDetalhamentoDTO(
                        pessoaNome + " - " + pd.getDivida().getDescricao(), val, "DIVIDA"));
            }

            List<ParcelaDivida> listDividasPagar = parcelaDividaRepository.findTodasParcelasPorPeriodoETipo(
                    tenantId, inicio, fim, TipoDivida.A_PAGAR);
            for (ParcelaDivida pd : listDividasPagar) {
                if (Boolean.TRUE.equals(pd.getDivida().getPausarPrevisao())) continue;
                if (isMesAtual && pd.getStatus() == StatusTransacao.PAGO) continue;

                BigDecimal val = nvl(pd.getValor());
                saidasDividas = saidasDividas.add(val);
                String desc = pd.getDivida().getDescricao();
                if (pd.getNumeroParcela() != null) {
                    desc += " (Parcela " + pd.getNumeroParcela() + ")";
                }
                desc += " [Dívida]";
                detalhamentoDespesas.add(new ItemPrevisaoDetalhamentoDTO(desc, val, "DIVIDA"));

                // Detectar marco de alívio: última parcela da dívida
                Divida d = pd.getDivida();
                if (!Boolean.TRUE.equals(d.getRecorrente())
                        && d.getModalidade() != ModalidadeDivida.SALDO_ABERTO
                        && pd.getNumeroParcela() != null
                        && val.compareTo(BigDecimal.valueOf(100)) >= 0) {
                    int maxNum = maxParcelaPorDivida.computeIfAbsent(d.getId(), id ->
                            d.getParcelas() != null
                                    ? d.getParcelas().stream()
                                        .map(ParcelaDivida::getNumeroParcela)
                                        .filter(n -> n != null)
                                        .max(Integer::compareTo)
                                        .orElse(0)
                                    : 0
                    );
                    if (maxNum > 1 && pd.getNumeroParcela().equals(maxNum)) {
                        String key = "DIVIDA-" + d.getId();
                        if (marcosKeys.add(key)) {
                            marcos.add(new MarcoPrevisaoDTO(
                                    mesKey,
                                    d.getDescricao() + " quita última parcela (#" + maxNum + ")",
                                    val,
                                    "DIVIDA"
                            ));
                        }
                    }
                }
            }

            // Dívidas recorrentes sem parcela física gerada
            for (Divida d : dividasRecorrentes) {
                if (Boolean.TRUE.equals(d.getPausarPrevisao())) continue;
                if (d.getDataInicio() != null && YearMonth.from(d.getDataInicio()).isAfter(ref)) continue;
                if (d.getDataFim() != null && YearMonth.from(d.getDataFim()).isBefore(ref)) continue;

                boolean jaTemParcela = listDividasReceber.stream().anyMatch(p -> p.getDivida().getId().equals(d.getId()))
                        || listDividasPagar.stream().anyMatch(p -> p.getDivida().getId().equals(d.getId()));
                if (!jaTemParcela) {
                    BigDecimal valor = d.getValorParcelaRecorrente() != null ? d.getValorParcelaRecorrente() : d.getValorTotal();
                    if (d.getTipo() == TipoDivida.A_RECEBER) {
                        entradasDividas = entradasDividas.add(valor);
                        String pessoaNome = d.getPessoa() != null ? d.getPessoa().getNome() : "Pessoa";
                        detalhamentoReceitas.add(new ItemPrevisaoDetalhamentoDTO(
                                pessoaNome + " - " + d.getDescricao() + " [Recorrente]", valor, "DIVIDA"));
                    } else if (d.getTipo() == TipoDivida.A_PAGAR) {
                        saidasDividas = saidasDividas.add(valor);
                        detalhamentoDespesas.add(new ItemPrevisaoDetalhamentoDTO(
                                d.getDescricao() + " [Recorrente]", valor, "DIVIDA"));
                    }
                }
            }

            // Dívidas SALDO_ABERTO com parcela mensal de referência até zerar saldo
            for (Divida d : dividasSaldoAberto) {
                if (Boolean.TRUE.equals(d.getPausarPrevisao())) continue;
                BigDecimal restante = saldoAbertoRestanteMap.getOrDefault(d.getId(), BigDecimal.ZERO);
                BigDecimal refMensal = nvl(d.getValorParcelaRecorrente());
                if (restante.compareTo(BigDecimal.ZERO) <= 0 || refMensal.compareTo(BigDecimal.ZERO) <= 0) continue;
                if (d.getDataInicio() != null && YearMonth.from(d.getDataInicio()).isAfter(ref)) continue;

                boolean jaPagouNesteMes = listDividasReceber.stream().anyMatch(p -> p.getDivida().getId().equals(d.getId()))
                        || listDividasPagar.stream().anyMatch(p -> p.getDivida().getId().equals(d.getId()));
                if (jaPagouNesteMes) continue;

                BigDecimal valorProjetado = restante.min(refMensal);
                saldoAbertoRestanteMap.put(d.getId(), restante.subtract(valorProjetado));

                if (d.getTipo() == TipoDivida.A_RECEBER) {
                    entradasDividas = entradasDividas.add(valorProjetado);
                    String pessoaNome = d.getPessoa() != null ? d.getPessoa().getNome() : "Pessoa";
                    detalhamentoReceitas.add(new ItemPrevisaoDetalhamentoDTO(
                            pessoaNome + " - " + d.getDescricao() + " [Saldo Aberto]", valorProjetado, "DIVIDA"));
                } else if (d.getTipo() == TipoDivida.A_PAGAR) {
                    saidasDividas = saidasDividas.add(valorProjetado);
                    detalhamentoDespesas.add(new ItemPrevisaoDetalhamentoDTO(
                            d.getDescricao() + " [Saldo Aberto]", valorProjetado, "DIVIDA"));
                }
            }

            // ── Camada 2: Recorrências Ativas ─────────────────────────────────
            BigDecimal entradasRecorrente = BigDecimal.ZERO;
            BigDecimal saidasRecorrente = BigDecimal.ZERO;

            for (TransacaoRecorrente rec : recorrencias) {
                if (rec.getDataInicio() != null && YearMonth.from(rec.getDataInicio()).isAfter(ref)) continue;
                if (rec.getDataFim() != null && YearMonth.from(rec.getDataFim()).isBefore(ref)) continue;
                if (isMesAtual && transacaoRepository.existsRecorrenciaPagaNaReferencia(rec.getId(), ref)) {
                    continue; // já refletida no saldo atual deste mês
                }

                BigDecimal valor = nvl(rec.getValor());
                if (rec.getTipo() == TipoTransacao.RECEITA) {
                    entradasRecorrente = entradasRecorrente.add(valor);
                    detalhamentoReceitas.add(new ItemPrevisaoDetalhamentoDTO(
                            rec.getDescricao() + " (Recorrência)", valor, "RECORRENCIA"));
                } else {
                    saidasRecorrente = saidasRecorrente.add(valor);
                    detalhamentoDespesas.add(new ItemPrevisaoDetalhamentoDTO(
                            rec.getDescricao() + " (Recorrência)", valor, "RECORRENCIA"));
                }
            }

            // ── Camada 3: Compromissos do Cartão (Parcelamentos contratados) ──
            BigDecimal despesasCartaoParcelado = BigDecimal.ZERO;
            List<Parcela> parcelasCartao = parcelaRepository.findParcelasCartaoParceladasPendentesPorPeriodo(
                    tenantId, inicio, fim);

            for (Parcela p : parcelasCartao) {
                BigDecimal val = nvl(p.getValorParcela());
                despesasCartaoParcelado = despesasCartaoParcelado.add(val);
                String descParcela = p.getTransacao().getDescricao()
                        + " (" + p.getNumeroParcela() + "/" + p.getTotalParcelas() + ")";
                detalhamentoCartao.add(new ItemPrevisaoDetalhamentoDTO(descParcela, val, "CARTAO"));

                // Marco de alívio para parcelamentos relevantes (>= R$ 100/mês) que terminam no horizonte
                if (p.getNumeroParcela() != null
                        && p.getTotalParcelas() != null
                        && p.getNumeroParcela().equals(p.getTotalParcelas())
                        && val.compareTo(BigDecimal.valueOf(100)) >= 0) {
                    String key = "CARTAO-" + p.getTransacao().getId();
                    if (marcosKeys.add(key)) {
                        marcos.add(new MarcoPrevisaoDTO(
                                mesKey,
                                p.getTransacao().getDescricao() + " quita (" + p.getTotalParcelas() + "/" + p.getTotalParcelas() + ")",
                                val,
                                "CARTAO"
                        ));
                    }
                }
            }

            // ── Camada 4: Variáveis Estimados (proporcionais no mês atual) ────
            BigDecimal fatorMes = isMesAtual
                    ? BigDecimal.valueOf(diasRestantes).divide(BigDecimal.valueOf(diasNoMes), 6, RoundingMode.HALF_UP)
                    : BigDecimal.ONE;

            EstimativaVariavelDTO estimativaDespesaMes = escalarEstimativa(estimativaDespesaBase, fatorMes);
            EstimativaVariavelDTO estimativaReceitaMes = escalarEstimativa(estimativaReceitaBase, fatorMes);

            BigDecimal receitasFixas = entradasRecorrente.add(entradasDividas);
            BigDecimal despesasFixas = saidasRecorrente.add(saidasDividas);

            // Ajustes Manuais
            PrevisaoAjuste ajuste = previsaoAjusteRepository.findByTenantIdAndMesAndAno(
                    tenantId, ref.getMonthValue(), ref.getYear()).orElse(new PrevisaoAjuste());
            BigDecimal ajusteEntrada = nvl(ajuste.getAjusteEntrada());
            BigDecimal ajusteSaida = nvl(ajuste.getAjusteSaida());
            AjusteManualDTO ajusteManual = new AjusteManualDTO(ajusteEntrada, ajusteSaida);

            BigDecimal totalDespesasEstimadas = despesasFixas
                    .add(despesasCartaoParcelado)
                    .add(estimativaDespesaMes.valor());

            BigDecimal saldoFinal = saldoCorrente
                    .add(receitasFixas)
                    .add(estimativaReceitaMes.valor())
                    .subtract(totalDespesasEstimadas)
                    .add(ajusteEntrada)
                    .subtract(ajusteSaida);

            meses.add(new PrevisaoMesResponse(
                    mesKey,
                    isMesAtual,
                    diasRestantes,
                    saldoCorrente,
                    receitasFixas,
                    detalhamentoReceitas,
                    estimativaReceitaMes,
                    despesasFixas,
                    detalhamentoDespesas,
                    despesasCartaoParcelado,
                    detalhamentoCartao,
                    estimativaDespesaMes,
                    totalDespesasEstimadas,
                    ajusteManual,
                    saldoFinal
            ));

            saldoCorrente = saldoFinal;
        }

        marcos.sort(Comparator.comparing(MarcoPrevisaoDTO::mes)
                .thenComparing(MarcoPrevisaoDTO::valorMensalLiberado, Comparator.reverseOrder()));

        return new RelatorioPrevisaoResponse(saldoInicialReal, meses, marcos);
    }

    @Transactional
    public void salvarAjuste(PrevisaoAjusteRequest request) {
        Long tenantId = TenantContext.getTenantId();
        PrevisaoAjuste ajuste = previsaoAjusteRepository.findByTenantIdAndMesAndAno(tenantId, request.mes(), request.ano())
                .orElseGet(() -> PrevisaoAjuste.builder()
                        .tenantId(tenantId)
                        .mes(request.mes())
                        .ano(request.ano())
                        .build());

        ajuste.setAjusteEntrada(request.ajusteEntrada() != null ? request.ajusteEntrada() : BigDecimal.ZERO);
        ajuste.setAjusteSaida(request.ajusteSaida() != null ? request.ajusteSaida() : BigDecimal.ZERO);

        previsaoAjusteRepository.save(ajuste);
    }

    @Transactional
    public void limparAjustes() {
        Long tenantId = TenantContext.getTenantId();
        previsaoAjusteRepository.deleteByTenantId(tenantId);
        log.info("[tenant={}] Ajustes manuais da previsão de caixa limpos", tenantId);
    }

    private BigDecimal nvl(BigDecimal valor) {
        return valor == null ? BigDecimal.ZERO : valor;
    }

    private EstimativaVariavelDTO escalarEstimativa(EstimativaVariavelDTO base, BigDecimal fator) {
        if (fator.compareTo(BigDecimal.ONE) == 0) return base;
        BigDecimal valor = base.valor().multiply(fator).setScale(2, RoundingMode.HALF_UP);
        BigDecimal min = base.minimo().multiply(fator).setScale(2, RoundingMode.HALF_UP);
        BigDecimal max = base.maximo().multiply(fator).setScale(2, RoundingMode.HALF_UP);
        List<EstimativaPorCategoriaDTO> cats = base.porCategoria().stream()
                .map(c -> new EstimativaPorCategoriaDTO(
                        c.categoriaId(),
                        c.nome(),
                        c.media().multiply(fator).setScale(2, RoundingMode.HALF_UP)
                ))
                .toList();
        return new EstimativaVariavelDTO(valor, min, max, base.mesesConsiderados(), cats);
    }

    private EstimativaVariavelDTO calcularEstimativaPorCategoria(
            List<GastoMensalCategoriaProjection> registros,
            LocalDate inicio,
            LocalDate fim) {
        YearMonth ymInicio = YearMonth.from(inicio);
        YearMonth ymFim = YearMonth.from(fim);
        List<YearMonth> meses = new ArrayList<>();
        YearMonth current = ymInicio;
        while (!current.isAfter(ymFim)) {
            meses.add(current);
            current = current.plusMonths(1);
        }

        Map<YearMonth, BigDecimal> totaisPorMes = new HashMap<>();
        Map<Long, String> nomes = new HashMap<>();
        Map<Long, BigDecimal> somaPorCategoria = new HashMap<>();

        for (GastoMensalCategoriaProjection g : registros) {
            YearMonth ym = YearMonth.of(g.getAno(), g.getMes());
            totaisPorMes.put(ym, totaisPorMes.getOrDefault(ym, BigDecimal.ZERO).add(g.getTotal()));
            nomes.put(g.getCategoriaId(), g.getNomeCategoria());
            somaPorCategoria.put(g.getCategoriaId(),
                    somaPorCategoria.getOrDefault(g.getCategoriaId(), BigDecimal.ZERO).add(g.getTotal()));
        }

        int mesesComDados = 0;
        BigDecimal minGlobal = null;
        BigDecimal maxGlobal = null;
        BigDecimal somaGlobal = BigDecimal.ZERO;

        for (YearMonth ym : meses) {
            BigDecimal totalMes = totaisPorMes.getOrDefault(ym, BigDecimal.ZERO);
            if (totalMes.compareTo(BigDecimal.ZERO) > 0) {
                mesesComDados++;
                somaGlobal = somaGlobal.add(totalMes);
                if (minGlobal == null || totalMes.compareTo(minGlobal) < 0) minGlobal = totalMes;
                if (maxGlobal == null || totalMes.compareTo(maxGlobal) > 0) maxGlobal = totalMes;
            }
        }

        if (mesesComDados == 0) mesesComDados = 1;
        if (minGlobal == null) minGlobal = BigDecimal.ZERO;
        if (maxGlobal == null) maxGlobal = BigDecimal.ZERO;

        BigDecimal mediaGlobal = somaGlobal.divide(BigDecimal.valueOf(mesesComDados), 2, RoundingMode.HALF_UP);

        List<EstimativaPorCategoriaDTO> categorias = new ArrayList<>();
        for (Map.Entry<Long, BigDecimal> entry : somaPorCategoria.entrySet()) {
            BigDecimal mediaCat = entry.getValue().divide(BigDecimal.valueOf(mesesComDados), 2, RoundingMode.HALF_UP);
            categorias.add(new EstimativaPorCategoriaDTO(entry.getKey(), nomes.get(entry.getKey()), mediaCat));
        }
        categorias.sort((a, b) -> b.media().compareTo(a.media()));

        return new EstimativaVariavelDTO(mediaGlobal, minGlobal, maxGlobal, mesesComDados, categorias);
    }
}
