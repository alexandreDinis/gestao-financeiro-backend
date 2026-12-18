package com.gestao.financeiro.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record AprovarLoteRequest(
        @NotEmpty(message = "Informe ao menos um item para aprovar em lote")
        @Valid
        List<ItemLote> itens
) {
    public record ItemLote(
            @NotNull(message = "ID do item é obrigatório")
            Long itemId,
            AprovarItemImportadoRequest dados
    ) {}
}
