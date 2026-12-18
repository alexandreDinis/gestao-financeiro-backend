package com.gestao.financeiro.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gestao.financeiro.dto.response.InvestimentoResumoResponse;
import com.gestao.financeiro.dto.response.OrcamentoResumoResponse;
import com.gestao.financeiro.entity.enums.TipoAnaliseIa;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * Monta o contexto JSON estritamente agregado e sanitizado enviado à IA Plugável e à Ponte do Sete.
 * NUNCA inclui nome do usuário, e-mail, CPF, número de conta, extrato cru ou nomes de estabelecimentos.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ContextoIaBuilder {

    private final OrcamentoService orcamentoService;
    private final InvestimentoCarteiraService investimentoService;
    private final ObjectMapper objectMapper;

    public Map<String, Object> montarAgregado(TipoAnaliseIa tipo, String referenciaPeriodo) {
        YearMonth ym = parseReferencia(referenciaPeriodo);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tipo_analise", tipo.name());
        payload.put("periodo_referencia", ym.toString());
        payload.put("politica_privacidade", "SOMENTE_AGREGADOS_SEM_EXTRATO_CRU");

        if (tipo == TipoAnaliseIa.GASTOS || tipo == TipoAnaliseIa.ORCAMENTO_FIXOS || tipo == TipoAnaliseIa.LIVRE) {
            List<OrcamentoResumoResponse> orcamentos = orcamentoService.resumo(ym.getMonthValue(), ym.getYear());
            BigDecimal totalLimite = BigDecimal.ZERO;
            BigDecimal totalFixo = BigDecimal.ZERO;
            BigDecimal totalVariavel = BigDecimal.ZERO;
            List<Map<String, Object>> categorias = new ArrayList<>();

            for (OrcamentoResumoResponse o : orcamentos) {
                BigDecimal lim = o.limite() != null ? o.limite() : BigDecimal.ZERO;
                BigDecimal fixo = o.gastoFixo() != null ? o.gastoFixo() : BigDecimal.ZERO;
                BigDecimal var = o.gastoVariavel() != null ? o.gastoVariavel() : BigDecimal.ZERO;
                totalLimite = totalLimite.add(lim);
                totalFixo = totalFixo.add(fixo);
                totalVariavel = totalVariavel.add(var);

                Map<String, Object> catMap = new LinkedHashMap<>();
                catMap.put("categoria", o.categoriaNome());
                catMap.put("limite", lim);
                catMap.put("gasto_fixo_camada1", fixo);
                catMap.put("gasto_variavel_camada2", var);
                catMap.put("total_gasto", o.gasto());
                catMap.put("percentual_usado", o.percentual());
                categorias.add(catMap);
            }

            Map<String, Object> blocoOrcamento = new LinkedHashMap<>();
            blocoOrcamento.put("total_orcado", totalLimite);
            blocoOrcamento.put("total_fixo_camada1", totalFixo);
            blocoOrcamento.put("total_variavel_camada2", totalVariavel);
            blocoOrcamento.put("categorias", categorias);
            payload.put("orcamento_2_camadas", blocoOrcamento);
        }

        if (tipo == TipoAnaliseIa.PATRIMONIO || tipo == TipoAnaliseIa.METAS || tipo == TipoAnaliseIa.LIVRE) {
            InvestimentoResumoResponse inv = investimentoService.resumo();
            Map<String, Object> blocoInv = new LinkedHashMap<>();
            blocoInv.put("patrimonio_consolidado", inv.patrimonioConsolidado());
            blocoInv.put("custo_total_ativos", inv.custoTotalAtivos());
            blocoInv.put("resultado_valor", inv.resultadoTotalValor());
            blocoInv.put("resultado_percentual", inv.resultadoTotalPercentual());
            blocoInv.put("proventos_12_meses", inv.proventos12Meses());
            blocoInv.put("media_mensal_proventos", inv.mediaMensalProventos());
            blocoInv.put("alocacao_por_classe", inv.alocacaoPorClasse());
            blocoInv.put("metas", inv.metas());
            payload.put("patrimonio_e_metas", blocoInv);
        }

        return payload;
    }

    public String montarAgregadoJson(TipoAnaliseIa tipo, String referenciaPeriodo) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(montarAgregado(tipo, referenciaPeriodo));
        } catch (Exception e) {
            return "{}";
        }
    }

    private YearMonth parseReferencia(String ref) {
        if (ref != null && !ref.isBlank()) {
            try {
                return YearMonth.parse(ref.trim());
            } catch (Exception ignored) {}
        }
        return YearMonth.from(LocalDate.now());
    }
}
