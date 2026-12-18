package com.gestao.financeiro.dto.response;

import com.gestao.financeiro.entity.enums.ProvedorConexao;
import com.gestao.financeiro.entity.enums.StatusConexao;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record ConexaoExternaResponse(
        Long id,
        ProvedorConexao provedor,
        String itemIdExterno,
        String instituicaoNome,
        String instituicaoLogoUrl,
        StatusConexao status,
        LocalDate dataCorteInicial,
        LocalDateTime consentimentoExpiraEm,
        boolean consentimentoExpirandoEmBreve,
        LocalDateTime ultimaSincronizacaoEm,
        String ultimoErroCodigo,
        String ultimoErroMensagem,
        Boolean sincronizacaoAutomatica,
        long totalVinculos,
        long vinculosPendentes
) {}
