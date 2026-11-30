package com.gestao.financeiro.dto.response;

import java.math.BigDecimal;

public record MarcoPrevisaoDTO(
        String mes,
        String titulo,
        BigDecimal valorMensalLiberado,
        String tipo
) {}
