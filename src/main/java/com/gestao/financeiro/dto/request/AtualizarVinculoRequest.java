package com.gestao.financeiro.dto.request;

public record AtualizarVinculoRequest(
        Long contaInternaId,
        Long cartaoInternoId,
        Boolean ignorar
) {}
