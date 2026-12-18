package com.gestao.financeiro.dto.response;

public record CaixaEntradaResumoResponse(
        long pendentes,
        long prontosParaAprovacao,
        long conciliacoesETransferencias,
        long aprovadosTotal,
        long ignoradosTotal
) {}
