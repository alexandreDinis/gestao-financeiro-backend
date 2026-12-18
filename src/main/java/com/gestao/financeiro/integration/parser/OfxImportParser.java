package com.gestao.financeiro.integration.parser;

import com.gestao.financeiro.entity.enums.TipoMovimentoImportado;
import com.gestao.financeiro.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser robusto para extratos OFX 1.x (SGML) e OFX 2.x (XML) emitidos por bancos brasileiros
 * (Nubank, Itaú, Inter, Bradesco, BB, Santander, Mercado Pago, etc.).
 */
@Component
public class OfxImportParser {

    private static final Pattern STMTTRN_BLOCK = Pattern.compile("<STMTTRN>(.*?)</STMTTRN>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern STMTTRN_SGML_SPLIT = Pattern.compile("<STMTTRN>", Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter OFX_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    public List<ImportedRawTransaction> parse(String content, boolean isCartao) {
        if (content == null || content.isBlank()) {
            throw new BusinessException("Arquivo OFX vazio.");
        }

        List<String> blocks = new ArrayList<>();
        Matcher matcher = STMTTRN_BLOCK.matcher(content);
        while (matcher.find()) {
            blocks.add(matcher.group(1));
        }

        // Fallback para OFX 1.x SGML sem tag de fechamento </STMTTRN>
        if (blocks.isEmpty()) {
            String[] parts = STMTTRN_SGML_SPLIT.split(content);
            for (int i = 1; i < parts.length; i++) {
                String block = parts[i];
                int endIdx = block.toUpperCase().indexOf("</BANKTRANLIST>");
                if (endIdx > 0) block = block.substring(0, endIdx);
                blocks.add(block);
            }
        }

        if (blocks.isEmpty()) {
            throw new BusinessException("Nenhuma transação (<STMTTRN>) encontrada no arquivo OFX.");
        }

        List<ImportedRawTransaction> result = new ArrayList<>();
        int idx = 0;
        for (String block : blocks) {
            idx++;
            String fitId = extractTag(block, "FITID");
            String dtPosted = extractTag(block, "DTPOSTED");
            String trnAmt = extractTag(block, "TRNAMT");
            String name = extractTag(block, "NAME");
            String memo = extractTag(block, "MEMO");
            String trnType = extractTag(block, "TRNTYPE");

            if (dtPosted == null || trnAmt == null) {
                continue;
            }

            LocalDate data = parseOfxDate(dtPosted);
            BigDecimal valor = parseAmount(trnAmt);
            if (isCartao && valor.compareTo(BigDecimal.ZERO) > 0 && isLikelyPurchaseInPositiveCardStatement(memo, name)) {
                // Mantém sinal como veio no OFX (maioria dos cartões já usa negativo para compras)
            }

            String descricao = buildDescription(name, memo);
            if (descricao.isBlank()) {
                descricao = "Lançamento OFX #" + idx;
            }

            int[] parcela = StagingNormalizer.detectarParcela(descricao);
            TipoMovimentoImportado tipoMov = StagingNormalizer.inferirTipoMovimento(descricao, valor, isCartao);
            if (tipoMov == TipoMovimentoImportado.OUTRO && trnType != null) {
                tipoMov = switch (trnType.toUpperCase()) {
                    case "CREDIT", "DEP" -> TipoMovimentoImportado.CREDITO;
                    case "DEBIT", "PAYMENT" -> TipoMovimentoImportado.DEBITO;
                    case "XFER" -> TipoMovimentoImportado.TRANSFERENCIA;
                    default -> TipoMovimentoImportado.OUTRO;
                };
            }

            String idExterno = (fitId != null && !fitId.isBlank()) ? "OFX:" + fitId.trim() : null;
            String resumo = "{\"fonte\":\"OFX\",\"trnType\":\"" + safeJson(trnType) + "\"}";

            result.add(new ImportedRawTransaction(
                    idExterno,
                    data,
                    descricao,
                    valor,
                    tipoMov,
                    parcela != null ? parcela[0] : null,
                    parcela != null ? parcela[1] : null,
                    resumo
            ));
        }

        if (isCartao && !result.isEmpty()) {
            long positivos = result.stream().filter(r -> r.valor().compareTo(BigDecimal.ZERO) > 0).count();
            long negativos = result.stream().filter(r -> r.valor().compareTo(BigDecimal.ZERO) < 0).count();
            if (positivos > negativos) {
                result = result.stream()
                        .map(r -> new ImportedRawTransaction(
                                r.idExterno(),
                                r.data(),
                                r.descricao(),
                                r.valor().negate(),
                                r.tipoMovimento(),
                                r.parcelaAtual(),
                                r.totalParcelas(),
                                r.payloadResumoJson()
                        ))
                        .toList();
            }
        }

        return result;
    }

    private String extractTag(String block, String tag) {
        Pattern p = Pattern.compile("<" + tag + ">\\s*([^<\\r\\n]+)", Pattern.CASE_INSENSITIVE);
        Matcher m = p.matcher(block);
        if (m.find()) {
            return m.group(1).trim();
        }
        return null;
    }

    private LocalDate parseOfxDate(String raw) {
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.length() < 8) {
            throw new BusinessException("Data OFX inválida: " + raw);
        }
        return LocalDate.parse(digits.substring(0, 8), OFX_DATE);
    }

    private BigDecimal parseAmount(String raw) {
        String clean = raw.trim().replace("R$", "").replace(" ", "");
        if (clean.contains(",") && !clean.contains(".")) {
            clean = clean.replace(",", ".");
        } else if (clean.contains(",") && clean.contains(".")) {
            clean = clean.replace(".", "").replace(",", ".");
        }
        return new BigDecimal(clean);
    }

    private String buildDescription(String name, String memo) {
        boolean hasName = name != null && !name.isBlank();
        boolean hasMemo = memo != null && !memo.isBlank();
        if (hasName && hasMemo) {
            if (memo.toLowerCase().contains(name.toLowerCase())) return memo.trim();
            if (name.toLowerCase().contains(memo.toLowerCase())) return name.trim();
            return (name.trim() + " - " + memo.trim());
        }
        return hasMemo ? memo.trim() : (hasName ? name.trim() : "");
    }

    private boolean isLikelyPurchaseInPositiveCardStatement(String memo, String name) {
        return false;
    }

    private String safeJson(String value) {
        return value == null ? "" : value.replace("\"", "'");
    }
}
