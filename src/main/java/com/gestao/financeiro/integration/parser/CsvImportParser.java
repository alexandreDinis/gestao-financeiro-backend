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

        // Fallback posicional clássico (Data, Descrição, Valor)
        if (dateCol < 0 && descCol < 0 && amountCol < 0 && headerCols.size() >= 3) {
            dateCol = 0;
            descCol = 1;
            amountCol = 2;
        }
        if (dateCol < 0 || descCol < 0 || amountCol < 0) {
            throw new BusinessException("Cabeçalho CSV não reconhecido. Esperado colunas de Data, Descrição e Valor.");
        }

        // Detecta padrão de fatura CSV do Nubank (colunas date,title,amount com compras positivas)
        boolean nubankCardPositiveConvention = isCartao
                && headerCols.stream().anyMatch(h -> h.equalsIgnoreCase("title"))
                && headerCols.stream().anyMatch(h -> h.equalsIgnoreCase("amount"));

        List<ImportedRawTransaction> result = new ArrayList<>();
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

            // No CSV de fatura do Nubank, compras vêm positivas e pagamentos/estornos negativos;
            // padronizamos no staging: saída negativo, entrada positivo.
            if (nubankCardPositiveConvention) {
                valor = valor.negate();
            }

            String idExterno = (idCol >= 0 && idCol < cols.size() && !cols.get(idCol).isBlank())
                    ? "CSV:" + cols.get(idCol).trim()
                    : null;

            String descricao = rawDesc.isBlank() ? "Lançamento CSV #" + i : rawDesc;
            int[] parcela = StagingNormalizer.detectarParcela(descricao);
            TipoMovimentoImportado tipoMov = StagingNormalizer.inferirTipoMovimento(descricao, valor, isCartao);

            result.add(new ImportedRawTransaction(
                    idExterno,
                    data,
                    descricao,
                    valor,
                    tipoMov,
                    parcela != null ? parcela[0] : null,
                    parcela != null ? parcela[1] : null,
                    "{\"fonte\":\"CSV\",\"linha\":" + (i + 1) + "}"
            ));
        }

        if (result.isEmpty()) {
            throw new BusinessException("Nenhuma linha válida de transação foi encontrada no CSV.");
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
}
