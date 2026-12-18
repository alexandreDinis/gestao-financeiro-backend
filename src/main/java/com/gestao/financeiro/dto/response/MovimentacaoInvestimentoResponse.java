package com.gestao.financeiro.dto.response;

import com.gestao.financeiro.entity.enums.ClasseAtivo;
import com.gestao.financeiro.entity.enums.TipoMovimentacaoInvestimento;

import java.math.BigDecimal;
import java.time.LocalDate;

public record MovimentacaoInvestimentoResponse(
        Long id,
        Long ativoId,
        String codigo,
        String nomeAtivo,
        ClasseAtivo classe,
        Long contaInvestimentoId,
        String contaInvestimentoNome,
        TipoMovimentacaoInvestimento tipo,
        LocalDate data,
        BigDecimal quantidade,
        BigDecimal precoUnitario,
        BigDecimal valorTotal,
        String status
) {}
