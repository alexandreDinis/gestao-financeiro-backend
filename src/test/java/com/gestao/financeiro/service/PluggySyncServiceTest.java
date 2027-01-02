package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.response.ImportacaoArquivoResponse;
import com.gestao.financeiro.dto.response.SincronizacaoExecucaoResponse;
import com.gestao.financeiro.entity.ConexaoExterna;
import com.gestao.financeiro.entity.Conta;
import com.gestao.financeiro.entity.ContaExternaVinculo;
import com.gestao.financeiro.entity.SincronizacaoExecucao;
import com.gestao.financeiro.entity.enums.*;
import com.gestao.financeiro.exception.ConflictException;
import com.gestao.financeiro.exception.ExternalProviderException;
import com.gestao.financeiro.integration.pluggy.PluggyClient;
import com.gestao.financeiro.integration.pluggy.PluggyDtos;
import com.gestao.financeiro.repository.ConexaoExternaRepository;
import com.gestao.financeiro.repository.ContaExternaVinculoRepository;
import com.gestao.financeiro.repository.SincronizacaoExecucaoRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PluggySyncServiceTest {

    @Mock private ConexaoExternaRepository conexaoRepository;
    @Mock private ContaExternaVinculoRepository vinculoRepository;
    @Mock private SincronizacaoExecucaoRepository execucaoRepository;
    @Mock private ConexaoExternaService conexaoService;
    @Mock private CaixaEntradaService caixaEntradaService;
    @Mock private PluggyClient pluggyClient;
    @Mock private AuditoriaService auditoriaService;

    @InjectMocks private SincronizacaoService sincronizacaoService;

    private ConexaoExterna conexao;
    private ContaExternaVinculo vinculo;

    @BeforeEach
    void setup() {
        TenantContext.setTenantId(2L);
        conexao = ConexaoExterna.builder()
                .provedor(ProvedorConexao.PLUGGY)
                .itemIdExterno("item-nubank-123")
                .instituicaoNome("Nubank")
                .status(StatusConexao.ATIVA)
                .dataCorteInicial(LocalDate.of(2026, 12, 1))
                .sincronizacaoAutomatica(true)
                .build();
        conexao.setId(10L);
        conexao.setTenantId(2L);

        Conta conta = new Conta();
        conta.setId(3L);
        conta.setNome("Nubank Corrente");

        vinculo = ContaExternaVinculo.builder()
                .conexao(conexao)
                .contaExternaId("acc-ext-1")
                .tipo(TipoVinculoExterno.CONTA)
                .nomeExterno("Conta Corrente")
                .contaInterna(conta)
                .ignorar(false)
                .ativo(true)
                .build();
        vinculo.setId(20L);
        vinculo.setTenantId(2L);
    }

    @AfterEach
    void teardown() {
        TenantContext.clear();
    }

    @Test
    void deveBloquearCom409QuandoJaExisteSyncRodando() {
        when(conexaoService.findConexaoById(10L)).thenReturn(conexao);
        when(execucaoRepository.existsByConexaoIdAndStatus(10L, StatusSyncExecucao.RODANDO)).thenReturn(true);

        assertThrows(ConflictException.class, () ->
                sincronizacaoService.sincronizarConexao(10L, 30, OrigemSync.MANUAL));
        verifyNoInteractions(pluggyClient);
    }

    @Test
    void devePausarSyncAutomaticaQuandoConsentimentoExpirar() {
        when(conexaoService.findConexaoById(10L)).thenReturn(conexao);
        when(execucaoRepository.existsByConexaoIdAndStatus(10L, StatusSyncExecucao.RODANDO)).thenReturn(false);
        when(execucaoRepository.saveAndFlush(any(SincronizacaoExecucao.class))).thenAnswer(inv -> {
            SincronizacaoExecucao e = inv.getArgument(0);
            e.setId(99L);
            return e;
        });

        PluggyDtos.PluggyItem expired = new PluggyDtos.PluggyItem(
                "item-nubank-123", "Nubank", null, "LOGIN_ERROR", "INVALID_CREDENTIALS",
                LocalDateTime.now().minusDays(1), "INVALID_CREDENTIALS", "Consentimento expirado"
        );
        when(pluggyClient.buscarItem("item-nubank-123")).thenReturn(expired);
        when(conexaoService.mapearStatusPluggy("LOGIN_ERROR", "INVALID_CREDENTIALS")).thenReturn(StatusConexao.EXPIRADA);

        SincronizacaoExecucaoResponse resp = sincronizacaoService.sincronizarConexao(10L, null, OrigemSync.MANUAL);

        assertEquals(StatusSyncExecucao.ERRO, resp.status());
        assertEquals("CONSENTIMENTO_EXPIRADO", resp.codigoErro());
        assertEquals(StatusConexao.EXPIRADA, conexao.getStatus());
        assertFalse(conexao.getSincronizacaoAutomatica());
        verify(auditoriaService).registrar(eq("CONSENTIMENTO_EXPIRADO"), anyString(), anyString(), eq(10L), anyString());
    }

    @Test
    void deveSincronizarComSucessoEContabilizarDuplicados() {
        when(conexaoService.findConexaoById(10L)).thenReturn(conexao);
        when(execucaoRepository.existsByConexaoIdAndStatus(10L, StatusSyncExecucao.RODANDO)).thenReturn(false);
        when(execucaoRepository.saveAndFlush(any(SincronizacaoExecucao.class))).thenAnswer(inv -> {
            SincronizacaoExecucao e = inv.getArgument(0);
            e.setId(100L);
            return e;
        });

        PluggyDtos.PluggyItem okItem = new PluggyDtos.PluggyItem(
                "item-nubank-123", "Nubank", null, "UPDATED", "SUCCESS",
                LocalDateTime.now().plusMonths(6), null, null
        );
        when(pluggyClient.buscarItem("item-nubank-123")).thenReturn(okItem);
        when(conexaoService.mapearStatusPluggy("UPDATED", "SUCCESS")).thenReturn(StatusConexao.ATIVA);
        when(vinculoRepository.findByConexaoId(10L)).thenReturn(List.of(vinculo));
        when(pluggyClient.listarTransacoes(eq("acc-ext-1"), any(), any())).thenReturn(List.of(
                new PluggyDtos.PluggyTransaction("tx-1", LocalDate.of(2026, 12, 18), "ASSAI", new BigDecimal("-120.00"), "DEBIT", "POSTED", null, null, null, null),
                new PluggyDtos.PluggyTransaction("tx-2", LocalDate.of(2026, 12, 17), "IFOOD", new BigDecimal("-45.00"), "DEBIT", "POSTED", null, null, null, null)
        ));
        when(caixaEntradaService.ingerirTransacoesBrutas(
                eq(2L), eq(ProvedorConexao.PLUGGY), eq("CONTA:3"), any(), isNull(), eq(conexao), eq(vinculo), any(), anyList()
        )).thenReturn(new ImportacaoArquivoResponse("PLUGGY", 2, 1, 1, 0, 1));

        SincronizacaoExecucaoResponse resp = sincronizacaoService.sincronizarConexao(10L, null, OrigemSync.MANUAL);

        assertEquals(StatusSyncExecucao.SUCESSO, resp.status());
        assertEquals(2, resp.itensLidos());
        assertEquals(1, resp.itensNovos());
        assertEquals(1, resp.itensDuplicados());
    }

    @Test
    void deveTratarExcecaoDeConsentimentoExpiradoDoPluggyClient() {
        when(conexaoService.findConexaoById(10L)).thenReturn(conexao);
        when(execucaoRepository.existsByConexaoIdAndStatus(10L, StatusSyncExecucao.RODANDO)).thenReturn(false);
        when(execucaoRepository.saveAndFlush(any(SincronizacaoExecucao.class))).thenAnswer(inv -> {
            SincronizacaoExecucao e = inv.getArgument(0);
            e.setId(101L);
            return e;
        });
        when(pluggyClient.buscarItem("item-nubank-123"))
                .thenThrow(new ExternalProviderException("PLUGGY_CONSENT_EXPIRED", "Expirado", true));

        assertThrows(ExternalProviderException.class, () ->
                sincronizacaoService.sincronizarConexao(10L, null, OrigemSync.MANUAL));
        assertEquals(StatusConexao.EXPIRADA, conexao.getStatus());
        assertFalse(conexao.getSincronizacaoAutomatica());
    }
}
