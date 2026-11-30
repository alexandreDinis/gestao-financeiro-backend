package com.gestao.financeiro.dto.response;

import java.math.BigDecimal;
import java.util.List;

public record OrcamentoSugestaoResponse(
        Long categoriaId,
        String categoriaNome,
        String categoriaCor,
        BigDecimal pisoFixoMes,
        BigDecimal mediaVariavelHistorica,
        BigDecimal mediaHistorica,
        BigDecimal limiteAtual,
        BigDecimal limiteSugerido,
        List<ItemDetalhe> itensFixos,
        List<ItemDetalhe> itensVariaveis
) {
    public record ItemDetalhe(
            String nome,
            String origem,
            BigDecimal valor
    ) {}
}
