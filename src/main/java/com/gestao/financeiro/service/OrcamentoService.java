package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.request.GerarOrcamentoLoteRequest;
import com.gestao.financeiro.dto.request.OrcamentoItemLoteRequest;
import com.gestao.financeiro.dto.request.OrcamentoRequest;
import com.gestao.financeiro.dto.response.OrcamentoResponse;
import com.gestao.financeiro.dto.response.OrcamentoResumoResponse;
import com.gestao.financeiro.dto.response.OrcamentoSugestaoResponse;
import com.gestao.financeiro.entity.Categoria;
import com.gestao.financeiro.entity.Orcamento;
import com.gestao.financeiro.entity.enums.TipoCategoria;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.exception.ResourceNotFoundException;
import com.gestao.financeiro.mapper.OrcamentoMapper;
import com.gestao.financeiro.repository.CategoriaRepository;
import com.gestao.financeiro.repository.OrcamentoRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@Slf4j
public class OrcamentoService {

    private final OrcamentoRepository orcamentoRepository;
    private final CategoriaRepository categoriaRepository;
    private final OrcamentoMapper orcamentoMapper;
    private final EntityManager entityManager;

    public List<OrcamentoResponse> listar(Integer mes, Integer ano) {
        return orcamentoRepository.findByMesAndAno(mes, ano).stream()
                .map(orcamentoMapper::toResponse)
                .toList();
    }

    /**
     * Resumo em 2 camadas (Visão Especialista):
     * - Camada 1 (gastoFixo): Compromissos fixos e contratuais do mês (recorrências ativas,
     *   parcelas de dívidas/financiamentos e compras parceladas no cartão). Valor exato do mês.
     * - Camada 2 (gastoVariavel): Gastos variáveis do dia a dia (avulsos de débito + compras à vista no cartão).
     */
    public List<OrcamentoResumoResponse> resumo(Integer mes, Integer ano) {
        List<Orcamento> orcamentos = orcamentoRepository.findByMesAndAno(mes, ano);

        LocalDate inicio = LocalDate.of(ano, mes, 1);
        LocalDate fim = inicio.with(TemporalAdjusters.lastDayOfMonth());

        return orcamentos.stream().map(orc -> {
            Long catId = orc.getCategoria().getId();
            List<Categoria> subcategorias = categoriaRepository.findByCategoriaPaiId(catId);

            List<Long> allCatIds = new ArrayList<>();
            allCatIds.add(catId);
            subcategorias.forEach(s -> allCatIds.add(s.getId()));

            // Camada 1: Compromissos fixos exatos do mês (pai + subcategorias)
            List<OrcamentoResumoResponse.ItemCompromisso> itensFixos =
                    buscarCompromissosFixosDoMes(allCatIds, inicio, fim);
            BigDecimal gastoFixo = itensFixos.stream()
                    .map(OrcamentoResumoResponse.ItemCompromisso::valor)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            // Camada 2: Gastos variáveis do mês (pai + subcategorias)
            BigDecimal gastoVariavel = calcularGastoVariavel(allCatIds, inicio, fim, true);

            // Breakdown por subcategoria (fixo + variável de cada filha)
            List<OrcamentoResumoResponse.SubcategoriaGasto> breakdown = new ArrayList<>();
            for (Categoria subcat : subcategorias) {
                List<Long> singleSub = List.of(subcat.getId());
                BigDecimal subFixo = buscarCompromissosFixosDoMes(singleSub, inicio, fim).stream()
                        .map(OrcamentoResumoResponse.ItemCompromisso::valor)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                BigDecimal subVar = calcularGastoVariavel(singleSub, inicio, fim, true);
                BigDecimal subTotal = subFixo.add(subVar);
                if (subTotal.compareTo(BigDecimal.ZERO) > 0) {
                    breakdown.add(new OrcamentoResumoResponse.SubcategoriaGasto(
                            subcat.getId(), subcat.getNome(), subcat.getCor(), subTotal
                    ));
                }
            }

            BigDecimal gastoTotal = gastoFixo.add(gastoVariavel);
            BigDecimal restante = orc.getLimite().subtract(gastoTotal);
            double percentual = orc.getLimite().compareTo(BigDecimal.ZERO) > 0
                    ? gastoTotal.multiply(BigDecimal.valueOf(100))
                            .divide(orc.getLimite(), 1, RoundingMode.HALF_UP)
                            .doubleValue()
                    : 0;

            return new OrcamentoResumoResponse(
                    orc.getId(),
                    orc.getCategoria().getId(),
                    orc.getCategoria().getNome(),
                    orc.getCategoria().getCor(),
                    orc.getLimite(),
                    gastoTotal,
                    gastoFixo,
                    gastoVariavel,
                    restante,
                    percentual,
                    breakdown.isEmpty() ? null : breakdown,
                    itensFixos.isEmpty() ? null : itensFixos
            );
        }).toList();
    }

    /**
     * Gera sugestões em 2 camadas para o mês alvo:
     * - pisoFixoMes: valor EXATO de recorrências ativas + parcelas de dívida/financiamento + compras parceladas do mês alvo.
     * - mediaVariavelHistorica: média mensal APENAS dos gastos variáveis (controláveis) nos meses com dados da janela.
     */
    public List<OrcamentoSugestaoResponse> gerarSugestoes(Integer mes, Integer ano, Integer mesesHistorico) {
        int window = (mesesHistorico == null || mesesHistorico <= 0) ? 3 : mesesHistorico;

        LocalDate targetMonthStart = LocalDate.of(ano, mes, 1);
        LocalDate targetMonthEnd = targetMonthStart.with(TemporalAdjusters.lastDayOfMonth());
        LocalDate inicioHistorico = targetMonthStart.minusMonths(window);
        LocalDate fimHistorico = targetMonthStart.minusDays(1);

        List<Categoria> categoriasDespesa = categoriaRepository.findByTipo(TipoCategoria.DESPESA, Pageable.unpaged())
                .getContent()
                .stream()
                .filter(c -> c.getDeletedAt() == null && c.getCategoriaPai() == null)
                .toList();

        long mesesComDados = contarMesesComGastos(inicioHistorico, fimHistorico);
        int divisorMeses = (int) Math.max(1, Math.min(window, mesesComDados));

        List<Orcamento> orcamentosExistentes = orcamentoRepository.findByMesAndAno(mes, ano);

        return categoriasDespesa.stream().map(cat -> {
            Long catId = cat.getId();
            List<Categoria> subcats = categoriaRepository.findByCategoriaPaiId(catId);
            List<Long> allCatIds = new ArrayList<>();
            allCatIds.add(catId);
            subcats.forEach(s -> allCatIds.add(s.getId()));

            // 1. Piso Fixo EXATO do mês alvo (nunca entra em média!)
            List<OrcamentoSugestaoResponse.ItemDetalhe> itensFixos =
                    buscarCompromissosFixosDoMes(allCatIds, targetMonthStart, targetMonthEnd).stream()
                            .map(i -> new OrcamentoSugestaoResponse.ItemDetalhe(i.nome(), i.origem(), i.valor()))
                            .toList();

            BigDecimal pisoFixoMes = itensFixos.stream()
                    .map(OrcamentoSugestaoResponse.ItemDetalhe::valor)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            // 2. Média histórica SOMENTE dos gastos variáveis controláveis (sem parcelas, sem dívidas, sem recorrências)
            BigDecimal totalVarHistorico = calcularGastoVariavel(allCatIds, inicioHistorico, fimHistorico, false);
            BigDecimal mediaVariavelHistorica = totalVarHistorico.divide(BigDecimal.valueOf(divisorMeses), 2, RoundingMode.HALF_UP);

            List<OrcamentoSugestaoResponse.ItemDetalhe> itensVariaveis =
                    buscarTopGastosVariaveisHistorico(allCatIds, inicioHistorico, fimHistorico, divisorMeses);

            BigDecimal mediaTotalReal = pisoFixoMes.add(mediaVariavelHistorica);

            Orcamento orcExistente = orcamentosExistentes.stream()
                    .filter(o -> o.getCategoria().getId().equals(catId))
                    .findFirst()
                    .orElse(null);

            BigDecimal limiteAtual = orcExistente != null ? orcExistente.getLimite() : null;
            BigDecimal limiteSugerido = limiteAtual != null ? limiteAtual : mediaTotalReal;

            return new OrcamentoSugestaoResponse(
                    cat.getId(),
                    cat.getNome(),
                    cat.getCor(),
                    pisoFixoMes,
                    mediaVariavelHistorica,
                    mediaTotalReal,
                    limiteAtual,
                    limiteSugerido,
                    itensFixos,
                    itensVariaveis
            );
        }).toList();
    }

    @Transactional
    public List<OrcamentoResponse> salvarLote(GerarOrcamentoLoteRequest request) {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException("Tenant ID não encontrado no contexto");
        }

        List<Orcamento> orcamentosExistentes = orcamentoRepository.findByMesAndAno(request.mes(), request.ano());
        List<OrcamentoResponse> resultado = new ArrayList<>();

        for (OrcamentoItemLoteRequest item : request.orcamentos()) {
            Orcamento orcamento = orcamentosExistentes.stream()
                    .filter(o -> o.getCategoria().getId().equals(item.categoriaId()))
                    .findFirst()
                    .orElse(null);

            if (orcamento != null) {
                orcamento.setLimite(item.limite());
                orcamento = orcamentoRepository.save(orcamento);
                resultado.add(orcamentoMapper.toResponse(orcamento));
            } else if (item.limite().compareTo(BigDecimal.ZERO) > 0) {
                Categoria categoria = categoriaRepository.findById(item.categoriaId())
                        .orElseThrow(() -> new ResourceNotFoundException("Categoria", item.categoriaId()));

                Orcamento novo = new Orcamento();
                novo.setTenantId(tenantId);
                novo.setCategoria(categoria);
                novo.setMes(request.mes());
                novo.setAno(request.ano());
                novo.setLimite(item.limite());

                novo = orcamentoRepository.save(novo);
                resultado.add(orcamentoMapper.toResponse(novo));
            }
        }

        log.info("[tenant={}] Salvos {} orçamentos em lote para {}/{}", tenantId, resultado.size(), request.mes(), request.ano());
        return resultado;
    }

    /**
     * Camada 1: Busca todos os compromissos fixos/contratuais EXATOS dentro de [inicio, fim].
     * Nunca faz média: retorna o valor exato de cada contrato/parcela daquele mês.
     */
    @SuppressWarnings("unchecked")
    private List<OrcamentoResumoResponse.ItemCompromisso> buscarCompromissosFixosDoMes(
            List<Long> catIds,
            LocalDate inicio,
            LocalDate fim
    ) {
        if (catIds.isEmpty()) return List.of();

        List<OrcamentoResumoResponse.ItemCompromisso> itens = new ArrayList<>();

        // 1A. Transações já materializadas de recorrências no mês (valor real pago/pendente)
        List<Object[]> txsRec = entityManager.createQuery("""
            SELECT t.recorrenciaId, t.descricao, t.valor
            FROM Transacao t
            WHERE t.categoria.id IN :catIds
              AND t.tipo = 'DESPESA'
              AND t.status IN ('PAGO', 'PENDENTE')
              AND t.recorrenciaId IS NOT NULL
              AND t.data BETWEEN :inicio AND :fim
              AND t.deletedAt IS NULL
              AND NOT EXISTS (SELECT 1 FROM Parcela p WHERE p.transacao = t)
        """)
                .setParameter("catIds", catIds)
                .setParameter("inicio", inicio)
                .setParameter("fim", fim)
                .getResultList();

        Set<Long> recorrenciasJaMaterializadas = new HashSet<>();
        for (Object[] row : txsRec) {
            Long recId = (Long) row[0];
            String desc = row[1] != null ? row[1].toString().trim() : "Conta Fixa";
            BigDecimal val = (BigDecimal) row[2];
            if (recId != null) recorrenciasJaMaterializadas.add(recId);
            if (val != null && val.compareTo(BigDecimal.ZERO) > 0) {
                itens.add(new OrcamentoResumoResponse.ItemCompromisso(desc, "FIXA", val));
            }
        }

        // 1B. Recorrências ativas do mês ainda NÃO materializadas em Transacao
        List<Object[]> recsAtivas = entityManager.createQuery("""
            SELECT r.id, r.descricao, r.valor
            FROM TransacaoRecorrente r
            WHERE r.categoria.id IN :catIds
              AND r.tipo = 'DESPESA'
              AND r.ativa = true
              AND r.deletedAt IS NULL
              AND r.dataInicio <= :fim
              AND (r.dataFim IS NULL OR r.dataFim >= :inicio)
        """)
                .setParameter("catIds", catIds)
                .setParameter("inicio", inicio)
                .setParameter("fim", fim)
                .getResultList();

        for (Object[] row : recsAtivas) {
            Long recId = (Long) row[0];
            if (recorrenciasJaMaterializadas.contains(recId)) continue;
            String desc = row[1] != null ? row[1].toString().trim() : "Conta Fixa";
            BigDecimal val = (BigDecimal) row[2];
            if (val != null && val.compareTo(BigDecimal.ZERO) > 0) {
                itens.add(new OrcamentoResumoResponse.ItemCompromisso(desc, "FIXA", val));
            }
        }

        // 1C. Parcelas de Dívidas / Financiamentos / Boletos que vencem no mês (valor exato da parcela!)
        List<Object[]> parcelasDivida = entityManager.createQuery("""
            SELECT d.descricao, pd.numeroParcela, pd.valor
            FROM ParcelaDivida pd
            JOIN pd.divida d
            WHERE d.categoria.id IN :catIds
              AND d.tipo = 'A_PAGAR'
              AND (d.pausarPrevisao IS NULL OR d.pausarPrevisao = false)
              AND d.deletedAt IS NULL
              AND pd.status <> 'CANCELADO'
              AND pd.dataVencimento BETWEEN :inicio AND :fim
        """)
                .setParameter("catIds", catIds)
                .setParameter("inicio", inicio)
                .setParameter("fim", fim)
                .getResultList();

        for (Object[] row : parcelasDivida) {
            String desc = row[0] != null ? row[0].toString().trim() : "Dívida";
            Integer num = (Integer) row[1];
            BigDecimal val = (BigDecimal) row[2];
            String label = (num != null && num > 0)
                    ? desc + " (Parcela #" + num + ")"
                    : desc;
            if (val != null && val.compareTo(BigDecimal.ZERO) > 0) {
                itens.add(new OrcamentoResumoResponse.ItemCompromisso(label, "DIVIDA", val));
            }
        }

        // 1D. Compras Parceladas no Cartão de Crédito (totalParcelas > 1) que vencem no mês
        List<Object[]> parcelasCartao = entityManager.createQuery("""
            SELECT t.descricao, p.numeroParcela, p.totalParcelas, p.valorParcela
            FROM Parcela p
            JOIN p.transacao t
            WHERE t.categoria.id IN :catIds
              AND p.totalParcelas > 1
              AND p.dataVencimento BETWEEN :inicio AND :fim
              AND t.deletedAt IS NULL
              AND t.status <> 'CANCELADO'
        """)
                .setParameter("catIds", catIds)
                .setParameter("inicio", inicio)
                .setParameter("fim", fim)
                .getResultList();

        for (Object[] row : parcelasCartao) {
            String desc = row[0] != null ? row[0].toString().trim() : "Parcelado Cartão";
            Integer num = (Integer) row[1];
            Integer tot = (Integer) row[2];
            BigDecimal val = (BigDecimal) row[3];
            String label = (num != null && tot != null)
                    ? desc + " (" + num + "/" + tot + ")"
                    : desc;
            if (val != null && val.compareTo(BigDecimal.ZERO) > 0) {
                itens.add(new OrcamentoResumoResponse.ItemCompromisso(label, "PARCELADO", val));
            }
        }

        itens.sort((a, b) -> b.valor().compareTo(a.valor()));
        return itens;
    }

    /**
     * Camada 2: Calcula APENAS gastos variáveis / controláveis (excluindo recorrências, dívidas e compras parceladas).
     */
    private BigDecimal calcularGastoVariavel(
            List<Long> catIds,
            LocalDate inicio,
            LocalDate fim,
            boolean incluirPendentes
    ) {
        if (catIds.isEmpty()) return BigDecimal.ZERO;

        String jpqlTx = incluirPendentes
                ? """
                    SELECT COALESCE(SUM(t.valor), 0)
                    FROM Transacao t
                    WHERE t.categoria.id IN :catIds
                      AND t.tipo = 'DESPESA'
                      AND t.status IN ('PAGO', 'PENDENTE')
                      AND t.recorrenciaId IS NULL
                      AND t.data BETWEEN :inicio AND :fim
                      AND t.deletedAt IS NULL
                      AND NOT EXISTS (SELECT 1 FROM Parcela p WHERE p.transacao = t)
                      AND NOT EXISTS (SELECT 1 FROM ParcelaDivida pd WHERE pd.transacaoGerada = t)
                """
                : """
                    SELECT COALESCE(SUM(t.valor), 0)
                    FROM Transacao t
                    WHERE t.categoria.id IN :catIds
                      AND t.tipo = 'DESPESA'
                      AND t.status = 'PAGO'
                      AND t.recorrenciaId IS NULL
                      AND t.data BETWEEN :inicio AND :fim
                      AND t.deletedAt IS NULL
                      AND NOT EXISTS (SELECT 1 FROM Parcela p WHERE p.transacao = t)
                      AND NOT EXISTS (SELECT 1 FROM ParcelaDivida pd WHERE pd.transacaoGerada = t)
                """;

        BigDecimal varTx = (BigDecimal) entityManager.createQuery(jpqlTx)
                .setParameter("catIds", catIds)
                .setParameter("inicio", inicio)
                .setParameter("fim", fim)
                .getSingleResult();

        // Compras à vista no cartão (totalParcelas <= 1 e não recorrentes)
        String jpqlCartaoAvista = """
            SELECT COALESCE(SUM(p.valorParcela), 0)
            FROM Parcela p
            JOIN p.transacao t
            WHERE t.categoria.id IN :catIds
              AND p.totalParcelas <= 1
              AND t.recorrenciaId IS NULL
              AND p.dataVencimento BETWEEN :inicio AND :fim
              AND t.deletedAt IS NULL
              AND t.status <> 'CANCELADO'
        """;

        BigDecimal varCartao = (BigDecimal) entityManager.createQuery(jpqlCartaoAvista)
                .setParameter("catIds", catIds)
                .setParameter("inicio", inicio)
                .setParameter("fim", fim)
                .getSingleResult();

        return varTx.add(varCartao);
    }

    /**
     * Lista os top 8 itens VARIÁVEIS (controláveis) da janela histórica, com média mensal real.
     */
    @SuppressWarnings("unchecked")
    private List<OrcamentoSugestaoResponse.ItemDetalhe> buscarTopGastosVariaveisHistorico(
            List<Long> catIds,
            LocalDate inicioHist,
            LocalDate fimHist,
            int divisorMeses
    ) {
        if (catIds.isEmpty()) return List.of();

        Map<String, BigDecimal> porDescricao = new LinkedHashMap<>();

        List<Object[]> txs = entityManager.createQuery("""
            SELECT t.descricao, SUM(t.valor)
            FROM Transacao t
            WHERE t.categoria.id IN :catIds
              AND t.tipo = 'DESPESA'
              AND t.status = 'PAGO'
              AND t.recorrenciaId IS NULL
              AND t.data BETWEEN :inicio AND :fim
              AND t.deletedAt IS NULL
              AND NOT EXISTS (SELECT 1 FROM Parcela p WHERE p.transacao = t)
              AND NOT EXISTS (SELECT 1 FROM ParcelaDivida pd WHERE pd.transacaoGerada = t)
            GROUP BY t.descricao
        """)
                .setParameter("catIds", catIds)
                .setParameter("inicio", inicioHist)
                .setParameter("fim", fimHist)
                .getResultList();

        for (Object[] row : txs) {
            String desc = row[0] != null ? row[0].toString().trim() : "Lançamento";
            BigDecimal sum = (BigDecimal) row[1];
            if (sum != null && sum.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal media = sum.divide(BigDecimal.valueOf(divisorMeses), 2, RoundingMode.HALF_UP);
                porDescricao.merge(desc, media, BigDecimal::add);
            }
        }

        List<Object[]> cartaoAvista = entityManager.createQuery("""
            SELECT t.descricao, SUM(p.valorParcela)
            FROM Parcela p
            JOIN p.transacao t
            WHERE t.categoria.id IN :catIds
              AND p.totalParcelas <= 1
              AND t.recorrenciaId IS NULL
              AND p.dataVencimento BETWEEN :inicio AND :fim
              AND t.deletedAt IS NULL
              AND t.status <> 'CANCELADO'
            GROUP BY t.descricao
        """)
                .setParameter("catIds", catIds)
                .setParameter("inicio", inicioHist)
                .setParameter("fim", fimHist)
                .getResultList();

        for (Object[] row : cartaoAvista) {
            String desc = row[0] != null ? row[0].toString().trim() : "Cartão à vista";
            BigDecimal sum = (BigDecimal) row[1];
            if (sum != null && sum.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal media = sum.divide(BigDecimal.valueOf(divisorMeses), 2, RoundingMode.HALF_UP);
                porDescricao.merge(desc, media, BigDecimal::add);
            }
        }

        return porDescricao.entrySet().stream()
                .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                .limit(8)
                .map(e -> new OrcamentoSugestaoResponse.ItemDetalhe(e.getKey(), "VARIAVEL", e.getValue()))
                .toList();
    }

    private long contarMesesComGastos(LocalDate inicio, LocalDate fim) {
        String jpqlTx = """
            SELECT DISTINCT (YEAR(t.data) * 100 + MONTH(t.data))
            FROM Transacao t
            WHERE t.tipo = 'DESPESA'
              AND t.status = 'PAGO'
              AND t.data BETWEEN :inicio AND :fim
              AND t.deletedAt IS NULL
        """;
        List<?> mesesTx = entityManager.createQuery(jpqlTx)
                .setParameter("inicio", inicio)
                .setParameter("fim", fim)
                .getResultList();

        String jpqlParc = """
            SELECT DISTINCT (YEAR(p.dataVencimento) * 100 + MONTH(p.dataVencimento))
            FROM Parcela p
            JOIN p.transacao t
            WHERE p.dataVencimento BETWEEN :inicio AND :fim
              AND t.deletedAt IS NULL
              AND t.status <> 'CANCELADO'
        """;
        List<?> mesesParc = entityManager.createQuery(jpqlParc)
                .setParameter("inicio", inicio)
                .setParameter("fim", fim)
                .getResultList();

        Set<Object> distinctMonths = new HashSet<>(mesesTx);
        distinctMonths.addAll(mesesParc);
        return distinctMonths.size();
    }

    @Transactional
    public OrcamentoResponse criar(OrcamentoRequest request) {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException("Tenant ID não encontrado no contexto");
        }

        if (orcamentoRepository.existsByCategoriaIdAndMesAndAnoAndTenantId(
                request.categoriaId(), request.mes(), request.ano(), tenantId)) {
            throw new BusinessException("Já existe orçamento para esta categoria neste mês.");
        }

        Categoria categoria = categoriaRepository.findById(request.categoriaId())
                .orElseThrow(() -> new ResourceNotFoundException("Categoria", request.categoriaId()));

        Orcamento orcamento = orcamentoMapper.toEntity(request);
        orcamento.setTenantId(tenantId);
        orcamento.setCategoria(categoria);

        orcamento = orcamentoRepository.save(orcamento);
        log.info("[tenant={}] Orçamento criado: id={} categoria={} limite={} {}/{}",
                tenantId, orcamento.getId(), categoria.getNome(), request.limite(), request.mes(), request.ano());

        return orcamentoMapper.toResponse(orcamento);
    }

    @Transactional
    public OrcamentoResponse atualizar(Long id, OrcamentoRequest request) {
        Orcamento orcamento = findById(id);
        orcamento.setLimite(request.limite());
        orcamento = orcamentoRepository.save(orcamento);
        log.info("[tenant={}] Orçamento atualizado: id={} novoLimite={}", orcamento.getTenantId(), id, request.limite());
        return orcamentoMapper.toResponse(orcamento);
    }

    @Transactional
    public void deletar(Long id) {
        Orcamento orcamento = findById(id);
        orcamento.softDelete();
        orcamentoRepository.save(orcamento);
        log.info("[tenant={}] Orçamento removido: id={}", orcamento.getTenantId(), id);
    }

    private Orcamento findById(Long id) {
        return orcamentoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Orçamento", id));
    }
}
