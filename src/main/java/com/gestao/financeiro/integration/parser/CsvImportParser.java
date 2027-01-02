package com.gestao.financeiro.integration.parser;

import com.gestao.financeiro.entity.enums.TipoMovimentoImportado;
import com.gestao.financeiro.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parser flexível para extratos CSV de bancos e cartões brasileiros
 * (Nubank Conta/Cartão, Banco Inter, Mercado Pago, C6, planilhas padrão).
 * Detecta automaticamente separador (';' ou ','), cabeçalhos PT/EN e formato monetário BR/EN.
 */
@Component
public class CsvImportParser {

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd")
    );

    public List<ImportedRawTransaction> parse(String content, boolean isCartao) {
        if (content == null || content.isBlank()) {
            throw new BusinessException("Arquivo CSV vazio.");
        }

        // Remove BOM UTF-8 se presente
        String cleanContent = content.startsWith("\uFEFF") ? content.substring(1) : content;
        String[] rawLines = cleanContent.split("\\r?\\n");
        List<String> lines = new ArrayList<>();
        for (String line : rawLines) {
            if (!line.trim().isEmpty()) {
                lines.add(line.trim());
            }
        }
        if (lines.size() < 2) {
            throw new BusinessException("Arquivo CSV precisa conter cabeçalho e ao menos uma linha de dados.");
        }

        char separator = detectSeparator(lines.get(0));
        List<String> headerCols = splitCsvLine(lines.get(0), separator);

        int dateCol = findColumn(headerCols, "data", "date", "dt", "data lancamento", "data da compra");
        int descCol = findColumn(headerCols, "descricao", "descrição", "title", "memo", "historico", "histórico", "estabelecimento", "lancamento", "lançamento");
        int amountCol = findColumn(headerCols, "valor", "amount", "value", "quantia", "total");
        int idCol = findColumn(headerCols, "identificador", "id", "fitid", "codigo", "código");
        int parcelaAtualCol = findColumn(headerCols, "parcela atual", "parcela_atual", "installmentnumber", "installment number", "installment", "num parcela");
        int totalParcelasCol = findColumn(headerCols, "total parcelas", "total_parcelas", "totalinstallments", "total installments", "qtd parcelas", "parcelas");
        int valorTotalCol = findColumn(headerCols, "valor total", "valor_total", "totalamount", "total amount", "valor compra");

        // Fallback posicional clássico (Data, Descrição, Valor)
        if (dateCol < 0 && descCol < 0 && amountCol < 0 && headerCols.size() >= 3) {
            dateCol = 0;
            descCol = 1;
            amountCol = 2;
        }
        if (dateCol < 0 || descCol < 0 || amountCol < 0) {
            throw new BusinessException("Cabeçalho CSV não reconhecido. Esperado colunas de Data, Descrição e Valor.");
        }

        // Lê primeiro as linhas válidas para detectar automaticamente a convenção de sinal de faturas de cartão
        record ParsedLine(int lineNumber, LocalDate data, String descricao, BigDecimal valor, String idExterno,
                          Integer parcelaAtual, Integer totalParcelas, BigDecimal valorTotal) {}
        List<ParsedLine> parsedLines = new ArrayList<>();
        int positivos = 0;
        int negativos = 0;

        for (int i = 1; i < lines.size(); i++) {
            List<String> cols = splitCsvLine(lines.get(i), separator);
            int maxIdx = Math.max(dateCol, Math.max(descCol, amountCol));
            if (cols.size() <= maxIdx) continue;

            String rawDate = cols.get(dateCol).trim();
            String rawDesc = cols.get(descCol).trim();
            String rawAmt = cols.get(amountCol).trim();
            if (rawDate.isEmpty() || rawAmt.isEmpty()) continue;

            LocalDate data = parseDate(rawDate);
            if (data == null) continue;

            BigDecimal valor = parseAmount(rawAmt);
            if (valor == null) continue;

            if (valor.compareTo(BigDecimal.ZERO) > 0) positivos++;
            else if (valor.compareTo(BigDecimal.ZERO) < 0) negativos++;

            String idExterno = (idCol >= 0 && idCol < cols.size() && !cols.get(idCol).isBlank())
                    ? "CSV:" + cols.get(idCol).trim()
                    : null;

            String descricao = rawDesc.isBlank() ? "Lançamento CSV #" + i : rawDesc;
            Integer pAtual = (parcelaAtualCol >= 0 && parcelaAtualCol < cols.size())
                    ? parseIntSafe(cols.get(parcelaAtualCol)) : null;
            Integer pTotal = (totalParcelasCol >= 0 && totalParcelasCol < cols.size())
                    ? parseIntSafe(cols.get(totalParcelasCol)) : null;
            BigDecimal vTotal = (valorTotalCol >= 0 && valorTotalCol < cols.size())
                    ? parseAmount(cols.get(valorTotalCol)) : null;
            if (vTotal != null) vTotal = vTotal.abs();
            parsedLines.add(new ParsedLine(i + 1, data, descricao, valor, idExterno, pAtual, pTotal, vTotal));
        }

        if (parsedLines.isEmpty()) {
            throw new BusinessException("Nenhuma linha válida de transação foi encontrada no CSV.");
        }

        // Em faturas de cartão brasileiras (Nubank, MP, Itaú, Inter, C6, etc.), compras geralmente vêm
        // como valores POSITIVOS e estornos/pagamentos como NEGATIVOS. Se for fatura de cartão e a maioria
        // dos lançamentos vier positiva (ou cabeçalho clássico Nubank title/amount), invertemos para o padrão
        // interno do sistema: compra/saída = negativo, estorno/crédito = positivo.
        boolean nubankCardHeader = headerCols.stream().anyMatch(h -> h.equalsIgnoreCase("title"))
                && headerCols.stream().anyMatch(h -> h.equalsIgnoreCase("amount"));
        boolean invertCardSign = isCartao && (nubankCardHeader || positivos > negativos);

        List<ImportedRawTransaction> result = new ArrayList<>();
        for (ParsedLine pl : parsedLines) {
            BigDecimal valor = invertCardSign ? pl.valor().negate() : pl.valor();
            Integer pAtual = pl.parcelaAtual();
            Integer pTotal = pl.totalParcelas();
            if (pAtual == null || pTotal == null || pTotal < 2 || pAtual < 1 || pAtual > pTotal) {
                int[] parcela = StagingNormalizer.detectarParcela(pl.descricao());
                pAtual = parcela != null ? parcela[0] : null;
                pTotal = parcela != null ? parcela[1] : null;
            }
            TipoMovimentoImportado tipoMov = StagingNormalizer.inferirTipoMovimento(pl.descricao(), valor, isCartao);
            String totalAmtJson = (pl.valorTotal() != null && pl.valorTotal().compareTo(BigDecimal.ZERO) > 0)
                    ? ",\"totalAmount\":" + pl.valorTotal().toPlainString()
                    : "";

            result.add(new ImportedRawTransaction(
                    pl.idExterno(),
                    pl.data(),
                    pl.descricao(),
                    valor,
                    tipoMov,
                    pAtual,
                    pTotal,
                    "{\"fonte\":\"CSV\",\"linha\":" + pl.lineNumber() + totalAmtJson + "}"
            ));
        }

        return result;
    }

    private char detectSeparator(String headerLine) {
        long semicolons = headerLine.chars().filter(c -> c == ';').count();
        long commas = headerLine.chars().filter(c -> c == ',').count();
        return semicolons >= commas ? ';' : ',';
    }

    private List<String> splitCsvLine(String line, char sep) {
        List<String> cols = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == sep && !inQuotes) {
                cols.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        cols.add(cur.toString().trim());
        return cols;
    }

    private int findColumn(List<String> headers, String... aliases) {
        for (int i = 0; i < headers.size(); i++) {
            String h = StagingNormalizer.normalizarDescricao(headers.get(i)).toLowerCase(Locale.ROOT);
            for (String alias : aliases) {
                String normAlias = StagingNormalizer.normalizarDescricao(alias).toLowerCase(Locale.ROOT);
                if (h.equals(normAlias) || h.contains(normAlias)) {
                    return i;
                }
            }
        }
        return -1;
    }

    private LocalDate parseDate(String raw) {
        String cleaned = raw.trim();
        if (cleaned.length() > 10 && (cleaned.charAt(10) == ' ' || cleaned.charAt(10) == 'T')) {
            cleaned = cleaned.substring(0, 10);
        }
        for (DateTimeFormatter fmt : DATE_FORMATS) {
            try {
                return LocalDate.parse(cleaned, fmt);
            } catch (Exception ignored) {}
        }
        return null;
    }

    private BigDecimal parseAmount(String raw) {
        String s = raw.trim()
                .replace("R$", "")
                .replace(" ", "")
                .replace("\"", "");
        if (s.isEmpty()) return null;

        boolean hasComma = s.contains(",");
        boolean hasDot = s.contains(".");
        if (hasComma && hasDot) {
            if (s.lastIndexOf(',') > s.lastIndexOf('.')) {
                // Formato BR: 1.234,56
                s = s.replace(".", "").replace(",", ".");
            } else {
                // Formato EN: 1,234.56
                s = s.replace(",", "");
            }
        } else if (hasComma) {
            s = s.replace(",", ".");
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer parseIntSafe(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String digits = raw.trim().replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return null;
        try {
            int val = Integer.parseInt(digits);
            return val > 0 ? val : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
