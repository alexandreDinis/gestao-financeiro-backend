package com.gestao.financeiro.dto.request;

import com.gestao.financeiro.entity.enums.ClasseAtivo;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;

public record CriarAtivoInvestimentoRequest(
        @NotBlank(message = "Código/Ticker do ativo é obrigatório")
        String codigo,
        @NotBlank(message = "Nome do ativo é obrigatório")
        String nome,
        @NotNull(message = "Classe do ativo é obrigatória")
        ClasseAtivo classe,
        String moeda,
        String emissor,
        String indexador,
        BigDecimal taxaContratada,
        LocalDate dataVencimento,
        String liquidez
) {}
