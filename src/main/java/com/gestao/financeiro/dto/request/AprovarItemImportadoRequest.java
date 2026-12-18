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
        String padraoRegraCustom
) {}
