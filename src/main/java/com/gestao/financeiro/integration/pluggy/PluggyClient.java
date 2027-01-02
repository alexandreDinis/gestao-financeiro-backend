package com.gestao.financeiro.integration.pluggy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gestao.financeiro.exception.ExternalProviderException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Cliente HTTP somente-leitura para a API oficial do Pluggy (Meu Pluggy).
 * - Credenciais lidas exclusivamente de variáveis de ambiente (nunca logadas nem expostas).
 * - Cache de apiKey em memória com renovação automática.
 * - Paginação automática e retry com backoff exponencial em 429.
 * - Detecção de consentimento expirado / erro de login sem loop infinito.
 */
@Component
@Slf4j
public class PluggyClient {

    private static final int MAX_RETRIES_429 = 3;
    private static final int PAGE_SIZE = 200;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String baseUrl;
    private final String clientId;
    private final String clientSecret;

    private volatile String cachedApiKey;
    private volatile Instant apiKeyExpiresAt;

    public PluggyClient(
            ObjectMapper objectMapper,
            @Value("${PLUGGY_API_BASE_URL:https://api.pluggy.ai}") String baseUrl,
            @Value("${PLUGGY_CLIENT_ID:}") String clientId,
            @Value("${PLUGGY_CLIENT_SECRET:}") String clientSecret
    ) {
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.clientId = clientId != null ? clientId.trim() : "";
        this.clientSecret = clientSecret != null ? clientSecret.trim() : "";
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    public boolean isConfigurado() {
        return !clientId.isBlank() && !clientSecret.isBlank();
    }

    public String criarConnectToken(String itemIdOpcional) {
        ensureConfigured();
        try {
            Map<String, Object> body = new HashMap<>();
            if (itemIdOpcional != null && !itemIdOpcional.isBlank()) {
                body.put("itemId", itemIdOpcional.trim());
            }
            JsonNode json = sendWithAuth("POST", "/connect_token", objectMapper.writeValueAsString(body));
            String token = textOrNull(json, "accessToken");
            if (token == null || token.isBlank()) {
                throw new ExternalProviderException("PLUGGY_TOKEN_ERROR", "Pluggy não retornou accessToken de conexão.");
            }
            return token;
        } catch (ExternalProviderException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Falha ao gerar connectToken no Pluggy: {}", e.getClass().getSimpleName());
            throw new ExternalProviderException("PLUGGY_CONNECT_ERROR", "Falha ao comunicar com o Pluggy para gerar token de conexão.");
        }
    }

    public PluggyDtos.PluggyItem buscarItem(String itemId) {
        ensureConfigured();
        JsonNode json = sendWithAuth("GET", "/items/" + encode(itemId), null);
        JsonNode connector = json.path("connector");
        JsonNode error = json.path("error");

        String status = textOrNull(json, "status");
        String execStatus = textOrNull(json, "executionStatus");
        String errCode = error.isMissingNode() || error.isNull() ? null : textOrNull(error, "code");
        String errMsg = error.isMissingNode() || error.isNull() ? null : textOrNull(error, "message");

        return new PluggyDtos.PluggyItem(
                textOrNull(json, "id"),
                connector.hasNonNull("name") ? connector.get("name").asText() : "Instituição Pluggy",
                connector.hasNonNull("imageUrl") ? connector.get("imageUrl").asText() : null,
                status != null ? status : "UPDATED",
                execStatus,
                parseIsoDateTime(textOrNull(json, "consentExpiresAt")),
                errCode,
                errMsg
        );
    }

    public List<PluggyDtos.PluggyAccount> listarContas(String itemId) {
        ensureConfigured();
        JsonNode root = sendWithAuth("GET", "/accounts?itemId=" + encode(itemId), null);
        JsonNode results = root.path("results");
        List<PluggyDtos.PluggyAccount> contas = new ArrayList<>();
        if (results.isArray()) {
            for (JsonNode acc : results) {
                contas.add(new PluggyDtos.PluggyAccount(
                        textOrNull(acc, "id"),
                        textOrNull(acc, "type"),
                        textOrNull(acc, "subtype"),
                        textOrNull(acc, "name") != null ? textOrNull(acc, "name") : "Conta Externa",
                        textOrNull(acc, "number"),
                        textOrNull(acc, "currencyCode") != null ? textOrNull(acc, "currencyCode") : "BRL"
                ));
            }
        }
        return contas;
    }

    public List<PluggyDtos.PluggyTransaction> listarTransacoes(String accountId, LocalDate from, LocalDate to) {
        ensureConfigured();
        List<PluggyDtos.PluggyTransaction> all = new ArrayList<>();
        int page = 1;
        int totalPages = 1;

        while (page <= totalPages && page <= 50) {
            String path = "/transactions?accountId=" + encode(accountId)
                    + "&from=" + from.format(DateTimeFormatter.ISO_LOCAL_DATE)
                    + "&to=" + to.format(DateTimeFormatter.ISO_LOCAL_DATE)
                    + "&pageSize=" + PAGE_SIZE
                    + "&page=" + page;

            JsonNode root = sendWithAuth("GET", path, null);
            totalPages = root.path("totalPages").asInt(1);
            JsonNode results = root.path("results");

            if (results.isArray()) {
                for (JsonNode tx : results) {
                    LocalDate txDate = parseIsoDate(textOrNull(tx, "date"));
                    if (txDate == null) continue;

                    BigDecimal amount = tx.hasNonNull("amount")
                            ? new BigDecimal(tx.get("amount").asText())
                            : BigDecimal.ZERO;
                    String type = textOrNull(tx, "type");
                    // Padroniza sinal: DEBIT negativo, CREDIT positivo
                    if ("DEBIT".equalsIgnoreCase(type) && amount.compareTo(BigDecimal.ZERO) > 0) {
                        amount = amount.negate();
                    } else if ("CREDIT".equalsIgnoreCase(type) && amount.compareTo(BigDecimal.ZERO) < 0) {
                        amount = amount.abs();
                    }

                    JsonNode ccMeta = tx.path("creditCardMetadata");
                    Integer instNum = ccMeta.hasNonNull("installmentNumber") ? ccMeta.get("installmentNumber").asInt() : null;
                    Integer totalInst = ccMeta.hasNonNull("totalInstallments") ? ccMeta.get("totalInstallments").asInt() : null;
                    BigDecimal totalAmt = null;
                    if (ccMeta.hasNonNull("totalAmount")) {
                        try {
                            totalAmt = new BigDecimal(ccMeta.get("totalAmount").asText()).abs();
                        } catch (NumberFormatException ignored) {}
                    }
                    if (!ccMeta.isMissingNode() && !ccMeta.isNull() && ccMeta.isObject() && totalInst == null) {
                        List<String> keys = new ArrayList<>();
                        ccMeta.fieldNames().forEachRemaining(keys::add);
                        log.debug("Pluggy creditCardMetadata sem totalInstallments (campos: {})", keys);
                    }

                    all.add(new PluggyDtos.PluggyTransaction(
                            textOrNull(tx, "id"),
                            txDate,
                            textOrNull(tx, "description") != null ? textOrNull(tx, "description") : "Transação Pluggy",
                            amount,
                            type,
                            textOrNull(tx, "status"),
                            textOrNull(tx, "category"),
                            instNum,
                            totalInst,
                            totalAmt
                    ));
                }
            }
            page++;
        }

        return all;
    }

    public List<PluggyDtos.PluggyInvestment> listarInvestimentos(String itemId) {
        ensureConfigured();
        JsonNode root = sendWithAuth("GET", "/investments?itemId=" + encode(itemId), null);
        JsonNode results = root.path("results");
        List<PluggyDtos.PluggyInvestment> list = new ArrayList<>();
        if (results.isArray()) {
            for (JsonNode inv : results) {
                BigDecimal qty = inv.hasNonNull("quantity") ? new BigDecimal(inv.get("quantity").asText()) : BigDecimal.ONE;
                BigDecimal unitVal = inv.hasNonNull("value") ? new BigDecimal(inv.get("value").asText()) : BigDecimal.ZERO;
                BigDecimal bal = inv.hasNonNull("balance") ? new BigDecimal(inv.get("balance").asText()) : qty.multiply(unitVal);
                BigDecimal rate = inv.hasNonNull("rate") ? new BigDecimal(inv.get("rate").asText()) : null;

                String code = textOrNull(inv, "code");
                String name = textOrNull(inv, "name");
                if (code == null || code.isBlank()) {
                    code = name != null && name.length() > 30 ? name.substring(0, 30) : (name != null ? name : textOrNull(inv, "id"));
                }

                list.add(new PluggyDtos.PluggyInvestment(
                        textOrNull(inv, "id"),
                        code,
                        name != null ? name : code,
                        textOrNull(inv, "type"),
                        textOrNull(inv, "subtype"),
                        textOrNull(inv, "issuer"),
                        textOrNull(inv, "rateType"),
                        rate,
                        parseIsoDate(textOrNull(inv, "dueDate")),
                        qty,
                        unitVal,
                        bal,
                        textOrNull(inv, "currencyCode") != null ? textOrNull(inv, "currencyCode") : "BRL"
                ));
            }
        }
        return list;
    }

    private synchronized String getOrRefreshApiKey() {
        if (cachedApiKey != null && apiKeyExpiresAt != null && Instant.now().isBefore(apiKeyExpiresAt)) {
            return cachedApiKey;
        }
        try {
            Map<String, String> payload = Map.of(
                    "clientId", clientId,
                    "clientSecret", clientSecret
            );
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/auth"))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                throw new ExternalProviderException("PLUGGY_AUTH_INVALID", "Credenciais Pluggy (CLIENT_ID/SECRET) inválidas no .env.");
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ExternalProviderException("PLUGGY_AUTH_HTTP_" + response.statusCode(),
                        "Falha ao autenticar na API Pluggy (HTTP " + response.statusCode() + ").");
            }
            JsonNode json = objectMapper.readTree(response.body());
            String apiKey = textOrNull(json, "apiKey");
            if (apiKey == null || apiKey.isBlank()) {
                throw new ExternalProviderException("PLUGGY_AUTH_EMPTY", "Resposta de autenticação Pluggy sem apiKey.");
            }
            this.cachedApiKey = apiKey;
            // Pluggy apiKey dura ~2h; renova com folga em 90 min
            this.apiKeyExpiresAt = Instant.now().plus(Duration.ofMinutes(90));
            return cachedApiKey;
        } catch (ExternalProviderException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Erro de rede ao autenticar no Pluggy: {}", e.getClass().getSimpleName());
            throw new ExternalProviderException("PLUGGY_UNREACHABLE", "Não foi possível conectar à API do Pluggy.");
        }
    }

    private JsonNode sendWithAuth(String method, String path, String jsonBody) {
        int attempt = 0;
        long backoffMs = 1000L;

        while (true) {
            attempt++;
            String apiKey = getOrRefreshApiKey();
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder()
                        .uri(URI.create(baseUrl + path))
                        .timeout(Duration.ofSeconds(30))
                        .header("X-API-KEY", apiKey)
                        .header("Accept", "application/json");

                if ("POST".equalsIgnoreCase(method)) {
                    builder.header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(jsonBody != null ? jsonBody : "{}"));
                } else {
                    builder.GET();
                }

                HttpResponse<String> resp = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
                int code = resp.statusCode();

                if (code == 429 && attempt <= MAX_RETRIES_429) {
                    log.warn("Pluggy retornou 429 (rate limit), tentativa {}/{} — aguardando {}ms", attempt, MAX_RETRIES_429, backoffMs);
                    Thread.sleep(backoffMs);
                    backoffMs *= 2;
                    continue;
                }

                if (code == 401 && attempt == 1) {
                    // ApiKey pode ter expirado antes do previsto: invalida cache e tenta 1 vez
                    this.cachedApiKey = null;
                    this.apiKeyExpiresAt = null;
                    continue;
                }

                if (code == 401 || code == 403) {
                    throw new ExternalProviderException("PLUGGY_CONSENT_EXPIRED",
                            "Autorização ou consentimento expirado no Pluggy. Renove no Meu Pluggy.", true);
                }

                if (code == 404) {
                    throw new ExternalProviderException("PLUGGY_NOT_FOUND",
                            "Item ou conta não encontrado no Pluggy. Verifique o Item ID informado.");
                }

                if (code < 200 || code >= 300) {
                    throw new ExternalProviderException("PLUGGY_HTTP_" + code,
                            "API Pluggy retornou erro HTTP " + code + ".");
                }

                return objectMapper.readTree(resp.body());
            } catch (ExternalProviderException e) {
                throw e;
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new ExternalProviderException("PLUGGY_INTERRUPTED", "Sincronização interrompida.");
            } catch (Exception e) {
                log.warn("Falha HTTP ao consultar Pluggy [{} {}]: {}", method, path, e.getClass().getSimpleName());
                throw new ExternalProviderException("PLUGGY_IO_ERROR", "Erro de comunicação com o Pluggy.");
            }
        }
    }

    private void ensureConfigured() {
        if (!isConfigurado()) {
            throw new ExternalProviderException(
                    "PLUGGY_NOT_CONFIGURED",
                    "Chaves PLUGGY_CLIENT_ID e PLUGGY_CLIENT_SECRET não configuradas no .env do servidor."
            );
        }
    }

    private String textOrNull(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) return null;
        String v = node.get(field).asText();
        return (v == null || v.isBlank()) ? null : v;
    }

    private LocalDate parseIsoDate(String raw) {
        if (raw == null || raw.length() < 10) return null;
        try {
            return LocalDate.parse(raw.substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    private LocalDateTime parseIsoDateTime(String raw) {
        if (raw == null) return null;
        try {
            return OffsetDateTime.parse(raw).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (Exception e) {
            try {
                return LocalDateTime.parse(raw);
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    private String encode(String v) {
        return URLEncoder.encode(v != null ? v.trim() : "", StandardCharsets.UTF_8);
    }
}
