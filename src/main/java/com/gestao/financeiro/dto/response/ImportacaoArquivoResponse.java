package com.gestao.financeiro.dto.response;

public record ImportacaoArquivoResponse(
        String provedor,
        int itensLidos,
        int itensNovos,
        int itensDuplicados,
        int itensIgnoradosPorCorte,
        int itensComSugestao
) {}
