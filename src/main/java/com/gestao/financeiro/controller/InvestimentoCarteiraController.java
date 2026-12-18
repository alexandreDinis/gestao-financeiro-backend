package com.gestao.financeiro.controller;

import com.gestao.financeiro.dto.request.AtualizarCotacaoRequest;
import com.gestao.financeiro.dto.request.CriarAtivoInvestimentoRequest;
import com.gestao.financeiro.dto.request.RegistrarMovimentacaoInvestimentoRequest;
import com.gestao.financeiro.dto.response.*;
import com.gestao.financeiro.entity.enums.TipoMovimentacaoInvestimento;
import com.gestao.financeiro.service.InvestimentoCarteiraService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/investimentos")
@RequiredArgsConstructor
public class InvestimentoCarteiraController {

    private final InvestimentoCarteiraService carteiraService;

    @GetMapping("/resumo")
    public ApiResponse<InvestimentoResumoResponse> resumo() {
        return ApiResponse.ok(carteiraService.resumo());
    }

    @GetMapping("/ativos")
    public ApiResponse<List<AtivoInvestimentoResponse>> listarAtivos() {
        return ApiResponse.ok(carteiraService.listarAtivos());
    }

    @PostMapping("/ativos")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AtivoInvestimentoResponse> criarAtivo(@Valid @RequestBody CriarAtivoInvestimentoRequest request) {
        return ApiResponse.created(carteiraService.criarAtivo(request));
    }

    @GetMapping("/posicoes")
    public ApiResponse<List<PosicaoInvestimentoResponse>> listarPosicoes(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataReferencia
    ) {
        return ApiResponse.ok(carteiraService.listarPosicoes(dataReferencia));
    }

    @PutMapping("/posicoes/{ativoId}/cotacao")
    public ApiResponse<PosicaoInvestimentoResponse> atualizarCotacao(
            @PathVariable Long ativoId,
            @Valid @RequestBody AtualizarCotacaoRequest request
    ) {
        return ApiResponse.ok(carteiraService.atualizarCotacao(ativoId, request));
    }

    @GetMapping("/movimentacoes")
    public ApiResponse<List<MovimentacaoInvestimentoResponse>> listarMovimentacoes(
            @RequestParam(required = false) Long ativoId,
            @RequestParam(required = false) TipoMovimentacaoInvestimento tipo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim
    ) {
        return ApiResponse.ok(carteiraService.listarMovimentacoes(ativoId, tipo, inicio, fim));
    }

    @PostMapping("/movimentacoes")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<MovimentacaoInvestimentoResponse> registrarMovimentacao(
            @Valid @RequestBody RegistrarMovimentacaoInvestimentoRequest request
    ) {
        return ApiResponse.created(carteiraService.registrarMovimentacao(request));
    }

    @PostMapping("/sincronizar-pluggy/{conexaoId}")
    public ApiResponse<Map<String, Integer>> sincronizarPluggy(
            @PathVariable Long conexaoId,
            @RequestParam Long contaInvestimentoId
    ) {
        int atualizados = carteiraService.sincronizarPluggy(conexaoId, contaInvestimentoId);
        return ApiResponse.ok(Map.of("ativosAtualizados", atualizados));
    }
}
