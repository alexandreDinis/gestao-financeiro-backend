package com.gestao.financeiro.integration.parser;

import com.gestao.financeiro.entity.enums.TipoMovimentoImportado;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ImportedRawTransaction(
        String idExterno,
        LocalDate data,
        String descricao,
        BigDecimal valor,
        TipoMovimentoImportado tipoMovimento,
        Integer parcelaAtual,
        Integer totalParcelas,
        String payloadResumoJson
) {}
