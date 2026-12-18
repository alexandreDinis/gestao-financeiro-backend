package com.gestao.financeiro.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.LocalDate;

public record AtualizarCotacaoRequest(
        @NotNull(message = "Conta de investimento é obrigatória")
        Long contaInvestimentoId,
        @PositiveOrZero(message = "Preço atual não pode ser negativo")
        BigDecimal precoAtual,
        @PositiveOrZero(message = "Valor atual não pode ser negativo")
        BigDecimal valorBrutoAtual,
        LocalDate dataReferencia
) {}
