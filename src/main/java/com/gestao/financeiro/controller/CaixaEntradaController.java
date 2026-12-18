package com.gestao.financeiro.controller;

import com.gestao.financeiro.dto.request.AprovarItemImportadoRequest;
import com.gestao.financeiro.dto.request.AprovarLoteRequest;
import com.gestao.financeiro.dto.response.*;
import com.gestao.financeiro.entity.enums.AcaoStaging;
import com.gestao.financeiro.entity.enums.StatusItemImportado;
import com.gestao.financeiro.service.CaixaEntradaService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/caixa-entrada")
@RequiredArgsConstructor
public class CaixaEntradaController {

    private final CaixaEntradaService caixaEntradaService;

    @GetMapping
    public ApiResponse<List<ItemImportadoResponse>> listar(
            @RequestParam(required = false, defaultValue = "PENDENTE") StatusItemImportado status,
            @RequestParam(required = false) AcaoStaging acao,
            @RequestParam(required = false) Long contaId,
            @RequestParam(required = false) Long cartaoId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataInicio,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataFim,
            @RequestParam(required = false) String busca,
            @PageableDefault(size = 50) Pageable pageable
    ) {
        return ApiResponse.ok(caixaEntradaService.listar(
                status, acao, contaId, cartaoId, dataInicio, dataFim, busca, pageable
        ));
    }

    @GetMapping("/resumo")
    public ApiResponse<CaixaEntradaResumoResponse> resumo() {
        return ApiResponse.ok(caixaEntradaService.resumo());
    }

    @PostMapping(value = "/importar-arquivo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ImportacaoArquivoResponse> importarArquivo(
            @RequestPart("arquivo") MultipartFile arquivo,
            @RequestParam(required = false) Long contaId,
            @RequestParam(required = false) Long cartaoId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataCorte
    ) {
        return ApiResponse.ok(caixaEntradaService.importarArquivo(arquivo, contaId, cartaoId, dataCorte));
    }

    @PostMapping("/{itemId}/aprovar")
    public ApiResponse<ItemImportadoResponse> aprovar(
            @PathVariable Long itemId,
            @RequestBody(required = false) AprovarItemImportadoRequest request
    ) {
        return ApiResponse.ok(caixaEntradaService.aprovar(itemId, request));
    }

    @PostMapping("/aprovar-lote")
    public ApiResponse<AprovarLoteResponse> aprovarLote(@Valid @RequestBody AprovarLoteRequest request) {
        return ApiResponse.ok(caixaEntradaService.aprovarLote(request));
    }

    @PostMapping("/{itemId}/ignorar")
    public ApiResponse<ItemImportadoResponse> ignorar(@PathVariable Long itemId) {
        return ApiResponse.ok(caixaEntradaService.ignorar(itemId));
    }

    @PostMapping("/reprocessar-sugestoes")
    public ApiResponse<Integer> reprocessarSugestoes() {
        return ApiResponse.ok(caixaEntradaService.reprocessarSugestoes());
    }
}
