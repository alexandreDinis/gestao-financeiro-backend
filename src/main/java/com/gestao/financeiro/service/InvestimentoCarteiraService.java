package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.request.AtualizarCotacaoRequest;
import com.gestao.financeiro.dto.request.CriarAtivoInvestimentoRequest;
import com.gestao.financeiro.dto.request.RegistrarMovimentacaoInvestimentoRequest;
import com.gestao.financeiro.dto.response.*;
import com.gestao.financeiro.entity.*;
import com.gestao.financeiro.entity.enums.*;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.exception.ResourceNotFoundException;
import com.gestao.financeiro.integration.pluggy.PluggyClient;
import com.gestao.financeiro.integration.pluggy.PluggyDtos;
import com.gestao.financeiro.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@Slf4j
public class InvestimentoCarteiraService {

    private static final BigDecimal META_RESERVA_PADRAO = new BigDecimal("74000.00");
    private static final BigDecimal META_PATRIMONIO_PADRAO = new BigDecimal("600000.00");

    private final AtivoInvestimentoRepository ativoRepository;
    private final PosicaoInvestimentoRepository posicaoRepository;
    private final MovimentacaoInvestimentoRepository movimentacaoRepository;
    private final ContaRepository contaRepository;
    private final MetaFinanceiraRepository metaRepository;
    private final ConexaoExternaService conexaoService;
    private final PluggyClient pluggyClient;
    private final AuditoriaService auditoriaService;

    public List<AtivoInvestimentoResponse> listarAtivos() {
        Long tenantId = requireTenant();
        return ativoRepository.findByTenantIdOrderByClasseAscCodigoAsc(tenantId)
                .stream()
                .map(this::toAtivoResponse)
                .toList();
    }

    @Transactional
    public AtivoInvestimentoResponse criarAtivo(CriarAtivoInvestimentoRequest req) {
        Long tenantId = requireTenant();
        String codigo = req.codigo().trim().toUpperCase(Locale.ROOT);
        Optional<AtivoInvestimento> existente = ativoRepository.findByTenantIdAndCodigoAndClasse(tenantId, codigo, req.classe());
        if (existente.isPresent()) {
            return toAtivoResponse(existente.get());
        }

        AtivoInvestimento ativo = AtivoInvestimento.builder()
                .codigo(codigo)
                .nome(req.nome().trim())
                .classe(req.classe())
                .moeda(req.moeda() != null && !req.moeda().isBlank() ? req.moeda().trim().toUpperCase(Locale.ROOT) : "BRL")
                .emissor(req.emissor() != null && !req.emissor().isBlank() ? req.emissor().trim() : null)
                .indexador(req.indexador() != null && !req.indexador().isBlank() ? req.indexador().trim().toUpperCase(Locale.ROOT) : null)
                .taxaContratada(req.taxaContratada())
                .dataVencimento(req.dataVencimento())
                .liquidez(req.liquidez() != null && !req.liquidez().isBlank() ? req.liquidez().trim() : null)
                .build();
        ativo.setTenantId(tenantId);
        return toAtivoResponse(ativoRepository.save(ativo));
    }

    /**
     * Registra movimentação (COMPRA, VENDA, APORTE, RESGATE, DIVIDENDO, JCP, RENDIMENTO, BONIFICACAO, DESDOBRAMENTO)
     * e recalcula a posição/preço médio pelo método do custo médio ponderado.
     */
    @Transactional
    public MovimentacaoInvestimentoResponse registrarMovimentacao(RegistrarMovimentacaoInvestimentoRequest req) {
        Long tenantId = requireTenant();
        AtivoInvestimento ativo = ativoRepository.findById(req.ativoId())
                .filter(a -> tenantId.equals(a.getTenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("Ativo de investimento", req.ativoId()));

        Conta contaInv = contaRepository.findById(req.contaInvestimentoId())
                .orElseThrow(() -> new ResourceNotFoundException("Conta de investimento", req.contaInvestimentoId()));
        if (contaInv.getTipo() != TipoConta.INVESTIMENTO) {
            throw new BusinessException("Selecione uma conta do tipo INVESTIMENTO para custódia do ativo.");
        }

        BigDecimal qtd = req.quantidade() != null ? req.quantidade() : BigDecimal.ZERO;
        BigDecimal precoUnit = req.precoUnitario();
        if (precoUnit == null && qtd.compareTo(BigDecimal.ZERO) > 0) {
            precoUnit = req.valorTotal().divide(qtd, 6, RoundingMode.HALF_UP);
        }

        MovimentacaoInvestimento mov = MovimentacaoInvestimento.builder()
                .ativo(ativo)
                .contaInvestimento(contaInv)
                .tipo(req.tipo())
                .data(req.data())
                .quantidade(req.quantidade())
                .precoUnitario(precoUnit)
                .valorTotal(req.valorTotal().setScale(2, RoundingMode.HALF_UP))
                .status("APROVADO")
                .build();
        mov.setTenantId(tenantId);
        mov = movimentacaoRepository.save(mov);

        // Atualiza snapshot de posição conforme regra contábil:
        // DIVIDENDO / JCP / RENDIMENTO / TAXA não alteram preço médio nem quantidade!
        if (req.tipo() == TipoMovimentacaoInvestimento.COMPRA
                || req.tipo() == TipoMovimentacaoInvestimento.APORTE
                || req.tipo() == TipoMovimentacaoInvestimento.VENDA
                || req.tipo() == TipoMovimentacaoInvestimento.RESGATE
                || req.tipo() == TipoMovimentacaoInvestimento.BONIFICACAO
                || req.tipo() == TipoMovimentacaoInvestimento.DESDOBRAMENTO) {
            atualizarPosicaoPorMovimentacao(tenantId, ativo, contaInv, req.tipo(), req.data(), qtd, precoUnit, req.valorTotal());
        }

        return toMovResponse(mov);
    }

    /**
     * Atualiza cotação / valor de mercado de uma posição gravando novo snapshot na data informada
     * (nunca sobrescreve snapshots de datas anteriores, preservando a evolução histórica).
     */
    @Transactional
    public PosicaoInvestimentoResponse atualizarCotacao(Long ativoId, AtualizarCotacaoRequest req) {
        Long tenantId = requireTenant();
        List<PosicaoInvestimento> ultimas = posicaoRepository.findUltimasPorAtivoEConta(
                tenantId, ativoId, req.contaInvestimentoId()
        );
        if (ultimas.isEmpty()) {
            throw new ResourceNotFoundException("Posição do ativo", ativoId);
        }
        PosicaoInvestimento base = ultimas.get(0);
        LocalDate dataRef = req.dataReferencia() != null ? req.dataReferencia() : LocalDate.now();

        BigDecimal precoAtual = req.precoAtual();
        BigDecimal valorBruto = req.valorBrutoAtual();
        if (valorBruto == null && precoAtual != null) {
            valorBruto = base.getQuantidade().multiply(precoAtual).setScale(2, RoundingMode.HALF_UP);
        } else if (precoAtual == null && valorBruto != null && base.getQuantidade().compareTo(BigDecimal.ZERO) > 0) {
            precoAtual = valorBruto.divide(base.getQuantidade(), 6, RoundingMode.HALF_UP);
        }
        if (valorBruto == null) {
            throw new BusinessException("Informe o preço atual ou o valor atual da posição.");
        }

        PosicaoInvestimento snapshot = posicaoRepository
                .findByTenantIdAndAtivoIdAndContaInvestimentoIdAndDataReferenciaAndFonte(
                        tenantId, ativoId, req.contaInvestimentoId(), dataRef, FontePosicaoInvestimento.MANUAL
                )
                .orElseGet(() -> {
                    PosicaoInvestimento p = PosicaoInvestimento.builder()
                            .ativo(base.getAtivo())
                            .contaInvestimento(base.getContaInvestimento())
                            .fonte(FontePosicaoInvestimento.MANUAL)
                            .dataReferencia(dataRef)
                            .build();
                    p.setTenantId(tenantId);
                    return p;
                });

        snapshot.setQuantidade(base.getQuantidade());
        snapshot.setPrecoMedio(base.getPrecoMedio());
        snapshot.setPrecoAtual(precoAtual);
        snapshot.setValorBrutoAtual(valorBruto.setScale(2, RoundingMode.HALF_UP));
        snapshot = posicaoRepository.save(snapshot);

        return toPosicaoResponse(snapshot, valorBruto);
    }

    public List<PosicaoInvestimentoResponse> listarPosicoes(LocalDate dataReferencia) {
        Long tenantId = requireTenant();
        List<PosicaoInvestimento> latest = obterPosicoesMaisRecentes(tenantId, dataReferencia);
        BigDecimal total = latest.stream()
                .map(PosicaoInvestimento::getValorBrutoAtual)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return latest.stream()
                .map(p -> toPosicaoResponse(p, total))
                .sorted(Comparator.comparing(PosicaoInvestimentoResponse::valorBrutoAtual).reversed())
                .toList();
    }

    public List<MovimentacaoInvestimentoResponse> listarMovimentacoes(
            Long ativoId,
            TipoMovimentacaoInvestimento tipo,
            LocalDate inicio,
            LocalDate fim
    ) {
        Long tenantId = requireTenant();
        return movimentacaoRepository.buscarComFiltros(tenantId, ativoId, tipo, inicio, fim)
                .stream()
                .map(this::toMovResponse)
                .toList();
    }

    public InvestimentoResumoResponse resumo() {
        Long tenantId = requireTenant();
        List<PosicaoInvestimento> allSnapshots = posicaoRepository.findAllByTenantAteData(tenantId, null);
        List<PosicaoInvestimento> latest = extrairPosicoesMaisRecentes(allSnapshots);

        BigDecimal patrimonioAtivos = latest.stream()
                .map(PosicaoInvestimento::getValorBrutoAtual)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal custoTotal = latest.stream()
                .map(p -> p.getQuantidade().multiply(p.getPrecoMedio()).setScale(2, RoundingMode.HALF_UP))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // Saldo contábil das contas INVESTIMENTO (fallback quando usuário ainda não detalhou todos os ativos)
        BigDecimal saldoContasInv = contaRepository.findAll().stream()
                .filter(c -> Boolean.TRUE.equals(c.getAtiva()) && c.getTipo() == TipoConta.INVESTIMENTO)
                .map(c -> {
                    BigDecimal s = contaRepository.calcularSaldo(c.getId());
                    return s != null ? s : BigDecimal.ZERO;
                })
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal patrimonioConsolidado = patrimonioAtivos.compareTo(BigDecimal.ZERO) > 0
                ? patrimonioAtivos
                : saldoContasInv;

        BigDecimal resultadoValor = patrimonioAtivos.subtract(custoTotal).setScale(2, RoundingMode.HALF_UP);
        BigDecimal resultadoPct = custoTotal.compareTo(BigDecimal.ZERO) > 0
                ? resultadoValor.multiply(BigDecimal.valueOf(100)).divide(custoTotal, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        LocalDate dozeMesesAtras = LocalDate.now().minusMonths(12);
        BigDecimal proventos12m = movimentacaoRepository.somarPorTiposDesde(
                tenantId,
                List.of(TipoMovimentacaoInvestimento.DIVIDENDO, TipoMovimentacaoInvestimento.JCP, TipoMovimentacaoInvestimento.RENDIMENTO),
                dozeMesesAtras
        );
        if (proventos12m == null) proventos12m = BigDecimal.ZERO;
        BigDecimal mediaMensalProv = proventos12m.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);

        // Alocação por classe
        Map<String, BigDecimal> porClasse = new LinkedHashMap<>();
        for (PosicaoInvestimento p : latest) {
            String cl = p.getAtivo().getClasse().name();
            porClasse.merge(cl, p.getValorBrutoAtual(), BigDecimal::add);
        }
        List<InvestimentoResumoResponse.AlocacaoClasse> alocacao = porClasse.entrySet().stream()
                .sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed())
                .map(e -> {
                    BigDecimal pct = patrimonioAtivos.compareTo(BigDecimal.ZERO) > 0
                            ? e.getValue().multiply(BigDecimal.valueOf(100)).divide(patrimonioAtivos, 2, RoundingMode.HALF_UP)
                            : BigDecimal.ZERO;
                    return new InvestimentoResumoResponse.AlocacaoClasse(e.getKey(), e.getValue(), pct);
                })
                .toList();

        // Evolução patrimonial mensal a partir dos snapshots históricos
        List<InvestimentoResumoResponse.PontoEvolucao> evolucao = montarEvolucaoMensal(allSnapshots);

        // Metas patrimoniais (usa MetaFinanceira vinculadas ou marcos padrão R$ 74k / R$ 600k)
        List<InvestimentoResumoResponse.ProgressoMeta> metas = montarProgressoMetas(patrimonioConsolidado, latest);

        return new InvestimentoResumoResponse(
                patrimonioAtivos,
                saldoContasInv,
                patrimonioConsolidado,
                custoTotal,
                resultadoValor,
                resultadoPct,
                proventos12m,
                mediaMensalProv,
                alocacao,
                evolucao,
                metas
        );
    }

    /**
     * Sincroniza posições de investimentos via Meu Pluggy (/investments?itemId=...)
     * gravando snapshots na data de hoje sem sobrescrever histórico anterior.
     */
    @Transactional
    public int sincronizarPluggy(Long conexaoId, Long contaInvestimentoId) {
        Long tenantId = requireTenant();
        ConexaoExterna conexao = conexaoService.findConexaoById(conexaoId);
        Conta contaInv = contaRepository.findById(contaInvestimentoId)
                .orElseThrow(() -> new ResourceNotFoundException("Conta de investimento", contaInvestimentoId));

        List<PluggyDtos.PluggyInvestment> remotos = pluggyClient.listarInvestimentos(conexao.getItemIdExterno());
        LocalDate hoje = LocalDate.now();
        int atualizados = 0;

        for (PluggyDtos.PluggyInvestment inv : remotos) {
            if (inv.balance() == null || inv.balance().compareTo(BigDecimal.ZERO) <= 0) continue;
            ClasseAtivo classe = mapearClassePluggy(inv.type(), inv.subtype());
            String codigo = inv.code().trim().toUpperCase(Locale.ROOT);

            AtivoInvestimento ativo = ativoRepository.findByTenantIdAndCodigoAndClasse(tenantId, codigo, classe)
                    .orElseGet(() -> {
                        AtivoInvestimento a = AtivoInvestimento.builder()
                                .codigo(codigo)
                                .nome(inv.name())
                                .classe(classe)
                                .moeda(inv.currencyCode())
                                .emissor(inv.issuer())
                                .indexador(inv.rateType())
                                .taxaContratada(inv.rate())
                                .dataVencimento(inv.dueDate())
                                .build();
                        a.setTenantId(tenantId);
                        return ativoRepository.save(a);
                    });

            PosicaoInvestimento pos = posicaoRepository
                    .findByTenantIdAndAtivoIdAndContaInvestimentoIdAndDataReferenciaAndFonte(
                            tenantId, ativo.getId(), contaInv.getId(), hoje, FontePosicaoInvestimento.PLUGGY
                    )
                    .orElseGet(() -> {
                        PosicaoInvestimento p = PosicaoInvestimento.builder()
                                .ativo(ativo)
                                .contaInvestimento(contaInv)
                                .dataReferencia(hoje)
                                .fonte(FontePosicaoInvestimento.PLUGGY)
                                .build();
                        p.setTenantId(tenantId);
                        return p;
                    });

            BigDecimal qtd = inv.quantity() != null && inv.quantity().compareTo(BigDecimal.ZERO) > 0
                    ? inv.quantity() : BigDecimal.ONE;
            BigDecimal precoAtual = inv.value() != null && inv.value().compareTo(BigDecimal.ZERO) > 0
                    ? inv.value()
                    : inv.balance().divide(qtd, 6, RoundingMode.HALF_UP);

            pos.setQuantidade(qtd);
            if (pos.getPrecoMedio() == null || pos.getPrecoMedio().compareTo(BigDecimal.ZERO) == 0) {
                pos.setPrecoMedio(precoAtual);
            }
            pos.setPrecoAtual(precoAtual);
            pos.setValorBrutoAtual(inv.balance().setScale(2, RoundingMode.HALF_UP));
            posicaoRepository.save(pos);
            atualizados++;
        }

        auditoriaService.registrar("SYNC_INVESTIMENTOS", "USUARIO", "CONEXAO_EXTERNA", conexao.getId(),
                "ativosAtualizados=" + atualizados);
        return atualizados;
    }

    /**
     * Fórmula pura de custo médio ponderado (testável unitariamente).
     */
    public static BigDecimal[] calcularNovaPosicao(
            BigDecimal qtdAtual,
            BigDecimal pmAtual,
            TipoMovimentacaoInvestimento tipo,
            BigDecimal qtdMov,
            BigDecimal valorTotalMov
    ) {
        BigDecimal q0 = qtdAtual != null ? qtdAtual : BigDecimal.ZERO;
        BigDecimal p0 = pmAtual != null ? pmAtual : BigDecimal.ZERO;
        BigDecimal qm = qtdMov != null ? qtdMov : BigDecimal.ZERO;
        BigDecimal vm = valorTotalMov != null ? valorTotalMov : BigDecimal.ZERO;

        return switch (tipo) {
            case COMPRA, APORTE -> {
                BigDecimal novaQtd = q0.add(qm.compareTo(BigDecimal.ZERO) > 0 ? qm : BigDecimal.ONE);
                BigDecimal custoAnterior = q0.multiply(p0);
                BigDecimal novoPm = novaQtd.compareTo(BigDecimal.ZERO) > 0
                        ? custoAnterior.add(vm).divide(novaQtd, 6, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO;
                yield new BigDecimal[]{novaQtd, novoPm};
            }
            case VENDA, RESGATE -> {
                // Regra fiscal/contábil: venda reduz quantidade e MANTÉM o preço médio inalterado
                BigDecimal novaQtd = q0.subtract(qm.compareTo(BigDecimal.ZERO) > 0 ? qm : BigDecimal.ONE);
                if (novaQtd.compareTo(BigDecimal.ZERO) < 0) novaQtd = BigDecimal.ZERO;
                BigDecimal novoPm = novaQtd.compareTo(BigDecimal.ZERO) == 0 ? BigDecimal.ZERO : p0;
                yield new BigDecimal[]{novaQtd, novoPm};
            }
            case BONIFICACAO, DESDOBRAMENTO -> {
                BigDecimal novaQtd = q0.add(qm);
                BigDecimal custoAnterior = q0.multiply(p0);
                BigDecimal novoPm = novaQtd.compareTo(BigDecimal.ZERO) > 0
                        ? custoAnterior.divide(novaQtd, 6, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO;
                yield new BigDecimal[]{novaQtd, novoPm};
            }
            default -> new BigDecimal[]{q0, p0};
        };
    }

    private void atualizarPosicaoPorMovimentacao(
            Long tenantId,
            AtivoInvestimento ativo,
            Conta contaInv,
            TipoMovimentacaoInvestimento tipo,
            LocalDate dataRef,
            BigDecimal qtdMov,
            BigDecimal precoUnit,
            BigDecimal valorTotal
    ) {
        List<PosicaoInvestimento> ultimas = posicaoRepository.findUltimasPorAtivoEConta(tenantId, ativo.getId(), contaInv.getId());
        BigDecimal qtdAtual = ultimas.isEmpty() ? BigDecimal.ZERO : ultimas.get(0).getQuantidade();
        BigDecimal pmAtual = ultimas.isEmpty() ? BigDecimal.ZERO : ultimas.get(0).getPrecoMedio();

        BigDecimal[] calc = calcularNovaPosicao(qtdAtual, pmAtual, tipo, qtdMov, valorTotal);
        BigDecimal novaQtd = calc[0];
        BigDecimal novoPm = calc[1];
        BigDecimal precoRef = (precoUnit != null && precoUnit.compareTo(BigDecimal.ZERO) > 0) ? precoUnit : novoPm;
        BigDecimal valorBruto = novaQtd.multiply(precoRef).setScale(2, RoundingMode.HALF_UP);

        PosicaoInvestimento snapshot = posicaoRepository
                .findByTenantIdAndAtivoIdAndContaInvestimentoIdAndDataReferenciaAndFonte(
                        tenantId, ativo.getId(), contaInv.getId(), dataRef, FontePosicaoInvestimento.MANUAL
                )
                .orElseGet(() -> {
                    PosicaoInvestimento p = PosicaoInvestimento.builder()
                            .ativo(ativo)
                            .contaInvestimento(contaInv)
                            .dataReferencia(dataRef)
                            .fonte(FontePosicaoInvestimento.MANUAL)
                            .build();
                    p.setTenantId(tenantId);
                    return p;
                });

        snapshot.setQuantidade(novaQtd);
        snapshot.setPrecoMedio(novoPm);
        snapshot.setPrecoAtual(precoRef);
        snapshot.setValorBrutoAtual(valorBruto);
        posicaoRepository.save(snapshot);
    }

    private List<PosicaoInvestimento> obterPosicoesMaisRecentes(Long tenantId, LocalDate dataLimite) {
        List<PosicaoInvestimento> all = posicaoRepository.findAllByTenantAteData(tenantId, dataLimite);
        return extrairPosicoesMaisRecentes(all);
    }

    private List<PosicaoInvestimento> extrairPosicoesMaisRecentes(List<PosicaoInvestimento> orderedDesc) {
        Map<String, PosicaoInvestimento> map = new LinkedHashMap<>();
        for (PosicaoInvestimento p : orderedDesc) {
            String key = p.getAtivo().getId() + ":" + p.getContaInvestimento().getId();
            map.putIfAbsent(key, p);
        }
        return map.values().stream()
                .filter(p -> p.getQuantidade().compareTo(BigDecimal.ZERO) > 0
                        && p.getValorBrutoAtual().compareTo(BigDecimal.ZERO) > 0)
                .toList();
    }

    private List<InvestimentoResumoResponse.PontoEvolucao> montarEvolucaoMensal(List<PosicaoInvestimento> allSnapshots) {
        Map<YearMonth, Map<String, PosicaoInvestimento>> porMes = new TreeMap<>();
        for (PosicaoInvestimento p : allSnapshots) {
            YearMonth ym = YearMonth.from(p.getDataReferencia());
            porMes.computeIfAbsent(ym, k -> new LinkedHashMap<>())
                    .putIfAbsent(p.getAtivo().getId() + ":" + p.getContaInvestimento().getId(), p);
        }
        return porMes.entrySet().stream()
                .map(e -> {
                    BigDecimal soma = e.getValue().values().stream()
                            .map(PosicaoInvestimento::getValorBrutoAtual)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
                    return new InvestimentoResumoResponse.PontoEvolucao(e.getKey().toString(), soma);
                })
                .toList();
    }

    private List<InvestimentoResumoResponse.ProgressoMeta> montarProgressoMetas(
            BigDecimal patrimonioConsolidado,
            List<PosicaoInvestimento> posicoesAtuais
    ) {
        // Valor em Renda Fixa / Liquidez (CDB, LCI, LCA, TESOURO) para referência da Reserva de Emergência
        BigDecimal valorRendaFixa = posicoesAtuais.stream()
                .filter(p -> {
                    ClasseAtivo cl = p.getAtivo().getClasse();
                    return cl == ClasseAtivo.CDB || cl == ClasseAtivo.TESOURO
                            || cl == ClasseAtivo.LCI || cl == ClasseAtivo.LCA;
                })
                .map(PosicaoInvestimento::getValorBrutoAtual)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<MetaFinanceira> metasVinculadas = metaRepository.findAll().stream()
                .filter(m -> Boolean.TRUE.equals(m.getVincularSaldoInvestimentos())
                        || m.getTipoMeta() == TipoMetaFinanceira.RESERVA_EMERGENCIA
                        || m.getTipoMeta() == TipoMetaFinanceira.PATRIMONIO_INVESTIDO)
                .toList();

        List<InvestimentoResumoResponse.ProgressoMeta> out = new ArrayList<>();
        if (!metasVinculadas.isEmpty()) {
            for (MetaFinanceira m : metasVinculadas) {
                BigDecimal atual = m.getTipoMeta() == TipoMetaFinanceira.RESERVA_EMERGENCIA && valorRendaFixa.compareTo(BigDecimal.ZERO) > 0
                        ? valorRendaFixa
                        : patrimonioConsolidado;
                out.add(buildProgressoMeta(m.getId(), m.getNome(), m.getTipoMeta().name(), atual, m.getValorAlvo()));
            }
            return out;
        }

        // Marcos padrão configurados pelo Le (R$ 74 mil Reserva e R$ 600 mil Patrimônio)
        BigDecimal atualReserva = valorRendaFixa.compareTo(BigDecimal.ZERO) > 0 ? valorRendaFixa : patrimonioConsolidado;
        out.add(buildProgressoMeta(null, "Reserva de Emergência", TipoMetaFinanceira.RESERVA_EMERGENCIA.name(), atualReserva, META_RESERVA_PADRAO));
        out.add(buildProgressoMeta(null, "Patrimônio Alvo", TipoMetaFinanceira.PATRIMONIO_INVESTIDO.name(), patrimonioConsolidado, META_PATRIMONIO_PADRAO));
        return out;
    }

    public static InvestimentoResumoResponse.ProgressoMeta buildProgressoMeta(
            Long metaId, String nome, String tipoMeta, BigDecimal valorAtual, BigDecimal valorAlvo
    ) {
        BigDecimal atual = valorAtual != null ? valorAtual : BigDecimal.ZERO;
        BigDecimal alvo = valorAlvo != null && valorAlvo.compareTo(BigDecimal.ZERO) > 0 ? valorAlvo : BigDecimal.ONE;
        BigDecimal faltante = alvo.subtract(atual).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        BigDecimal pct = atual.multiply(BigDecimal.valueOf(100))
                .divide(alvo, 2, RoundingMode.HALF_UP)
                .min(new BigDecimal("100.00"));
        return new InvestimentoResumoResponse.ProgressoMeta(metaId, nome, tipoMeta, atual.setScale(2, RoundingMode.HALF_UP), alvo.setScale(2, RoundingMode.HALF_UP), faltante, pct);
    }

    private ClasseAtivo mapearClassePluggy(String type, String subtype) {
        String sub = subtype != null ? subtype.toUpperCase() : "";
        String t = type != null ? type.toUpperCase() : "";
        if (sub.contains("REAL_ESTATE") || sub.contains("FII")) return ClasseAtivo.FII;
        if (sub.contains("STOCK")) return ClasseAtivo.ACAO;
        if (sub.contains("BDR")) return ClasseAtivo.BDR;
        if (sub.contains("ETF") || t.contains("ETF")) return ClasseAtivo.ETF;
        if (sub.contains("CDB")) return ClasseAtivo.CDB;
        if (sub.contains("LCI")) return ClasseAtivo.LCI;
        if (sub.contains("LCA")) return ClasseAtivo.LCA;
        if (sub.contains("TREASURY") || sub.contains("TESOURO")) return ClasseAtivo.TESOURO;
        if (t.contains("FIXED_INCOME")) return ClasseAtivo.CDB;
        if (t.contains("EQUITY")) return ClasseAtivo.ACAO;
        if (t.contains("MUTUAL_FUND")) return ClasseAtivo.FUNDO;
        return ClasseAtivo.OUTRO;
    }

    private Long requireTenant() {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException("Tenant não identificado no contexto.");
        }
        return tenantId;
    }

    private AtivoInvestimentoResponse toAtivoResponse(AtivoInvestimento a) {
        return new AtivoInvestimentoResponse(
                a.getId(), a.getCodigo(), a.getNome(), a.getClasse(), a.getMoeda(),
                a.getEmissor(), a.getIndexador(), a.getTaxaContratada(), a.getDataVencimento(), a.getLiquidez()
        );
    }

    private PosicaoInvestimentoResponse toPosicaoResponse(PosicaoInvestimento p, BigDecimal totalCarteira) {
        BigDecimal custo = p.getQuantidade().multiply(p.getPrecoMedio()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal resVal = p.getValorBrutoAtual().subtract(custo).setScale(2, RoundingMode.HALF_UP);
        BigDecimal resPct = custo.compareTo(BigDecimal.ZERO) > 0
                ? resVal.multiply(BigDecimal.valueOf(100)).divide(custo, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal pctCart = totalCarteira != null && totalCarteira.compareTo(BigDecimal.ZERO) > 0
                ? p.getValorBrutoAtual().multiply(BigDecimal.valueOf(100)).divide(totalCarteira, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        return new PosicaoInvestimentoResponse(
                p.getId(),
                p.getAtivo().getId(),
                p.getAtivo().getCodigo(),
                p.getAtivo().getNome(),
                p.getAtivo().getClasse(),
                p.getAtivo().getEmissor(),
                p.getAtivo().getIndexador(),
                p.getAtivo().getTaxaContratada(),
                p.getAtivo().getDataVencimento(),
                p.getAtivo().getLiquidez(),
                p.getContaInvestimento().getId(),
                p.getContaInvestimento().getNome(),
                p.getQuantidade(),
                p.getPrecoMedio(),
                p.getPrecoAtual(),
                custo,
                p.getValorBrutoAtual(),
                resVal,
                resPct,
                pctCart,
                p.getDataReferencia(),
                p.getFonte()
        );
    }

    private MovimentacaoInvestimentoResponse toMovResponse(MovimentacaoInvestimento m) {
        return new MovimentacaoInvestimentoResponse(
                m.getId(),
                m.getAtivo().getId(),
                m.getAtivo().getCodigo(),
                m.getAtivo().getNome(),
                m.getAtivo().getClasse(),
                m.getContaInvestimento().getId(),
                m.getContaInvestimento().getNome(),
                m.getTipo(),
                m.getData(),
                m.getQuantidade(),
                m.getPrecoUnitario(),
                m.getValorTotal(),
                m.getStatus()
        );
    }
}
