package com.gestao.financeiro.dto.request;

import com.gestao.financeiro.entity.enums.AcaoStaging;

import java.math.BigDecimal;
import java.time.LocalDate;

public record AprovarItemImportadoRequest(
        AcaoStaging acao,
        Long categoriaId,
        Long contaDestinoId,
        Long matchId,
        String descricaoFinal,
        BigDecimal valorFinal,
        LocalDate dataFinal,
        Integer parcelas,
        Boolean lembrarRegra,
        String padraoRegraCustom,
        /** "PARCELADA" (padrão quando a linha tem N/M) ou "UNICA" (registra só esta linha como 1x). */
        String modoParcelamento,
        /** Mês da fatura (yyyy-MM) em que ESTA parcela vence; opcional. */
        String mesFatura
) {}
