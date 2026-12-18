package com.gestao.financeiro.dto.response;

import java.math.BigDecimal;
import java.util.List;

public record InvestimentoResumoResponse(
        BigDecimal patrimonioAtivos,
        BigDecimal saldoContasInvestimento,
        BigDecimal patrimonioConsolidado,
        BigDecimal custoTotalAtivos,
        BigDecimal resultadoTotalValor,
        BigDecimal resultadoTotalPercentual,
        BigDecimal proventos12Meses,
        BigDecimal mediaMensalProventos,
        List<AlocacaoClasse> alocacaoPorClasse,
        List<PontoEvolucao> evolucaoPatrimonial,
        List<ProgressoMeta> metas
) {
    public record AlocacaoClasse(
            String classe,
            BigDecimal valor,
            BigDecimal percentual
    ) {}

    public record PontoEvolucao(
            String referencia,
            BigDecimal valorTotal
    ) {}

    public record ProgressoMeta(
            Long metaId,
            String nome,
            String tipoMeta,
            BigDecimal valorAtual,
            BigDecimal valorAlvo,
            BigDecimal faltante,
            BigDecimal percentualConcluido
    ) {}
}
