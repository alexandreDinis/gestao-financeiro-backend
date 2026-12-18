package com.gestao.financeiro.dto.response;

import com.gestao.financeiro.entity.enums.ClasseAtivo;
import com.gestao.financeiro.entity.enums.FontePosicaoInvestimento;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PosicaoInvestimentoResponse(
        Long id,
        Long ativoId,
        String codigo,
        String nome,
        ClasseAtivo classe,
        String emissor,
        String indexador,
        BigDecimal taxaContratada,
        LocalDate dataVencimento,
        String liquidez,
        Long contaInvestimentoId,
        String contaInvestimentoNome,
        BigDecimal quantidade,
        BigDecimal precoMedio,
        BigDecimal precoAtual,
        BigDecimal custoTotal,
        BigDecimal valorBrutoAtual,
        BigDecimal resultadoValor,
        BigDecimal resultadoPercentual,
        BigDecimal percentualCarteira,
        LocalDate dataReferencia,
        FontePosicaoInvestimento fonte
) {}
