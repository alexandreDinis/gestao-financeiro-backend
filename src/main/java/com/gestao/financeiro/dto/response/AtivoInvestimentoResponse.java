package com.gestao.financeiro.dto.response;

import com.gestao.financeiro.entity.enums.ClasseAtivo;

import java.math.BigDecimal;
import java.time.LocalDate;

public record AtivoInvestimentoResponse(
        Long id,
        String codigo,
        String nome,
        ClasseAtivo classe,
        String moeda,
        String emissor,
        String indexador,
        BigDecimal taxaContratada,
        LocalDate dataVencimento,
        String liquidez
) {}
