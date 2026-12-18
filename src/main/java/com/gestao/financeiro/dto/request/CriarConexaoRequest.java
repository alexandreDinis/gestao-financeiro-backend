package com.gestao.financeiro.dto.request;

import com.gestao.financeiro.entity.enums.ProvedorConexao;
import jakarta.validation.constraints.NotBlank;

import java.time.LocalDate;

public record CriarConexaoRequest(
        ProvedorConexao provedor,
        @NotBlank(message = "Item ID do Meu Pluggy é obrigatório")
        String itemIdExterno,
        LocalDate dataCorteInicial,
        Boolean sincronizacaoAutomatica
) {}
