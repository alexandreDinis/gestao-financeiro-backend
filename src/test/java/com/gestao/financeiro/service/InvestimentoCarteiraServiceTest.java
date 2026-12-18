package com.gestao.financeiro.service;

import com.gestao.financeiro.dto.response.InvestimentoResumoResponse;
import com.gestao.financeiro.entity.enums.TipoMovimentacaoInvestimento;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InvestimentoCarteiraServiceTest {

    @Test
    void deveRecalcularPrecoMedioEmComprasEManterEmVendas() {
        // Compra 1: 100 cotas por R$ 1.000,00 -> PM = 10,00
        BigDecimal[] p1 = InvestimentoCarteiraService.calcularNovaPosicao(
                BigDecimal.ZERO, BigDecimal.ZERO,
                TipoMovimentacaoInvestimento.COMPRA,
                new BigDecimal("100"), new BigDecimal("1000.00")
        );
        assertEquals(0, new BigDecimal("100").compareTo(p1[0]));
        assertEquals(0, new BigDecimal("10.000000").compareTo(p1[1]));

        // Compra 2: 100 cotas por R$ 1.400,00 -> Qtd = 200, PM = 12,00
        BigDecimal[] p2 = InvestimentoCarteiraService.calcularNovaPosicao(
                p1[0], p1[1],
                TipoMovimentacaoInvestimento.COMPRA,
                new BigDecimal("100"), new BigDecimal("1400.00")
        );
        assertEquals(0, new BigDecimal("200").compareTo(p2[0]));
        assertEquals(0, new BigDecimal("12.000000").compareTo(p2[1]));

        // Venda parcial de 50 cotas -> Qtd = 150, PM PERMANECE 12,00!
        BigDecimal[] p3 = InvestimentoCarteiraService.calcularNovaPosicao(
                p2[0], p2[1],
                TipoMovimentacaoInvestimento.VENDA,
                new BigDecimal("50"), new BigDecimal("750.00")
        );
        assertEquals(0, new BigDecimal("150").compareTo(p3[0]));
        assertEquals(0, new BigDecimal("12.000000").compareTo(p3[1]));
    }

    @Test
    void dividendoEJcpNaoDevemAlterarPrecoMedioNemQuantidade() {
        BigDecimal[] p = InvestimentoCarteiraService.calcularNovaPosicao(
                new BigDecimal("150"), new BigDecimal("12.000000"),
                TipoMovimentacaoInvestimento.DIVIDENDO,
                BigDecimal.ZERO, new BigDecimal("120.00")
        );
        assertEquals(0, new BigDecimal("150").compareTo(p[0]));
        assertEquals(0, new BigDecimal("12.000000").compareTo(p[1]));
    }

    @Test
    void deveCalcularProgressoDasMetas74kE600k() {
        InvestimentoResumoResponse.ProgressoMeta m74 = InvestimentoCarteiraService.buildProgressoMeta(
                null, "Reserva de Emergência", "RESERVA_EMERGENCIA",
                new BigDecimal("37000.00"), new BigDecimal("74000.00")
        );
        assertEquals(new BigDecimal("50.00"), m74.percentualConcluido());
        assertEquals(new BigDecimal("37000.00"), m74.faltante());

        InvestimentoResumoResponse.ProgressoMeta m600 = InvestimentoCarteiraService.buildProgressoMeta(
                null, "Patrimônio Alvo", "PATRIMONIO_INVESTIDO",
                new BigDecimal("150000.00"), new BigDecimal("600000.00")
        );
        assertEquals(new BigDecimal("25.00"), m600.percentualConcluido());
        assertEquals(new BigDecimal("450000.00"), m600.faltante());
    }
}
