package com.gestao.financeiro.controller;

import com.gestao.financeiro.dto.request.AtualizarVinculoRequest;
import com.gestao.financeiro.dto.request.CriarConexaoRequest;
import com.gestao.financeiro.dto.request.SincronizarConexaoRequest;
import com.gestao.financeiro.dto.response.*;
import com.gestao.financeiro.entity.enums.OrigemSync;
import com.gestao.financeiro.service.ConexaoExternaService;
import com.gestao.financeiro.service.SincronizacaoService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/conexoes")
@RequiredArgsConstructor
public class ConexaoExternaController {

    private final ConexaoExternaService conexaoService;
    private final SincronizacaoService sincronizacaoService;

    @GetMapping("/status-ambiente")
    public ApiResponse<PluggyStatusAmbienteResponse> statusAmbiente() {
        return ApiResponse.ok(conexaoService.statusAmbiente());
    }

    @GetMapping
    public ApiResponse<List<ConexaoExternaResponse>> listar() {
        return ApiResponse.ok(conexaoService.listar());
    }

    @PostMapping("/connect-token")
    public ApiResponse<Map<String, String>> criarConnectToken(
            @RequestParam(required = false) String itemId
    ) {
        return ApiResponse.ok(conexaoService.criarConnectToken(itemId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ConexaoExternaResponse> criar(@Valid @RequestBody CriarConexaoRequest request) {
        return ApiResponse.created(conexaoService.criar(request));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revogar(@PathVariable Long id) {
        conexaoService.revogar(id);
    }

    @PostMapping("/{id}/sincronizar")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<SincronizacaoExecucaoResponse> sincronizar(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) SincronizarConexaoRequest request
    ) {
        Integer janela = request != null ? request.janelaDias() : null;
        return ApiResponse.ok(sincronizacaoService.sincronizarConexao(id, janela, OrigemSync.MANUAL));
    }

    @GetMapping("/{id}/execucoes")
    public ApiResponse<List<SincronizacaoExecucaoResponse>> listarExecucoes(
            @PathVariable Long id,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        return ApiResponse.ok(sincronizacaoService.listarExecucoes(id, pageable));
    }

    @GetMapping("/{id}/vinculos")
    public ApiResponse<List<ContaExternaVinculoResponse>> listarVinculos(@PathVariable Long id) {
        return ApiResponse.ok(conexaoService.listarVinculos(id));
    }

    @PutMapping("/{id}/vinculos/{vinculoId}")
    public ApiResponse<ContaExternaVinculoResponse> atualizarVinculo(
            @PathVariable Long id,
            @PathVariable Long vinculoId,
            @RequestBody AtualizarVinculoRequest request
    ) {
        return ApiResponse.ok(conexaoService.atualizarVinculo(id, vinculoId, request));
    }
}
