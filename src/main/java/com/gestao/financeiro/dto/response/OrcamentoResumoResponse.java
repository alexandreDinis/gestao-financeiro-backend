package com.gestao.financeiro.dto.response;

import java.math.BigDecimal;
import java.util.List;

/**
 * Resumo do orçamento em 2 camadas:
 * - Camada 1: gastoFixo (contas fixas/recorrências + parcelas de dívidas + compras parceladas no cartão do mês)
 * - Camada 2: gastoVariavel (gastos variáveis/controláveis do dia a dia)
 */
public record OrcamentoResumoResponse(
        Long orcamentoId,
        Long categoriaId,
        String categoriaNome,
        String categoriaCor,
        BigDecimal limite,
        BigDecimal gasto,
        BigDecimal gastoFixo,
        BigDecimal gastoVariavel,
        BigDecimal restante,
        Double percentual,
        List<SubcategoriaGasto> subcategorias,
        List<ItemCompromisso> itensFixos
) {
    public record SubcategoriaGasto(
            Long categoriaId,
            String nome,
            String cor,
            BigDecimal gasto
    ) {}

    public record ItemCompromisso(
            String nome,
            String origem,
            BigDecimal valor
    ) {}
}
