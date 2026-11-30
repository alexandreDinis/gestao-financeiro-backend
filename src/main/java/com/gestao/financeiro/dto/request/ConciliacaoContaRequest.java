package com.gestao.financeiro.dto.request;

import java.time.LocalDate;

public record ConciliacaoContaRequest(
        LocalDate dataUltimaConciliacao,
        String notaUltimaConciliacao
) {}
