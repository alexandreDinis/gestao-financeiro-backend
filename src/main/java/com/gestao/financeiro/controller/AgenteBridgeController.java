package com.gestao.financeiro.controller;

import com.gestao.financeiro.dto.response.ApiResponse;
import com.gestao.financeiro.dto.response.ItemImportadoResponse;
import com.gestao.financeiro.dto.response.SincronizacaoExecucaoResponse;
import com.gestao.financeiro.entity.enums.TipoAnaliseIa;
import com.gestao.financeiro.service.AgenteBridgeService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Ponte Segura exclusiva para o Assistente (Sete) via Token revogável (ROLE_ASSISTANT_LIMITED).
 * Apenas 5 ações de leitura/triagem existem nesta rota.
 */
@RestController
@RequestMapping("/api/agente")
@RequiredArgsConstructor
public class AgenteBridgeController {

    private final AgenteBridgeService bridgeService;

    @PostMapping("/conexoes/sincronizar")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<List<SincronizacaoExecucaoResponse>> dispararSync(
            @RequestParam(required = false) Long conexaoId
    ) {
        return ApiResponse.ok(bridgeService.dispararSincronizacao(conexaoId));
    }

    @GetMapping("/caixa-entrada")
    public ApiResponse<List<ItemImportadoResponse>> listarPendentes(
            @PageableDefault(size = 50) Pageable pageable
    ) {
        return ApiResponse.ok(bridgeService.listarPendentes(pageable));
    }

    @PostMapping("/caixa-entrada/{itemId}/sugerir")
    public ApiResponse<ItemImportadoResponse> sugerir(
            @PathVariable Long itemId,
            @RequestBody AgenteBridgeService.SugerirItemRequest request
    ) {
        return ApiResponse.ok(bridgeService.sugerirItem(itemId, request));
    }

    @PostMapping("/caixa-entrada/lotes")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AgenteBridgeService.LotePreparadoResponse> prepararLote(
            @RequestBody AgenteBridgeService.PrepararLoteRequest request
    ) {
        return ApiResponse.created(bridgeService.prepararLote(request));
    }

    @GetMapping("/resumos/{tipo}")
    public ApiResponse<Map<String, Object>> lerResumo(
            @PathVariable TipoAnaliseIa tipo,
            @RequestParam(required = false) String periodo
    ) {
        return ApiResponse.ok(bridgeService.lerResumoAgregado(tipo, periodo));
    }
}
