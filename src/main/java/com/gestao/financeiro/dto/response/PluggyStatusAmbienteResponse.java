package com.gestao.financeiro.dto.response;

public record PluggyStatusAmbienteResponse(
        boolean credenciaisConfiguradas,
        String modoOperacao
) {}
