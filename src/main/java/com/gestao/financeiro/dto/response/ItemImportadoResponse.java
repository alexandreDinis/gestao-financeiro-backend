package com.gestao.financeiro.dto.response;

import com.gestao.financeiro.entity.enums.*;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ItemImportadoResponse(
        Long id,
        ProvedorConexao provedor,
        LocalDate dataOriginal,
        LocalDate dataFinal,
        String descricaoOriginal,
        String descricaoFinal,
        BigDecimal valorOriginal,
        BigDecimal valorFinal,
        TipoMovimentoImportado tipoMovimento,
        Integer parcelaAtual,
        Integer totalParcelas,
        BigDecimal valorTotalCompra,
        StatusItemImportado status,
        AcaoStaging acaoSugerida,
        OrigemSugestaoStaging origemSugestao,
        String justificativaSugestao,
        Long contaOrigemId,
        String contaOrigemNome,
        Long cartaoOrigemId,
        String cartaoOrigemNome,
        Long categoriaSugeridaId,
        String categoriaSugeridaNome,
        Long contaDestinoSugeridaId,
        String contaDestinoSugeridaNome,
        TipoMatchStaging matchSugeridoTipo,
        Long matchSugeridoId,
        Long categoriaId,
        String categoriaNome,
        Long transacaoId,
        Long parcelaId
) {}
