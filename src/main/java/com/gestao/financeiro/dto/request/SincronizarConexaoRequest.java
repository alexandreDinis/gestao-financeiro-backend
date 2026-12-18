package com.gestao.financeiro.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record SincronizarConexaoRequest(
        @Min(value = 1, message = "Janela mínima é 1 dia")
        @Max(value = 365, message = "Janela máxima é 365 dias")
        Integer janelaDias
) {}
