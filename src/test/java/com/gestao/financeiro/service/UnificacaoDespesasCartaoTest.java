package com.gestao.financeiro.service;

import com.gestao.financeiro.dto.response.FluxoMensalResponse;
import com.gestao.financeiro.entity.Conta;
import com.gestao.financeiro.entity.enums.TipoConta;
import com.gestao.financeiro.repository.ContaRepository;
import com.gestao.financeiro.repository.LancamentoRepository;
import com.gestao.financeiro.repository.ParcelaRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UnificacaoDespesasCartaoTest {

    @Mock private ContaRepository contaRepository;
    @Mock private LancamentoRepository lancamentoRepository;
    @Mock private ParcelaRepository parcelaRepository;

    @Test
    @DisplayName("fluxoMensal ignora conta CARTAO_CREDITO no loop e soma todas as parcelas por vencimento (pagas ou não)")
    void fluxoMensalUsaRegraUnificada() {
        RelatorioService svc = new RelatorioService(null, contaRepository, lancamentoRepository, null, parcelaRepository);

        Conta corrente = Conta.builder().nome("MP").tipo(TipoConta.CORRENTE).ativa(true).build();
        corrente.setId(3L);
        Conta cartao = Conta.builder().nome("MpCredito").tipo(TipoConta.CARTAO_CREDITO).ativa(true).build();
        cartao.setId(2L);

        when(contaRepository.findByAtivaTrue(any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(corrente, cartao)));
        when(lancamentoRepository.somarCreditosPorContaEPeriodo(eq(3L), any(LocalDate.class), any(LocalDate.class)))
                .thenReturn(new BigDecimal("15000.00"));
        when(lancamentoRepository.somarDebitosPorContaEPeriodo(eq(3L), any(LocalDate.class), any(LocalDate.class)))
                .thenReturn(new BigDecimal("9957.88"));
        when(parcelaRepository.somarTodasParcelasCartaoPorVencimento(any(LocalDate.class), any(LocalDate.class)))
                .thenReturn(new BigDecimal("4334.69"));

        List<FluxoMensalResponse> fluxo = svc.fluxoMensal(1);

        assertEquals(1, fluxo.size());
        assertEquals(new BigDecimal("15000.00"), fluxo.get(0).receitas());
        assertEquals(new BigDecimal("14292.57"), fluxo.get(0).despesas());
        assertEquals(new BigDecimal("707.43"), fluxo.get(0).saldo());

        verify(lancamentoRepository, never()).somarDebitosPorContaEPeriodo(eq(2L), any(), any());
        verify(lancamentoRepository, never()).somarCreditosPorContaEPeriodo(eq(2L), any(), any());
        verify(parcelaRepository).somarTodasParcelasCartaoPorVencimento(any(), any());
        verify(parcelaRepository, never()).somarParcelasPorVencimento(any(), any());
    }
}
