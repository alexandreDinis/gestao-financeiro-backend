package com.gestao.financeiro.dto.response;

import java.util.List;

public record AprovarLoteResponse(
        int totalRecebidos,
        int totalAprovados,
        int totalErros,
        List<ResultadoItem> resultados
) {
    public record ResultadoItem(
            Long itemId,
            boolean sucesso,
            Long transacaoId,
            String mensagem
    ) {}
}
