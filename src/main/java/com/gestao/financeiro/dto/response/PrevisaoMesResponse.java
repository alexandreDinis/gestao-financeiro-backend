package com.gestao.financeiro.dto.response;

import java.math.BigDecimal;
import java.util.List;

public record PrevisaoMesResponse(
        String mes,
        boolean mesParcial,
        int diasRestantesMes,
        BigDecimal saldoInicial,
        BigDecimal receitasFixas,
        List<ItemPrevisaoDetalhamentoDTO> detalhamentoReceitasFixas,
        EstimativaVariavelDTO estimativaReceitaVariavel,
        BigDecimal despesasFixas,
        List<ItemPrevisaoDetalhamentoDTO> detalhamentoDespesasFixas,
        BigDecimal despesasCartaoParcelado,
        List<ItemPrevisaoDetalhamentoDTO> detalhamentoCartaoParcelado,
        EstimativaVariavelDTO estimativaVariavel,
        BigDecimal totalDespesasEstimadas,
        AjusteManualDTO ajusteManual,
        BigDecimal saldoFinal
) {}
