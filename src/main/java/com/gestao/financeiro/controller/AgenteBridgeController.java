package com.gestao.financeiro.controller;

import com.gestao.financeiro.dto.response.ApiResponse;
import com.gestao.financeiro.dto.response.ImportacaoArquivoResponse;
import com.gestao.financeiro.dto.response.ItemImportadoResponse;
import com.gestao.financeiro.dto.response.SincronizacaoExecucaoResponse;
import com.gestao.financeiro.entity.enums.TipoAnaliseIa;
import com.gestao.financeiro.service.AgenteBridgeService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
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

    @GetMapping("/resumo")
    public ApiResponse<Map<String, Object>> lerResumoPadrao(
            @RequestParam(required = false) Integer mes,
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String periodo,
            @RequestParam(required = false, defaultValue = "LIVRE") TipoAnaliseIa tipo
    ) {
        String ref = periodo;
        if ((ref == null || ref.isBlank()) && mes != null && ano != null) {
            ref = String.format("%04d-%02d", ano, mes);
        }
        return ApiResponse.ok(bridgeService.lerResumoAgregado(tipo, ref));
    }

    @GetMapping("/catalogo")
    public ApiResponse<Map<String, Object>> listarCatalogo() {
        return ApiResponse.ok(bridgeService.listarCatalogo());
    }

    @PostMapping(value = "/caixa-entrada/importar-arquivo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ImportacaoArquivoResponse> importarArquivo(
            @RequestPart("arquivo") MultipartFile arquivo,
            @RequestParam(required = false) Long contaId,
            @RequestParam(required = false) Long cartaoId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataCorte
    ) {
        return ApiResponse.ok(bridgeService.importarArquivo(arquivo, contaId, cartaoId, dataCorte));
    }

    @PostMapping(value = "/caixa-entrada/importar-conteudo", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<ImportacaoArquivoResponse> importarConteudo(
            @RequestBody AgenteBridgeService.ImportarConteudoRequest request
    ) {
        return ApiResponse.ok(bridgeService.importarConteudo(request));
    }
}
