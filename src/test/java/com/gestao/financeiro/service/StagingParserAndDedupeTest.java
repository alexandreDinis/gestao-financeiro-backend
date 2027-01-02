package com.gestao.financeiro.service;

import com.gestao.financeiro.entity.Categoria;
import com.gestao.financeiro.entity.RegraCategorizacao;
import com.gestao.financeiro.entity.enums.AcaoStaging;
import com.gestao.financeiro.entity.enums.DirecaoMovimento;
import com.gestao.financeiro.entity.enums.TipoCorrespondenciaRegra;
import com.gestao.financeiro.integration.parser.CsvImportParser;
import com.gestao.financeiro.integration.parser.ImportedRawTransaction;
import com.gestao.financeiro.integration.parser.OfxImportParser;
import com.gestao.financeiro.integration.parser.StagingNormalizer;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class StagingParserAndDedupeTest {

    private final OfxImportParser ofxParser = new OfxImportParser();
    private final CsvImportParser csvParser = new CsvImportParser();

    @Test
    void deveNormalizarDescricaoEDetectarParcelas() {
        assertEquals("ASSAI ATACADISTA LJ 042", StagingNormalizer.normalizarDescricao("  Assaí Atacadista - Lj. 042  "));
        assertEquals("MERCADO LIVRE", StagingNormalizer.extrairPadraoRegra("Mercado Livre 2/10 998877"));

        int[] parc = StagingNormalizer.detectarParcela("MERCADO LIVRE PARC 02/10");
        assertNotNull(parc);
        assertEquals(2, parc[0]);
        assertEquals(10, parc[1]);
    }

    @Test
    void deveGerarHashDeterministicoEDiferenciarOcorrenciasNoMesmoDia() {
        LocalDate d = LocalDate.of(2026, 12, 18);
        String h1 = StagingNormalizer.calcularHashConteudo("CONTA:1", d, new BigDecimal("-12.00"), "Café Padaria", 1);
        String h1Repeat = StagingNormalizer.calcularHashConteudo("CONTA:1", d, new BigDecimal("-12.0"), "CAFE PADARIA", 1);
        String h2 = StagingNormalizer.calcularHashConteudo("CONTA:1", d, new BigDecimal("-12.00"), "Café Padaria", 2);

        assertEquals(h1, h1Repeat, "Reimportação idêntica deve gerar o mesmo hash");
        assertNotEquals(h1, h2, "Segunda compra idêntica no mesmo dia deve ter hash distinto");
    }

    @Test
    void deveFazerParseDeOfxBrasileiro() {
        String ofx = """
                OFXHEADER:100
                <OFX>
                <BANKTRANLIST>
                <STMTTRN>
                <TRNTYPE>DEBIT
                <DTPOSTED>20261215120000[-3:BRT]
                <TRNAMT>-248.90
                <FITID>FIT-99881
                <MEMO>ASSAI ATACADISTA LJ 042
                </STMTTRN>
                <STMTTRN>
                <TRNTYPE>CREDIT
                <DTPOSTED>20261216
                <TRNAMT>1500.00
                <FITID>FIT-99882
                <MEMO>PIX RECEBIDO CLIENTE
                </STMTTRN>
                </BANKTRANLIST>
                </OFX>
                """;

        List<ImportedRawTransaction> list = ofxParser.parse(ofx, false);
        assertEquals(2, list.size());
        assertEquals("OFX:FIT-99881", list.get(0).idExterno());
        assertEquals(LocalDate.of(2026, 12, 15), list.get(0).data());
        assertEquals(new BigDecimal("-248.90"), list.get(0).valor());
        assertEquals(new BigDecimal("1500.00"), list.get(1).valor());
    }

    @Test
    void deveFazerParseDeCsvBrENubankCartao() {
        String csvBr = """
                Data;Descrição;Valor
                18/12/2026;iFood Pedido 123;-89,50
                17/12/2026;PIX XP Investimentos;-1.500,00
                """;
        List<ImportedRawTransaction> brList = csvParser.parse(csvBr, false);
        assertEquals(2, brList.size());
        assertEquals(new BigDecimal("-89.50"), brList.get(0).valor());
        assertEquals(new BigDecimal("-1500.00"), brList.get(1).valor());

        String csvNubankCard = """
                date,title,amount
                2026-12-10,Mercado Livre 2/10,129.90
                """;
        List<ImportedRawTransaction> cardList = csvParser.parse(csvNubankCard, true);
        assertEquals(1, cardList.size());
        assertEquals(new BigDecimal("-129.90"), cardList.get(0).valor());
        assertEquals(2, cardList.get(0).parcelaAtual());
        assertEquals(10, cardList.get(0).totalParcelas());

        String csvComColunasParcela = """
                data;descricao;valor;parcela_atual;total_parcelas;valor_total
                01/01/2027;MERCADO PAGO LOJA;118,48;1;4;473,92
                """;
        List<ImportedRawTransaction> pluggyCsv = csvParser.parse(csvComColunasParcela, true);
        assertEquals(1, pluggyCsv.size());
        assertEquals(new BigDecimal("-118.48"), pluggyCsv.get(0).valor());
        assertEquals(1, pluggyCsv.get(0).parcelaAtual());
        assertEquals(4, pluggyCsv.get(0).totalParcelas());
        assertTrue(pluggyCsv.get(0).payloadResumoJson().contains("\"totalAmount\":473.92"));
    }

    @Test
    void deveAplicarMelhorRegraDeCategorizacao() {
        RegraCategorizacaoService svc = new RegraCategorizacaoService(null, null, null, null);
        Categoria mercado = new Categoria();
        mercado.setNome("Mercado");

        RegraCategorizacao r1 = RegraCategorizacao.builder()
                .padraoDescricao("ASSAI")
                .tipoCorrespondencia(TipoCorrespondenciaRegra.CONTEM)
                .direcao(DirecaoMovimento.SAIDA)
                .acaoSugerida(AcaoStaging.CATEGORIZAR)
                .categoria(mercado)
                .ativa(true)
                .build();

        Optional<RegraCategorizacao> matchSaida = svc.encontrarMelhorRegra(
                List.of(r1), "Assaí Atacadista Loja 04", DirecaoMovimento.SAIDA, null
        );
        assertTrue(matchSaida.isPresent());
        assertEquals("Mercado", matchSaida.get().getCategoria().getNome());

        Optional<RegraCategorizacao> matchEntrada = svc.encontrarMelhorRegra(
                List.of(r1), "Estorno Assaí", DirecaoMovimento.ENTRADA, null
        );
        assertTrue(matchEntrada.isEmpty(), "Regra de SAIDA não deve aplicar em ENTRADA");
    }
}
