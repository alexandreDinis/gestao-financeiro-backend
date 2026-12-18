package com.gestao.financeiro.controller;

import com.gestao.financeiro.dto.response.ApiResponse;
import com.gestao.financeiro.service.IaAnaliseService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/ia")
@RequiredArgsConstructor
public class IaAnaliseController {

    private final IaAnaliseService iaService;

    @GetMapping("/config")
    public ApiResponse<IaAnaliseService.IaConfigResponse> obterConfig() {
        return ApiResponse.ok(iaService.obterConfig());
    }

    @PutMapping("/config")
    public ApiResponse<IaAnaliseService.IaConfigResponse> salvarConfig(
            @RequestBody IaAnaliseService.IaConfigRequest request
    ) {
        return ApiResponse.ok(iaService.salvarConfig(request));
    }

    @PostMapping("/analises")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<IaAnaliseService.AnaliseIaResponse> gerarAnalise(
            @RequestBody IaAnaliseService.CriarAnaliseIaRequest request
    ) {
        return ApiResponse.created(iaService.gerarAnalise(request));
    }

    @GetMapping("/analises")
    public ApiResponse<List<IaAnaliseService.AnaliseIaResponse>> listarHistorico(
            @PageableDefault(size = 20) Pageable pageable
    ) {
        return ApiResponse.ok(iaService.listarHistorico(pageable));
    }

    @DeleteMapping("/analises/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deletarAnalise(@PathVariable Long id) {
        iaService.deletarAnalise(id);
    }
}
