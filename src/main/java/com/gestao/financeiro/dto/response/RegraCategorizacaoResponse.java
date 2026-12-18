package com.gestao.financeiro.dto.response;

import com.gestao.financeiro.entity.enums.AcaoStaging;
import com.gestao.financeiro.entity.enums.DirecaoMovimento;
import com.gestao.financeiro.entity.enums.TipoCorrespondenciaRegra;

public record RegraCategorizacaoResponse(
        Long id,
        String padraoDescricao,
        TipoCorrespondenciaRegra tipoCorrespondencia,
        DirecaoMovimento direcao,
        AcaoStaging acaoSugerida,
        Long categoriaId,
        String categoriaNome,
        Long contaDestinoPadraoId,
        String contaDestinoPadraoNome,
        Integer prioridade,
        Integer vezesAplicada,
        Boolean ativa
) {}
