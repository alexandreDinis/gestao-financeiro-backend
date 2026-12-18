package com.gestao.financeiro.dto.request;

import com.gestao.financeiro.entity.enums.AcaoStaging;
import com.gestao.financeiro.entity.enums.DirecaoMovimento;
import com.gestao.financeiro.entity.enums.TipoCorrespondenciaRegra;
import jakarta.validation.constraints.NotBlank;

public record RegraCategorizacaoRequest(
        @NotBlank(message = "Padrão de descrição é obrigatório")
        String padraoDescricao,
        TipoCorrespondenciaRegra tipoCorrespondencia,
        DirecaoMovimento direcao,
        Long vinculoId,
        AcaoStaging acaoSugerida,
        Long categoriaId,
        Long contaDestinoPadraoId,
        Integer prioridade,
        Boolean ativa
) {}
