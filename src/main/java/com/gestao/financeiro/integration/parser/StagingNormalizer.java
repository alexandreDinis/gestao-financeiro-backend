package com.gestao.financeiro.integration.parser;

import com.gestao.financeiro.entity.enums.TipoMovimentoImportado;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Utilitário determinístico para normalização de descrições, cálculo de hash anti-duplicidade
 * e detecção de metadados de parcelamento e tipo de movimento.
 */
public final class StagingNormalizer {

    private static final Pattern DIACRITICS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern NON_ALNUM = Pattern.compile("[^A-Z0-9\\s/]");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern INSTALLMENT_PATTERN = Pattern.compile("(?:PARC\\.?\\s*|\\b)(\\d{1,2})\\s*/\\s*(\\d{1,2})\\b");

    private StagingNormalizer() {}

    public static String normalizarDescricao(String texto) {
        if (texto == null) return "";
        String decomposed = Normalizer.normalize(texto.trim(), Normalizer.Form.NFD);
        String withoutAccents = DIACRITICS.matcher(decomposed).replaceAll("");
        String upper = withoutAccents.toUpperCase(Locale.ROOT);
        String cleaned = NON_ALNUM.matcher(upper).replaceAll(" ");
        return MULTI_SPACE.matcher(cleaned).replaceAll(" ").trim();
    }

    /**
     * Gera padrão limpo para aprendizado de regra (remove números de parcela e códigos longos no final).
     */
    public static String extrairPadraoRegra(String descricao) {
        String norm = normalizarDescricao(descricao);
        norm = INSTALLMENT_PATTERN.matcher(norm).replaceAll("").trim();
        norm = norm.replaceAll("\\b\\d{4,}\\b", "").trim();
        norm = MULTI_SPACE.matcher(norm).replaceAll(" ").trim();
        if (norm.length() > 80) {
            norm = norm.substring(0, 80).trim();
        }
        return norm.isBlank() ? normalizarDescricao(descricao) : norm;
    }

    public static String calcularHashConteudo(String alvoId, LocalDate data, BigDecimal valor, String descricaoOriginal, int ocorrenciaNoDia) {
        String normDesc = normalizarDescricao(descricaoOriginal);
        BigDecimal scaled = valor.setScale(2, RoundingMode.HALF_UP);
        String base = alvoId + "|" + data + "|" + scaled.toPlainString() + "|" + normDesc + "|" + ocorrenciaNoDia;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(base.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponível", e);
        }
    }

    public static int[] detectarParcela(String descricao) {
        if (descricao == null) return null;
        Matcher m = INSTALLMENT_PATTERN.matcher(normalizarDescricao(descricao));
        while (m.find()) {
            int atual = Integer.parseInt(m.group(1));
            int total = Integer.parseInt(m.group(2));
            if (atual >= 1 && total >= 2 && atual <= total && total <= 48) {
                return new int[]{atual, total};
            }
        }
        return null;
    }

    public static TipoMovimentoImportado inferirTipoMovimento(String descricao, BigDecimal valor, boolean isCartao) {
        if (isCartao) return TipoMovimentoImportado.CARTAO;
        String norm = normalizarDescricao(descricao);
        if (norm.contains("PIX")) return TipoMovimentoImportado.PIX;
        if (norm.contains("BOLETO") || norm.contains("PAGAMENTO TITULO") || norm.contains("CONVENIO")) {
            return TipoMovimentoImportado.BOLETO;
        }
        if (norm.contains("TED") || norm.contains("DOC") || norm.contains("TRANSF")) {
            return TipoMovimentoImportado.TRANSFERENCIA;
        }
        return valor != null && valor.compareTo(BigDecimal.ZERO) >= 0
                ? TipoMovimentoImportado.CREDITO
                : TipoMovimentoImportado.DEBITO;
    }
}
