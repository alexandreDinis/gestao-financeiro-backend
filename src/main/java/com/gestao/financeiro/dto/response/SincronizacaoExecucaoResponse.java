package com.gestao.financeiro.dto.response;

import com.gestao.financeiro.entity.enums.OrigemSync;
import com.gestao.financeiro.entity.enums.StatusSyncExecucao;

import java.time.LocalDateTime;

public record SincronizacaoExecucaoResponse(
        Long id,
        Long conexaoId,
        LocalDateTime inicioEm,
        LocalDateTime fimEm,
        StatusSyncExecucao status,
        OrigemSync origem,
        Integer itensLidos,
        Integer itensNovos,
        Integer itensDuplicados,
        Integer itensErro,
        String codigoErro,
        String mensagemErro
) {}
