package com.gestao.financeiro.dto.response;

import com.gestao.financeiro.entity.enums.TipoVinculoExterno;

public record ContaExternaVinculoResponse(
        Long id,
        Long conexaoId,
        String contaExternaId,
        TipoVinculoExterno tipo,
        String nomeExterno,
        String mascaraNumero,
        String moeda,
        Long contaInternaId,
        String contaInternaNome,
        Long cartaoInternoId,
        String cartaoInternoNome,
        Boolean ignorar,
        Boolean ativo
) {}
