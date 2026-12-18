package com.gestao.financeiro.controller;

import com.gestao.financeiro.dto.response.ApiResponse;
import com.gestao.financeiro.service.TokenAssistenteService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/configuracoes/tokens-assistente")
@RequiredArgsConstructor
public class TokenAssistenteController {

    private final TokenAssistenteService tokenService;

    @GetMapping
    public ApiResponse<List<TokenAssistenteService.TokenResumoResponse>> listar() {
        return ApiResponse.ok(tokenService.listar());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TokenAssistenteService.TokenCriadoResponse> criar(
            @RequestBody(required = false) TokenAssistenteService.CriarTokenRequest request
    ) {
        return ApiResponse.created(tokenService.criar(
                request != null ? request : new TokenAssistenteService.CriarTokenRequest("Assistente Sete", null, 90)
        ));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revogar(@PathVariable Long id) {
        tokenService.revogar(id);
    }
}
