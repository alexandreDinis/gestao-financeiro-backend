package com.gestao.financeiro.controller;

import com.gestao.financeiro.dto.request.RegraCategorizacaoRequest;
import com.gestao.financeiro.dto.response.ApiResponse;
import com.gestao.financeiro.dto.response.RegraCategorizacaoResponse;
import com.gestao.financeiro.service.RegraCategorizacaoService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/regras-categorizacao")
@RequiredArgsConstructor
public class RegraCategorizacaoController {

    private final RegraCategorizacaoService regraService;

    @GetMapping
    public ApiResponse<List<RegraCategorizacaoResponse>> listar() {
        return ApiResponse.ok(regraService.listar());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RegraCategorizacaoResponse> criar(@Valid @RequestBody RegraCategorizacaoRequest request) {
        return ApiResponse.created(regraService.criar(request));
    }

    @PutMapping("/{id}")
    public ApiResponse<RegraCategorizacaoResponse> atualizar(
            @PathVariable Long id,
            @Valid @RequestBody RegraCategorizacaoRequest request
    ) {
        return ApiResponse.ok(regraService.atualizar(id, request));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deletar(@PathVariable Long id) {
        regraService.deletar(id);
    }
}
