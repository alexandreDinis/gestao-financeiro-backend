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
        String mesFatura,
        /** Número da parcela atual informado manualmente (default 1 quando o usuário parcela na tela). */
        Integer parcelaAtual,
        /** Se true e parcelas > 1, trata valorFinal/valorOriginal como valor de CADA parcela e gera parcelas futuras completas. */
        Boolean valorInformadoEhParcela
) {}
