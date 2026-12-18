package com.gestao.financeiro.dto.request;

import com.gestao.financeiro.entity.enums.TipoMovimentacaoInvestimento;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.LocalDate;

public record RegistrarMovimentacaoInvestimentoRequest(
        @NotNull(message = "Ativo é obrigatório")
        Long ativoId,
        @NotNull(message = "Conta de investimento (corretora) é obrigatória")
        Long contaInvestimentoId,
        @NotNull(message = "Tipo de movimentação é obrigatório")
        TipoMovimentacaoInvestimento tipo,
        @NotNull(message = "Data é obrigatória")
        LocalDate data,
        BigDecimal quantidade,
        BigDecimal precoUnitario,
        @NotNull(message = "Valor total é obrigatório")
        @Positive(message = "Valor total deve ser maior que zero")
        BigDecimal valorTotal
) {}
