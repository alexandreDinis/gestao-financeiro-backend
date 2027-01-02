package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.dto.request.AprovarItemImportadoRequest;
import com.gestao.financeiro.dto.request.CompraCartaoRequest;
import com.gestao.financeiro.dto.response.FaturaCartaoResponse;
import com.gestao.financeiro.dto.response.ItemImportadoResponse;
import com.gestao.financeiro.entity.*;
import com.gestao.financeiro.entity.enums.*;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.integration.parser.CsvImportParser;
import com.gestao.financeiro.integration.parser.ImportedRawTransaction;
import com.gestao.financeiro.integration.parser.OfxImportParser;
import com.gestao.financeiro.integration.parser.StagingNormalizer;
import com.gestao.financeiro.provider.DateProvider;
import com.gestao.financeiro.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ParcelasCartaoCaixaEntradaTest {

    private static final Long TENANT_ID = 1L;
    private static final Long CARTAO_ID = 10L;
    private static final Long CATEGORIA_ID = 20L;

    // StagingMatchEngine mocks
    @Mock private RegraCategorizacaoService regraService;
    @Mock private FaturaCartaoRepository faturaRepository;
    @Mock private ParcelaDividaRepository parcelaDividaRepository;
    @Mock private TransacaoRecorrenteRepository recorrenteRepository;
    @Mock private ContaRepository contaRepository;
    @Mock private TransacaoRepository transacaoRepository;
    @Mock private ParcelaRepository parcelaRepository;
    @Mock private ItemImportadoRepository itemRepository;

    // CartaoCreditoService extra mocks
    @Mock private CartaoCreditoRepository cartaoRepository;
    @Mock private CategoriaRepository categoriaRepository;
    @Mock private IdempotencyControlRepository idempotencyRepository;
    @Mock private DateProvider dateProvider;

    // CaixaEntradaService extra mocks
    @Mock private RegraCategorizacaoRepository regraRepository;
    @Mock private OfxImportParser ofxParserMock;
    @Mock private CsvImportParser csvParserMock;
    @Mock private StagingMatchEngine matchEngineMock;
    @Mock private TransacaoService transacaoService;
    @Mock private CartaoCreditoService cartaoCreditoServiceMock;
    @Mock private DividaService dividaService;
    @Mock private TransacaoRecorrenteService recorrenteService;

    private StagingMatchEngine matchEngine;
    private CartaoCreditoService cartaoCreditoService;
    private CaixaEntradaService caixaEntradaService;

    private Conta contaCartao;
    private CartaoCredito cartao;
    private Categoria categoria;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT_ID);

        contaCartao = Conta.builder()
                .nome("NuCredito")
                .tipo(TipoConta.CARTAO_CREDITO)
                .ativa(true)
                .saldoInicial(BigDecimal.ZERO)
                .build();
        contaCartao.setId(100L);
        contaCartao.setTenantId(TENANT_ID);

        cartao = CartaoCredito.builder()
                .conta(contaCartao)
                .bandeira("Mastercard")
                .limite(new BigDecimal("5000.00"))
                .diaFechamento(10)
                .diaVencimento(17)
                .build();
        cartao.setId(CARTAO_ID);
        cartao.setTenantId(TENANT_ID);

        categoria = Categoria.builder()
                .nome("Assinaturas")
                .tipo(TipoCategoria.DESPESA)
                .build();
        categoria.setId(CATEGORIA_ID);
        categoria.setTenantId(TENANT_ID);

        matchEngine = new StagingMatchEngine(
                regraService,
                faturaRepository,
                parcelaDividaRepository,
                recorrenteRepository,
                contaRepository,
                transacaoRepository,
                parcelaRepository,
                itemRepository
        );

        cartaoCreditoService = new CartaoCreditoService(
                cartaoRepository,
                contaRepository,
                categoriaRepository,
                faturaRepository,
                parcelaRepository,
                transacaoRepository,
                idempotencyRepository,
                dateProvider
        );

        caixaEntradaService = new CaixaEntradaService(
                itemRepository,
                regraRepository,
                contaRepository,
                cartaoRepository,
                categoriaRepository,
                transacaoRepository,
                parcelaRepository,
                ofxParserMock,
                csvParserMock,
                matchEngineMock,
                regraService,
                transacaoService,
                cartaoCreditoServiceMock,
                dividaService,
                recorrenteService
        );
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────────

    private ItemImportado novoItemCartao(
            Long id, String desc, LocalDate data, BigDecimal valorSigned, Integer parcelaAtual, Integer totalParcelas
    ) {
        ItemImportado item = ItemImportado.builder()
                .provedor(ProvedorConexao.CSV)
                .dataOriginal(data)
                .descricaoOriginal(desc)
                .valorOriginal(valorSigned)
                .tipoMovimento(TipoMovimentoImportado.CARTAO)
                .parcelaAtual(parcelaAtual)
                .totalParcelas(totalParcelas)
                .status(StatusItemImportado.PENDENTE)
                .acaoSugerida(AcaoStaging.CATEGORIZAR)
                .cartaoDestinoImportacao(cartao)
                .build();
        item.setId(id);
        item.setTenantId(TENANT_ID);
        return item;
    }

    private Parcela novaParcela(
            Long parcelaId, Long transacaoId, String descTx, LocalDate dataCompra,
            int num, int total, BigDecimal valorParcela
    ) {
        Transacao tx = Transacao.builder()
                .descricao(descTx)
                .data(dataCompra)
                .valor(valorParcela.multiply(BigDecimal.valueOf(total)))
                .tipo(TipoTransacao.DESPESA)
                .status(StatusTransacao.PENDENTE)
                .categoria(categoria)
                .numeroParcelas(total)
                .build();
        tx.setId(transacaoId);
        tx.setTenantId(TENANT_ID);

        Parcela p = Parcela.builder()
                .transacao(tx)
                .numeroParcela(num)
                .totalParcelas(total)
                .valorParcela(valorParcela)
                .dataVencimento(dataCompra.plusMonths(num))
                .paga(false)
                .build();
        p.setId(parcelaId);
        p.setTenantId(TENANT_ID);
        return p;
    }

    private FaturaCartaoResponse faturaResponseStub(Long id, int mes, int ano) {
        return new FaturaCartaoResponse(
                id, CARTAO_ID, "Mastercard", mes, ano,
                BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, BigDecimal.ZERO,
                LocalDate.of(ano, mes, 17).toString(), StatusFatura.ABERTA, List.of(), null
        );
    }

    // ─────────────────────────────────────────────────────────────────────────
    // GRUPO 1 — StagingMatchEngine (conciliação anti-duplicidade)
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("1. Parcela N/M já registrada (mesma descrição, valor e N/M) sugere CONCILIAR_TRANSACAO / PARCELA_CARTAO")
    void matchParcelaExistentePorDescricaoEParcela() {
        ItemImportado item = novoItemCartao(1L, "Brasil Paralelo 3/12", LocalDate.of(2026, 11, 19),
                new BigDecimal("-42.90"), 3, 12);
        Parcela existente = novaParcela(501L, 901L, "Brasil Paralelo", LocalDate.of(2026, 9, 19),
                3, 12, new BigDecimal("42.90"));

        when(parcelaRepository.findCandidatasConciliacaoCartao(eq(TENANT_ID), eq(CARTAO_ID), any(), any()))
                .thenReturn(List.of(existente));
        when(itemRepository.existsParcelaJaConciliada(TENANT_ID, 501L)).thenReturn(false);

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.CONCILIAR_TRANSACAO, item.getAcaoSugerida());
        assertEquals(TipoMatchStaging.PARCELA_CARTAO, item.getMatchSugeridoTipo());
        assertEquals(501L, item.getMatchSugeridoId());
        assertEquals(categoria, item.getCategoriaSugerida());
        assertEquals(OrigemSugestaoStaging.MATCH_SISTEMA, item.getOrigemSugestao());
        assertTrue(item.getJustificativaSugestao().contains("3/12"));
    }

    @Test
    @DisplayName("2. Parcela N/M com diferença de até R$ 0,05 (arredondamento) ainda concilia")
    void matchParcelaComToleranciaDeCincoCentavos() {
        ItemImportado item = novoItemCartao(2L, "Loja Tech 2/10", LocalDate.of(2026, 12, 10),
                new BigDecimal("-99.99"), 2, 10);
        Parcela existente = novaParcela(502L, 902L, "Loja Tech", LocalDate.of(2026, 11, 10),
                2, 10, new BigDecimal("100.03"));

        when(parcelaRepository.findCandidatasConciliacaoCartao(eq(TENANT_ID), eq(CARTAO_ID),
                eq(new BigDecimal("99.94")), eq(new BigDecimal("100.04"))))
                .thenReturn(List.of(existente));
        when(itemRepository.existsParcelaJaConciliada(TENANT_ID, 502L)).thenReturn(false);

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.CONCILIAR_TRANSACAO, item.getAcaoSugerida());
        assertEquals(502L, item.getMatchSugeridoId());
    }

    @Test
    @DisplayName("3. Conciliação de compra do cartão tem PRIORIDADE sobre regra aprendida")
    void matchCartaoTemPrioridadeSobreRegraAprendida() {
        ItemImportado item = novoItemCartao(3L, "Brasil Paralelo 3/12", LocalDate.of(2026, 11, 19),
                new BigDecimal("-42.90"), 3, 12);
        Parcela existente = novaParcela(503L, 903L, "Brasil Paralelo", LocalDate.of(2026, 9, 19),
                3, 12, new BigDecimal("42.90"));

        RegraCategorizacao regra = RegraCategorizacao.builder()
                .padraoDescricao("BRASIL PARALELO")
                .tipoCorrespondencia(TipoCorrespondenciaRegra.CONTEM)
                .direcao(DirecaoMovimento.SAIDA)
                .acaoSugerida(AcaoStaging.CATEGORIZAR)
                .categoria(categoria)
                .ativa(true)
                .build();

        when(parcelaRepository.findCandidatasConciliacaoCartao(eq(TENANT_ID), eq(CARTAO_ID), any(), any()))
                .thenReturn(List.of(existente));
        when(itemRepository.existsParcelaJaConciliada(TENANT_ID, 503L)).thenReturn(false);

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(regra), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.CONCILIAR_TRANSACAO, item.getAcaoSugerida());
        assertEquals(TipoMatchStaging.PARCELA_CARTAO, item.getMatchSugeridoTipo());
        verify(regraService, never()).encontrarMelhorRegra(any(), any(), any(), any());
    }

    @Test
    @DisplayName("4. Parcela com número diferente (2/10 vs 3/10) NÃO concilia")
    void naoConciliaQuandoNumeroParcelaDiferente() {
        ItemImportado item = novoItemCartao(4L, "Mercado Livre 3/10", LocalDate.of(2026, 12, 10),
                new BigDecimal("-120.00"), 3, 10);
        Parcela existente = novaParcela(504L, 904L, "Mercado Livre", LocalDate.of(2026, 10, 10),
                2, 10, new BigDecimal("120.00"));

        when(parcelaRepository.findCandidatasConciliacaoCartao(eq(TENANT_ID), eq(CARTAO_ID), any(), any()))
                .thenReturn(List.of(existente));
        when(itemRepository.existsParcelaJaConciliada(TENANT_ID, 504L)).thenReturn(false);
        when(regraService.encontrarMelhorRegra(any(), any(), any(), any())).thenReturn(Optional.empty());

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.CATEGORIZAR, item.getAcaoSugerida());
        assertNull(item.getMatchSugeridoId());
    }

    @Test
    @DisplayName("5. Parcela com total diferente (2/10 vs 2/12) NÃO concilia")
    void naoConciliaQuandoTotalParcelasDiferente() {
        ItemImportado item = novoItemCartao(5L, "Mercado Livre 2/12", LocalDate.of(2026, 12, 10),
                new BigDecimal("-120.00"), 2, 12);
        Parcela existente = novaParcela(505L, 905L, "Mercado Livre", LocalDate.of(2026, 11, 10),
                2, 10, new BigDecimal("120.00"));

        when(parcelaRepository.findCandidatasConciliacaoCartao(eq(TENANT_ID), eq(CARTAO_ID), any(), any()))
                .thenReturn(List.of(existente));
        when(itemRepository.existsParcelaJaConciliada(TENANT_ID, 505L)).thenReturn(false);
        when(regraService.encontrarMelhorRegra(any(), any(), any(), any())).thenReturn(Optional.empty());

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.CATEGORIZAR, item.getAcaoSugerida());
        assertNull(item.getMatchSugeridoId());
    }

    @Test
    @DisplayName("6. Parcela já conciliada em outro item NÃO é sugerida novamente")
    void naoSugereParcelaJaConciliada() {
        ItemImportado item = novoItemCartao(6L, "Brasil Paralelo 3/12", LocalDate.of(2026, 11, 19),
                new BigDecimal("-42.90"), 3, 12);
        Parcela existente = novaParcela(506L, 906L, "Brasil Paralelo", LocalDate.of(2026, 9, 19),
                3, 12, new BigDecimal("42.90"));

        when(parcelaRepository.findCandidatasConciliacaoCartao(eq(TENANT_ID), eq(CARTAO_ID), any(), any()))
                .thenReturn(List.of(existente));
        when(itemRepository.existsParcelaJaConciliada(TENANT_ID, 506L)).thenReturn(true);
        when(regraService.encontrarMelhorRegra(any(), any(), any(), any())).thenReturn(Optional.empty());

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.CATEGORIZAR, item.getAcaoSugerida());
        assertNull(item.getMatchSugeridoId());
    }

    @Test
    @DisplayName("7. Parcela N/M sem descrição parecida ainda concilia se data da parcela bater (±7 dias)")
    void matchParcelaPorDataQuandoDescricaoDiferente() {
        ItemImportado item = novoItemCartao(7L, "MP*XYZ123 3/12", LocalDate.of(2026, 11, 20),
                new BigDecimal("-42.90"), 3, 12);
        Parcela existente = novaParcela(507L, 907L, "Assinatura Curso", LocalDate.of(2026, 9, 19),
                3, 12, new BigDecimal("42.90"));

        when(parcelaRepository.findCandidatasConciliacaoCartao(eq(TENANT_ID), eq(CARTAO_ID), any(), any()))
                .thenReturn(List.of(existente));
        when(itemRepository.existsParcelaJaConciliada(TENANT_ID, 507L)).thenReturn(false);

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.CONCILIAR_TRANSACAO, item.getAcaoSugerida());
        assertEquals(507L, item.getMatchSugeridoId());
    }

    @Test
    @DisplayName("8. Compra à vista (1x) com mesmo valor e data até ±5 dias concilia")
    void matchCompraAVistaDentroDeCincoDias() {
        ItemImportado item = novoItemCartao(8L, "IFD*RESTAURANTE", LocalDate.of(2026, 12, 12),
                new BigDecimal("-75.00"), null, null);
        Parcela existente = novaParcela(508L, 908L, "iFood", LocalDate.of(2026, 12, 10),
                1, 1, new BigDecimal("75.00"));

        when(parcelaRepository.findCandidatasConciliacaoCartao(eq(TENANT_ID), eq(CARTAO_ID), any(), any()))
                .thenReturn(List.of(existente));
        when(itemRepository.existsParcelaJaConciliada(TENANT_ID, 508L)).thenReturn(false);

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.CONCILIAR_TRANSACAO, item.getAcaoSugerida());
        assertEquals(TipoMatchStaging.PARCELA_CARTAO, item.getMatchSugeridoTipo());
        assertEquals(508L, item.getMatchSugeridoId());
    }

    @Test
    @DisplayName("9. Compra à vista (1x) fora da janela de ±5 dias NÃO concilia")
    void naoConciliaCompraAVistaForaDaJanela() {
        ItemImportado item = novoItemCartao(9L, "IFD*RESTAURANTE", LocalDate.of(2026, 12, 20),
                new BigDecimal("-75.00"), null, null);
        Parcela existente = novaParcela(509L, 909L, "iFood", LocalDate.of(2026, 12, 10),
                1, 1, new BigDecimal("75.00"));

        when(parcelaRepository.findCandidatasConciliacaoCartao(eq(TENANT_ID), eq(CARTAO_ID), any(), any()))
                .thenReturn(List.of(existente));
        when(itemRepository.existsParcelaJaConciliada(TENANT_ID, 509L)).thenReturn(false);
        when(regraService.encontrarMelhorRegra(any(), any(), any(), any())).thenReturn(Optional.empty());

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.CATEGORIZAR, item.getAcaoSugerida());
        assertNull(item.getMatchSugeridoId());
    }

    @Test
    @DisplayName("10. Compra à vista (1x) NÃO concilia com parcela de compra parcelada")
    void compraAVistaNaoCasaComCompraParcelada() {
        ItemImportado item = novoItemCartao(10L, "LOJA X", LocalDate.of(2026, 12, 10),
                new BigDecimal("-75.00"), null, null);
        Parcela existente = novaParcela(510L, 910L, "Loja X", LocalDate.of(2026, 12, 10),
                1, 6, new BigDecimal("75.00"));

        when(parcelaRepository.findCandidatasConciliacaoCartao(eq(TENANT_ID), eq(CARTAO_ID), any(), any()))
                .thenReturn(List.of(existente));
        when(itemRepository.existsParcelaJaConciliada(TENANT_ID, 510L)).thenReturn(false);
        when(regraService.encontrarMelhorRegra(any(), any(), any(), any())).thenReturn(Optional.empty());

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.CATEGORIZAR, item.getAcaoSugerida());
        assertNull(item.getMatchSugeridoId());
    }

    @Test
    @DisplayName("11. Estorno/crédito no cartão (valor positivo) NÃO entra na conciliação de compras")
    void estornoNaoConciliaComoCompra() {
        ItemImportado item = novoItemCartao(11L, "ESTORNO LOJA X", LocalDate.of(2026, 12, 10),
                new BigDecimal("75.00"), null, null);

        when(regraService.encontrarMelhorRegra(any(), any(), any(), any())).thenReturn(Optional.empty());

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        verify(parcelaRepository, never()).findCandidatasConciliacaoCartao(any(), any(), any(), any());
        assertEquals(AcaoStaging.CATEGORIZAR, item.getAcaoSugerida());
    }

    // ─────────────────────────────────────────────────────────────────────────
    // GRUPO 2 — CartaoCreditoService.comprarParcelasRestantes
    // ─────────────────────────────────────────────────────────────────────────

    private Map<YearMonth, FaturaCartao> stubFaturasDinamicas(Set<YearMonth> pagas) {
        Map<YearMonth, FaturaCartao> store = new LinkedHashMap<>();
        when(dateProvider.now()).thenReturn(LocalDate.of(2026, 12, 19));
        when(cartaoRepository.findById(CARTAO_ID)).thenReturn(Optional.of(cartao));
        when(categoriaRepository.findById(CATEGORIA_ID)).thenReturn(Optional.of(categoria));
        when(transacaoRepository.save(any(Transacao.class))).thenAnswer(inv -> {
            Transacao t = inv.getArgument(0);
            if (t.getId() == null) t.setId(777L);
            return t;
        });
        when(faturaRepository.findByCartaoIdAndMesReferenciaAndAnoReferencia(eq(CARTAO_ID), anyInt(), anyInt()))
                .thenAnswer(inv -> {
                    int m = inv.getArgument(1);
                    int a = inv.getArgument(2);
                    YearMonth ym = YearMonth.of(a, m);
                    if (store.containsKey(ym)) return Optional.of(store.get(ym));
                    if (pagas.contains(ym)) {
                        FaturaCartao f = FaturaCartao.builder()
                                .cartao(cartao)
                                .mesReferencia(m)
                                .anoReferencia(a)
                                .dataVencimento(ym.atDay(17))
                                .status(StatusFatura.PAGA)
                                .build();
                        f.setTenantId(TENANT_ID);
                        store.put(ym, f);
                        return Optional.of(f);
                    }
                    return Optional.empty();
                });
        when(faturaRepository.save(any(FaturaCartao.class))).thenAnswer(inv -> {
            FaturaCartao f = inv.getArgument(0);
            if (f.getId() == null) f.setId((long) (f.getAnoReferencia() * 100 + f.getMesReferencia()));
            store.put(YearMonth.of(f.getAnoReferencia(), f.getMesReferencia()), f);
            return f;
        });
        return store;
    }

    @Test
    @DisplayName("12. Compra 1/4 cria exatamente 4 parcelas (1/4..4/4) com valor total = valorParcela × 4")
    void compraParceladaDesdePrimeiraParcela() {
        Map<YearMonth, FaturaCartao> faturas = stubFaturasDinamicas(Set.of());

        FaturaCartaoResponse resp = cartaoCreditoService.comprarParcelasRestantes(
                CARTAO_ID, CATEGORIA_ID, "Geladeira", new BigDecimal("250.00"),
                4, 1, LocalDate.of(2026, 12, 5), YearMonth.of(2026, 12)
        );

        assertEquals(12, resp.mesReferencia());
        assertEquals(2026, resp.anoReferencia());
        assertEquals(4, faturas.size());

        List<Integer> nums = faturas.values().stream()
                .flatMap(f -> f.getParcelas().stream())
                .map(Parcela::getNumeroParcela)
                .toList();
        assertEquals(List.of(1, 2, 3, 4), nums);

        BigDecimal soma = faturas.values().stream()
                .flatMap(f -> f.getParcelas().stream())
                .map(Parcela::getValorParcela)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(new BigDecimal("1000.00"), soma);
    }

    @Test
    @DisplayName("13. Compra 3/12 com mesFatura=2026-12 cria apenas 10 parcelas (3/12..12/12) sem criar 1/12 ou 2/12")
    void compraParcelasRestantesApartirDaTerceira() {
        Map<YearMonth, FaturaCartao> faturas = stubFaturasDinamicas(Set.of());

        cartaoCreditoService.comprarParcelasRestantes(
                CARTAO_ID, CATEGORIA_ID, "Brasil Paralelo", new BigDecimal("42.90"),
                12, 3, LocalDate.of(2026, 11, 19), YearMonth.of(2026, 12)
        );

        List<Parcela> criadas = faturas.values().stream()
                .flatMap(f -> f.getParcelas().stream())
                .toList();
        assertEquals(10, criadas.size());
        assertEquals(3, criadas.get(0).getNumeroParcela());
        assertEquals(12, criadas.get(criadas.size() - 1).getNumeroParcela());
        assertTrue(criadas.stream().allMatch(p -> p.getTotalParcelas() == 12));
        assertTrue(criadas.stream().allMatch(p -> p.getValorParcela().compareTo(new BigDecimal("42.90")) == 0));

        assertEquals(YearMonth.of(2026, 12),
                YearMonth.of(criadas.get(0).getFatura().getAnoReferencia(), criadas.get(0).getFatura().getMesReferencia()));
        assertEquals(YearMonth.of(2027, 9),
                YearMonth.of(criadas.get(9).getFatura().getAnoReferencia(), criadas.get(9).getFatura().getMesReferencia()));

        ArgumentCaptor<Transacao> txCap = ArgumentCaptor.forClass(Transacao.class);
        verify(transacaoRepository).save(txCap.capture());
        assertEquals(new BigDecimal("429.00"), txCap.getValue().getValor());
        assertEquals(12, txCap.getValue().getNumeroParcelas());
    }

    @Test
    @DisplayName("14. Compra 3/12 SEM mesFatura calcula vencimento automaticamente pela data e fechamento")
    void compraParcelasRestantesSemMesFaturaCalculaAutomaticamente() {
        Map<YearMonth, FaturaCartao> faturas = stubFaturasDinamicas(Set.of());

        // fechamento=10, vencimento=17; compra em 19/11 passa do fechamento -> vencimento base 17/12
        FaturaCartaoResponse resp = cartaoCreditoService.comprarParcelasRestantes(
                CARTAO_ID, CATEGORIA_ID, "Curso Online", new BigDecimal("50.00"),
                12, 3, LocalDate.of(2026, 11, 19), null
        );

        assertEquals(12, resp.mesReferencia());
        assertEquals(2026, resp.anoReferencia());
        assertEquals(10, faturas.size());
    }

    @Test
    @DisplayName("15. Última parcela (12/12) cria apenas 1 parcela (12/12) com valor exato")
    void compraUltimaParcelaCriaApenasUma() {
        Map<YearMonth, FaturaCartao> faturas = stubFaturasDinamicas(Set.of());

        cartaoCreditoService.comprarParcelasRestantes(
                CARTAO_ID, CATEGORIA_ID, "Notebook", new BigDecimal("350.00"),
                12, 12, LocalDate.of(2026, 12, 5), YearMonth.of(2026, 12)
        );

        List<Parcela> criadas = faturas.values().stream()
                .flatMap(f -> f.getParcelas().stream())
                .toList();
        assertEquals(1, criadas.size());
        assertEquals(12, criadas.get(0).getNumeroParcela());
        assertEquals(12, criadas.get(0).getTotalParcelas());
        assertEquals(new BigDecimal("350.00"), criadas.get(0).getValorParcela());
    }

    @Test
    @DisplayName("16. Parcelas inválidas lançam BusinessException")
    void validaParcelasInvalidas() {
        assertThrows(BusinessException.class, () -> cartaoCreditoService.comprarParcelasRestantes(
                CARTAO_ID, CATEGORIA_ID, "X", BigDecimal.TEN, 10, 11, LocalDate.now(), null));
        assertThrows(BusinessException.class, () -> cartaoCreditoService.comprarParcelasRestantes(
                CARTAO_ID, CATEGORIA_ID, "X", BigDecimal.TEN, 10, 0, LocalDate.now(), null));
        assertThrows(BusinessException.class, () -> cartaoCreditoService.comprarParcelasRestantes(
                CARTAO_ID, CATEGORIA_ID, "X", BigDecimal.TEN, 0, 1, LocalDate.now(), null));
    }

    @Test
    @DisplayName("17. Se fatura base já está PAGA, desloca todas as parcelas sem colidir em uma mesma fatura")
    void deslocaCronogramaQuandoFaturaBaseEstaPaga() {
        Map<YearMonth, FaturaCartao> faturas = stubFaturasDinamicas(Set.of(YearMonth.of(2026, 12)));

        cartaoCreditoService.comprarParcelasRestantes(
                CARTAO_ID, CATEGORIA_ID, "Monitor", new BigDecimal("200.00"),
                4, 2, LocalDate.of(2026, 12, 5), YearMonth.of(2026, 12)
        );

        List<YearMonth> mesesParcelas = faturas.values().stream()
                .flatMap(f -> f.getParcelas().stream())
                .map(p -> YearMonth.of(p.getFatura().getAnoReferencia(), p.getFatura().getMesReferencia()))
                .toList();

        assertEquals(List.of(
                YearMonth.of(2027, 1),
                YearMonth.of(2027, 2),
                YearMonth.of(2027, 3)
        ), mesesParcelas);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // GRUPO 3 — CaixaEntradaService.aprovar (roteamento completo)
    // ─────────────────────────────────────────────────────────────────────────

    private void stubAprovacaoCartao(ItemImportado item) {
        when(itemRepository.findDetailedByIdAndTenantId(item.getId(), TENANT_ID)).thenReturn(Optional.of(item));
        when(categoriaRepository.findById(CATEGORIA_ID)).thenReturn(Optional.of(categoria));
        when(itemRepository.save(any(ItemImportado.class))).thenAnswer(inv -> inv.getArgument(0));
        when(transacaoRepository.findUltimaTransacaoCadastrada(eq(TENANT_ID), eq(100L), eq(TipoTransacao.DESPESA), any()))
                .thenReturn(List.of());
    }

    @Test
    @DisplayName("18. Aprovar item 3/12 no modo padrão chama comprarParcelasRestantes com mesFatura")
    void aprovarParcelaNoModoPadrao() {
        ItemImportado item = novoItemCartao(201L, "Brasil Paralelo 3/12", LocalDate.of(2026, 11, 19),
                new BigDecimal("-42.90"), 3, 12);
        stubAprovacaoCartao(item);
        when(cartaoCreditoServiceMock.comprarParcelasRestantes(
                eq(CARTAO_ID), eq(CATEGORIA_ID), eq("Brasil Paralelo 3/12"),
                eq(new BigDecimal("42.90")), eq(12), eq(3), eq(LocalDate.of(2026, 11, 19)),
                eq(YearMonth.of(2026, 12))))
                .thenReturn(faturaResponseStub(1L, 12, 2026));

        AprovarItemImportadoRequest req = new AprovarItemImportadoRequest(
                AcaoStaging.CATEGORIZAR, CATEGORIA_ID, null, null,
                null, null, null, null, false, null, "PARCELADA", "2026-12", null, null
        );

        ItemImportadoResponse resp = caixaEntradaService.aprovar(201L, req);

        assertEquals(StatusItemImportado.APROVADO, resp.status());
        verify(cartaoCreditoServiceMock).comprarParcelasRestantes(
                CARTAO_ID, CATEGORIA_ID, "Brasil Paralelo 3/12",
                new BigDecimal("42.90"), 12, 3, LocalDate.of(2026, 11, 19), YearMonth.of(2026, 12));
        verify(cartaoCreditoServiceMock, never()).comprar(any());
    }

    @Test
    @DisplayName("19. Aprovar item 3/12 com modoParcelamento=UNICA chama comprar com parcelas=1")
    void aprovarParcelaNoModoUnica() {
        ItemImportado item = novoItemCartao(202L, "Brasil Paralelo 3/12", LocalDate.of(2026, 11, 19),
                new BigDecimal("-42.90"), 3, 12);
        stubAprovacaoCartao(item);
        when(cartaoCreditoServiceMock.comprar(any(CompraCartaoRequest.class)))
                .thenReturn(faturaResponseStub(1L, 12, 2026));

        AprovarItemImportadoRequest req = new AprovarItemImportadoRequest(
                AcaoStaging.CATEGORIZAR, CATEGORIA_ID, null, null,
                null, null, null, null, false, null, "UNICA", null, null, null
        );

        caixaEntradaService.aprovar(202L, req);

        ArgumentCaptor<CompraCartaoRequest> cap = ArgumentCaptor.forClass(CompraCartaoRequest.class);
        verify(cartaoCreditoServiceMock).comprar(cap.capture());
        assertEquals(1, cap.getValue().parcelas());
        assertEquals(new BigDecimal("42.90"), cap.getValue().valor());
        verify(cartaoCreditoServiceMock, never()).comprarParcelasRestantes(
                any(), any(), any(), any(), anyInt(), anyInt(), any(), any());
    }

    @Test
    @DisplayName("20. Aprovar item N/M com parcelas explícito > 1 usa comprar com o número informado")
    void aprovarComNumeroParcelasExplicito() {
        ItemImportado item = novoItemCartao(203L, "Loja X 1/6", LocalDate.of(2026, 12, 5),
                new BigDecimal("-600.00"), 1, 6);
        stubAprovacaoCartao(item);
        when(cartaoCreditoServiceMock.comprar(any(CompraCartaoRequest.class)))
                .thenReturn(faturaResponseStub(1L, 12, 2026));

        AprovarItemImportadoRequest req = new AprovarItemImportadoRequest(
                AcaoStaging.CATEGORIZAR, CATEGORIA_ID, null, null,
                null, null, null, 6, false, null, null, null, null, null
        );

        caixaEntradaService.aprovar(203L, req);

        ArgumentCaptor<CompraCartaoRequest> cap = ArgumentCaptor.forClass(CompraCartaoRequest.class);
        verify(cartaoCreditoServiceMock).comprar(cap.capture());
        assertEquals(6, cap.getValue().parcelas());
        assertEquals(new BigDecimal("600.00"), cap.getValue().valor());
    }

    @Test
    @DisplayName("21. Aprovar item N/M com mesFatura inválido lança BusinessException")
    void aprovarComMesFaturaInvalido() {
        ItemImportado item = novoItemCartao(204L, "Brasil Paralelo 3/12", LocalDate.of(2026, 11, 19),
                new BigDecimal("-42.90"), 3, 12);
        when(itemRepository.findDetailedByIdAndTenantId(204L, TENANT_ID)).thenReturn(Optional.of(item));
        when(categoriaRepository.findById(CATEGORIA_ID)).thenReturn(Optional.of(categoria));

        AprovarItemImportadoRequest req = new AprovarItemImportadoRequest(
                AcaoStaging.CATEGORIZAR, CATEGORIA_ID, null, null,
                null, null, null, null, false, null, "PARCELADA", "2026/12", null, null
        );

        assertThrows(BusinessException.class, () -> caixaEntradaService.aprovar(204L, req));
        verify(cartaoCreditoServiceMock, never()).comprarParcelasRestantes(
                any(), any(), any(), any(), anyInt(), anyInt(), any(), any());
    }

    @Test
    @DisplayName("22. Aprovar item de cartão com CONCILIAR_TRANSACAO vincula Parcela existente sem duplicar")
    void aprovarConciliacaoParcelaCartao() {
        ItemImportado item = novoItemCartao(205L, "Brasil Paralelo 3/12", LocalDate.of(2026, 11, 19),
                new BigDecimal("-42.90"), 3, 12);
        Parcela existente = novaParcela(555L, 955L, "Brasil Paralelo", LocalDate.of(2026, 9, 19),
                3, 12, new BigDecimal("42.90"));

        when(itemRepository.findDetailedByIdAndTenantId(205L, TENANT_ID)).thenReturn(Optional.of(item));
        when(parcelaRepository.findById(555L)).thenReturn(Optional.of(existente));
        when(itemRepository.save(any(ItemImportado.class))).thenAnswer(inv -> inv.getArgument(0));

        AprovarItemImportadoRequest req = new AprovarItemImportadoRequest(
                AcaoStaging.CONCILIAR_TRANSACAO, null, null, 555L,
                null, null, null, null, false, null, null, null, null, null
        );

        ItemImportadoResponse resp = caixaEntradaService.aprovar(205L, req);

        assertEquals(StatusItemImportado.CONCILIADO, resp.status());
        assertEquals(555L, resp.parcelaId());
        assertEquals(955L, resp.transacaoId());
        verify(cartaoCreditoServiceMock, never()).comprar(any());
        verify(cartaoCreditoServiceMock, never()).comprarParcelasRestantes(
                any(), any(), any(), any(), anyInt(), anyInt(), any(), any());
        verify(transacaoService, never()).pagar(any(), any(), any(), any());
    }

    @Test
    @DisplayName("23. Aprovar compra à vista (1x) no cartão chama comprar com parcelas=1")
    void aprovarCompraAVistaNoCartao() {
        ItemImportado item = novoItemCartao(206L, "IFD*SUSHI", LocalDate.of(2026, 12, 10),
                new BigDecimal("-89.90"), null, null);
        stubAprovacaoCartao(item);
        when(cartaoCreditoServiceMock.comprar(any(CompraCartaoRequest.class)))
                .thenReturn(faturaResponseStub(1L, 12, 2026));

        AprovarItemImportadoRequest req = new AprovarItemImportadoRequest(
                AcaoStaging.CATEGORIZAR, CATEGORIA_ID, null, null,
                null, null, null, null, false, null, null, null, null, null
        );

        caixaEntradaService.aprovar(206L, req);

        ArgumentCaptor<CompraCartaoRequest> cap = ArgumentCaptor.forClass(CompraCartaoRequest.class);
        verify(cartaoCreditoServiceMock).comprar(cap.capture());
        assertEquals(1, cap.getValue().parcelas());
        assertEquals(new BigDecimal("89.90"), cap.getValue().valor());
    }

    // ─────────────────────────────────────────────────────────────────────────
    // GRUPO 4 — Parsers CSV/OFX (sinal automático de faturas + detecção N/M)
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("24. CSV de fatura em português com compras positivas e estorno negativo inverte sinal automaticamente")
    void csvFaturaBrasileiraInverteSinalEDetectaParcela() {
        CsvImportParser parser = new CsvImportParser();
        String csv = """
                Data;Descrição;Valor
                19/11/2026;Brasil Paral*Brasilpar 3/12;42,90
                18/11/2026;Ifd*Restaurante;73,42
                17/11/2026;Pagamento recebido;-116,32
                """;

        List<ImportedRawTransaction> rows = parser.parse(csv, true);
        assertEquals(3, rows.size());

        assertEquals(new BigDecimal("-42.90"), rows.get(0).valor());
        assertEquals(3, rows.get(0).parcelaAtual());
        assertEquals(12, rows.get(0).totalParcelas());
        assertEquals(TipoMovimentoImportado.CARTAO, rows.get(0).tipoMovimento());

        assertEquals(new BigDecimal("-73.42"), rows.get(1).valor());
        assertNull(rows.get(1).totalParcelas());

        assertEquals(new BigDecimal("116.32"), rows.get(2).valor());
    }

    @Test
    @DisplayName("25. OFX de fatura com maioria positiva inverte sinal automaticamente e detecta N/M")
    void ofxFaturaPositivaInverteSinalEDetectaParcela() {
        OfxImportParser parser = new OfxImportParser();
        String ofx = """
                <OFX>
                <BANKTRANLIST>
                <STMTTRN>
                <TRNTYPE>DEBIT
                <DTPOSTED>20261119
                <TRNAMT>42.90
                <FITID>FIT-1
                <MEMO>Brasil Paralelo 03/12
                </STMTTRN>
                <STMTTRN>
                <TRNTYPE>DEBIT
                <DTPOSTED>20261118
                <TRNAMT>100.00
                <FITID>FIT-2
                <MEMO>Mercado X
                </STMTTRN>
                <STMTTRN>
                <TRNTYPE>CREDIT
                <DTPOSTED>20261117
                <TRNAMT>-20.00
                <FITID>FIT-3
                <MEMO>Estorno Loja
                </STMTTRN>
                </BANKTRANLIST>
                </OFX>
                """;

        List<ImportedRawTransaction> rows = parser.parse(ofx, true);
        assertEquals(3, rows.size());
        assertEquals(new BigDecimal("-42.90"), rows.get(0).valor());
        assertEquals(3, rows.get(0).parcelaAtual());
        assertEquals(12, rows.get(0).totalParcelas());
        assertEquals(new BigDecimal("-100.00"), rows.get(1).valor());
        assertEquals(new BigDecimal("20.00"), rows.get(2).valor());
        assertEquals("BRASIL PARALELO", StagingNormalizer.extrairPadraoRegra("Brasil Paralelo 03/12"));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // GRUPO 5 — Estorno / Reembolso no Cartão & "Pagamento recebido"
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("26. 'Pagamento recebido' na fatura do cartão sugere IGNORAR (já controlado em Contas a Pagar)")
    void pagamentoRecebidoNaFaturaDoCartaoSugereIgnorar() {
        ItemImportado item = novoItemCartao(26L, "Pagamento recebido", LocalDate.of(2026, 12, 15),
                new BigDecimal("1500.00"), null, null);

        matchEngine.enriquecerComSugestoes(item, TENANT_ID, List.of(), List.of(), List.of(), List.of());

        assertEquals(AcaoStaging.IGNORAR, item.getAcaoSugerida());
        assertEquals(OrigemSugestaoStaging.MATCH_SISTEMA, item.getOrigemSugestao());
        assertTrue(item.getJustificativaSugestao().contains("Contas a Pagar"));
    }

    @Test
    @DisplayName("27. registrarEstorno cria Parcela negativa, Lancamento CREDITO e reduz o total da fatura")
    void registrarEstornoReduzTotalDaFatura() {
        Map<YearMonth, FaturaCartao> faturas = stubFaturasDinamicas(Set.of());
        // Pré-popula fatura 12/2026 com uma compra de R$ 200,00
        FaturaCartao faturaDez = FaturaCartao.builder()
                .cartao(cartao)
                .mesReferencia(12)
                .anoReferencia(2026)
                .dataVencimento(LocalDate.of(2026, 12, 17))
                .status(StatusFatura.ABERTA)
                .build();
        faturaDez.setId(202612L);
        faturaDez.setTenantId(TENANT_ID);
        Transacao txCompra = Transacao.builder()
                .descricao("Compra Original").valor(new BigDecimal("200.00"))
                .data(LocalDate.of(2026, 12, 1)).tipo(TipoTransacao.DESPESA)
                .status(StatusTransacao.PENDENTE).categoria(categoria).numeroParcelas(1).build();
        txCompra.setId(999L);
        txCompra.setTenantId(TENANT_ID);
        faturaDez.adicionarParcela(Parcela.builder()
                .transacao(txCompra)
                .numeroParcela(1).totalParcelas(1)
                .valorParcela(new BigDecimal("200.00"))
                .dataVencimento(LocalDate.of(2026, 12, 17)).paga(false).build());
        faturas.put(YearMonth.of(2026, 12), faturaDez);

        FaturaCartaoResponse resp = cartaoCreditoService.registrarEstorno(
                CARTAO_ID, CATEGORIA_ID, "Reembolso Loja Online", new BigDecimal("35.00"),
                LocalDate.of(2026, 12, 14), YearMonth.of(2026, 12)
        );

        assertEquals(new BigDecimal("165.00"), resp.valorTotal());
        assertEquals(2, faturaDez.getParcelas().size());
        assertEquals(new BigDecimal("-35.00"), faturaDez.getParcelas().get(1).getValorParcela());

        ArgumentCaptor<Transacao> txCap = ArgumentCaptor.forClass(Transacao.class);
        verify(transacaoRepository).save(txCap.capture());
        assertEquals(new BigDecimal("-35.00"), txCap.getValue().getValor());
        assertEquals(TipoTransacao.DESPESA, txCap.getValue().getTipo());
        assertEquals(DirecaoLancamento.CREDITO, txCap.getValue().getLancamentos().get(0).getDirecao());
        assertEquals(new BigDecimal("35.00"), txCap.getValue().getLancamentos().get(0).getValor());
    }

    @Test
    @DisplayName("28. registrarEstorno com valor zero ou negativo lança BusinessException")
    void registrarEstornoValorInvalido() {
        assertThrows(BusinessException.class, () -> cartaoCreditoService.registrarEstorno(
                CARTAO_ID, CATEGORIA_ID, "Estorno", BigDecimal.ZERO, LocalDate.now(), null));
        assertThrows(BusinessException.class, () -> cartaoCreditoService.registrarEstorno(
                CARTAO_ID, CATEGORIA_ID, "Estorno", new BigDecimal("-10.00"), LocalDate.now(), null));
    }

    @Test
    @DisplayName("29. Aprovar item positivo no cartão chama registrarEstorno e nunca comprar")
    void aprovarEstornoNoCartaoChamaRegistrarEstorno() {
        ItemImportado item = novoItemCartao(207L, "Reembolso Loja Online", LocalDate.of(2026, 12, 14),
                new BigDecimal("35.00"), null, null);
        stubAprovacaoCartao(item);
        when(cartaoCreditoServiceMock.registrarEstorno(
                eq(CARTAO_ID), eq(CATEGORIA_ID), eq("Reembolso Loja Online"),
                eq(new BigDecimal("35.00")), eq(LocalDate.of(2026, 12, 14)), isNull()))
                .thenReturn(faturaResponseStub(1L, 12, 2026));

        AprovarItemImportadoRequest req = new AprovarItemImportadoRequest(
                AcaoStaging.CATEGORIZAR, CATEGORIA_ID, null, null,
                null, null, null, null, false, null, null, null, null, null
        );

        ItemImportadoResponse resp = caixaEntradaService.aprovar(207L, req);

        assertEquals(StatusItemImportado.APROVADO, resp.status());
        verify(cartaoCreditoServiceMock).registrarEstorno(
                CARTAO_ID, CATEGORIA_ID, "Reembolso Loja Online",
                new BigDecimal("35.00"), LocalDate.of(2026, 12, 14), null);
        verify(cartaoCreditoServiceMock, never()).comprar(any());
        verify(cartaoCreditoServiceMock, never()).comprarParcelasRestantes(
                any(), any(), any(), any(), anyInt(), anyInt(), any(), any());
    }

    @Test
    @DisplayName("30. Item de cartão sem parcelas aprovado manualmente com valorInformadoEhParcela=true e descricaoFinal customizada")
    void aprovarItemManualParceladoEPreservaDescricaoOriginal() {
        ItemImportado item = novoItemCartao(208L, "MERCADO PAGO *LOJA", LocalDate.of(2027, 1, 1),
                new BigDecimal("-118.48"), null, null);
        stubAprovacaoCartao(item);
        when(cartaoCreditoServiceMock.comprarParcelasRestantes(
                eq(CARTAO_ID), eq(CATEGORIA_ID), eq("Monitor escritório"),
                eq(new BigDecimal("118.48")), eq(4), eq(1), eq(LocalDate.of(2027, 1, 1)), isNull()))
                .thenReturn(faturaResponseStub(1L, 1, 2027));

        AprovarItemImportadoRequest req = new AprovarItemImportadoRequest(
                AcaoStaging.CATEGORIZAR, CATEGORIA_ID, null, null,
                "Monitor escritório", null, null, 4, false, null, "PARCELADA", null, 1, true
        );

        ItemImportadoResponse resp = caixaEntradaService.aprovar(208L, req);

        assertEquals(StatusItemImportado.APROVADO, resp.status());
        assertEquals("MERCADO PAGO *LOJA", resp.descricaoOriginal());
        assertEquals("Monitor escritório", resp.descricaoFinal());
        assertEquals(1, resp.parcelaAtual());
        assertEquals(4, resp.totalParcelas());
        assertEquals(new BigDecimal("473.92"), resp.valorTotalCompra());
        verify(cartaoCreditoServiceMock).comprarParcelasRestantes(
                CARTAO_ID, CATEGORIA_ID, "Monitor escritório",
                new BigDecimal("118.48"), 4, 1, LocalDate.of(2027, 1, 1), null);
        verify(cartaoCreditoServiceMock, never()).comprar(any());
    }

    @Test
    @DisplayName("31. Sync Pluggy com parcelas enriquece item PENDENTE já importado via CSV sem duplicar")
    void syncPluggyEnriqueceItemCsvSemDuplicar() {
        ItemImportado existenteCsv = novoItemCartao(301L, "MERCADO PAGO LOJA", LocalDate.of(2027, 1, 1),
                new BigDecimal("-118.48"), null, null);
        existenteCsv.setProvedor(ProvedorConexao.CSV);
        existenteCsv.setStatus(StatusItemImportado.PENDENTE);

        String hash = com.gestao.financeiro.integration.parser.StagingNormalizer.calcularHashConteudo(
                "CARTAO:" + CARTAO_ID, LocalDate.of(2027, 1, 1), new BigDecimal("-118.48"), "MERCADO PAGO LOJA", 1);

        when(itemRepository.existsByTenantIdAndProvedorAndIdExternoIgnoreSoftDelete(
                eq(TENANT_ID), eq("PLUGGY"), eq("PLUGGY:tx-mp-1"))).thenReturn(false);
        when(itemRepository.existsByTenantIdAndHashConteudoIgnoreSoftDelete(eq(TENANT_ID), eq(hash))).thenReturn(true);
        when(itemRepository.findFirstByTenantIdAndHashConteudoAndStatusAndDeletedAtIsNull(
                eq(TENANT_ID), eq(hash), eq(StatusItemImportado.PENDENTE)))
                .thenReturn(Optional.of(existenteCsv));
        when(itemRepository.save(any(ItemImportado.class))).thenAnswer(inv -> inv.getArgument(0));

        var rawPluggy = new com.gestao.financeiro.integration.parser.ImportedRawTransaction(
                "PLUGGY:tx-mp-1",
                LocalDate.of(2027, 1, 1),
                "MERCADO PAGO LOJA",
                new BigDecimal("-118.48"),
                TipoMovimentoImportado.CARTAO,
                1,
                4,
                "{\"fonte\":\"PLUGGY\",\"totalAmount\":473.92}"
        );

        var res = caixaEntradaService.ingerirTransacoesBrutas(
                TENANT_ID, ProvedorConexao.PLUGGY, "CARTAO:" + CARTAO_ID,
                null, cartao, null, null, null, List.of(rawPluggy)
        );

        assertEquals(0, res.itensNovos(), "Não deve duplicar item já importado via CSV");
        assertEquals(1, res.itensDuplicados());
        assertEquals(1, existenteCsv.getParcelaAtual());
        assertEquals(4, existenteCsv.getTotalParcelas());
        assertTrue(existenteCsv.getPayloadResumo().contains("\"totalAmount\":473.92"));
        verify(itemRepository).save(existenteCsv);
    }
}
