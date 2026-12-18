package com.gestao.financeiro.integration.ia;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gestao.financeiro.entity.enums.ProvedorIa;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.exception.ExternalProviderException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gateway multi-provedor de IA plugável (Muse padrão, Claude, Gemini, OpenAI e OpenAI-Compatible).
 * - Chaves lidas EXCLUSIVAMENTE de variáveis de ambiente homologadas (allowlist estrita).
 * - Nunca retorna nem loga chaves ou prompts sensíveis.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class IaProviderGateway {

    public static final Set<String> ALLOWED_ENV_VARS = Set.of(
            "IA_MUSE_API_KEY",
            "IA_ANTHROPIC_API_KEY",
            "IA_GEMINI_API_KEY",
            "IA_OPENAI_API_KEY",
            "IA_CUSTOM_API_KEY"
    );

    private static final String SYSTEM_PROMPT = """
            Você é um analista financeiro pessoal objetivo e didático respondendo em português do Brasil.
            Regras obrigatórias:
            1. Baseie-se EXCLUSIVAMENTE nos dados agregados fornecidos no JSON de contexto.
            2. Nunca invente números nem sugira compra ou venda específica de ativos financeiros.
            3. Destaque pontos objetivos de atenção (ex.: categorias acima do teto, piso fixo, ritmo até metas) com bullets claros e concisos.
            4. Encerre lembrando que a análise é informativa e não constitui recomendação de investimento.
            """;

    private final Environment environment;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    public record IaCompletionResult(
            String resposta,
            Integer tokensEntrada,
            Integer tokensSaida,
            long duracaoMs
    ) {}

    public void validarEnvRefPermitida(String envRef) {
        if (envRef == null || !ALLOWED_ENV_VARS.contains(envRef.trim())) {
            throw new BusinessException("Referência de chave de IA não permitida. Use apenas variáveis homologadas: " + ALLOWED_ENV_VARS);
        }
    }

    public String defaultEnvRef(ProvedorIa provedor) {
        return switch (provedor) {
            case MUSE -> "IA_MUSE_API_KEY";
            case CLAUDE -> "IA_ANTHROPIC_API_KEY";
            case GEMINI -> "IA_GEMINI_API_KEY";
            case OPENAI -> "IA_OPENAI_API_KEY";
            case OPENAI_COMPATIBLE -> "IA_CUSTOM_API_KEY";
        };
    }

    public boolean isChaveConfigurada(String envRef) {
        if (envRef == null || !ALLOWED_ENV_VARS.contains(envRef.trim())) return false;
        String val = environment.getProperty(envRef.trim());
        return val != null && !val.isBlank();
    }

    public IaCompletionResult gerarAnalise(
            ProvedorIa provedor,
            String modelo,
            String baseUrl,
            String chaveEnvRef,
            String pergunta,
            String contextoJson
    ) {
        validarEnvRefPermitida(chaveEnvRef);
        String apiKey = environment.getProperty(chaveEnvRef.trim());
        if (apiKey == null || apiKey.isBlank()) {
            throw new ExternalProviderException(
                    "IA_KEY_NOT_CONFIGURED",
                    "A variável " + chaveEnvRef + " não está configurada no .env do servidor."
            );
        }

        String userMessage = "Pergunta do usuário: " + pergunta + "\n\nDados agregados (JSON sanitizado):\n" + contextoJson;
        long start = System.currentTimeMillis();

        return switch (provedor) {
            case CLAUDE -> chamarClaude(apiKey, modelo, userMessage, start);
            case GEMINI -> chamarGemini(apiKey, modelo, userMessage, start);
            case MUSE, OPENAI, OPENAI_COMPATIBLE -> chamarOpenAiCompatible(provedor, apiKey, modelo, baseUrl, userMessage, start);
        };
    }

    private IaCompletionResult chamarOpenAiCompatible(
            ProvedorIa provedor, String apiKey, String modelo, String baseUrl, String userMsg, long start
    ) {
        String url = baseUrl;
        if (url == null || url.isBlank()) {
            url = provedor == ProvedorIa.MUSE
                    ? environment.getProperty("IA_MUSE_BASE_URL", "https://api.openai.com/v1")
                    : (provedor == ProvedorIa.OPENAI_COMPATIBLE
                        ? environment.getProperty("IA_CUSTOM_BASE_URL", "https://api.openai.com/v1")
                        : "https://api.openai.com/v1");
        }
        String endpoint = url.endsWith("/") ? url + "chat/completions" : url + "/chat/completions";

        try {
            Map<String, Object> body = Map.of(
                    "model", modelo,
                    "temperature", 0.3,
                    "messages", List.of(
                            Map.of("role", "system", "content", SYSTEM_PROMPT),
                            Map.of("role", "user", "content", userMsg)
                    )
            );
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(60))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new ExternalProviderException("IA_HTTP_" + resp.statusCode(),
                        "Provedor " + provedor + " retornou HTTP " + resp.statusCode() + ".");
            }
            JsonNode root = objectMapper.readTree(resp.body());
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            Integer inTok = root.path("usage").hasNonNull("prompt_tokens") ? root.path("usage").get("prompt_tokens").asInt() : null;
            Integer outTok = root.path("usage").hasNonNull("completion_tokens") ? root.path("usage").get("completion_tokens").asInt() : null;
            return new IaCompletionResult(content, inTok, outTok, System.currentTimeMillis() - start);
        } catch (ExternalProviderException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Falha ao chamar provedor {}: {}", provedor, e.getClass().getSimpleName());
            throw new ExternalProviderException("IA_PROVIDER_ERROR", "Falha de comunicação com o provedor " + provedor + ".");
        }
    }

    private IaCompletionResult chamarClaude(String apiKey, String modelo, String userMsg, long start) {
        try {
            Map<String, Object> body = Map.of(
                    "model", modelo,
                    "max_tokens", 1200,
                    "system", SYSTEM_PROMPT,
                    "messages", List.of(Map.of("role", "user", "content", userMsg))
            );
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.anthropic.com/v1/messages"))
                    .timeout(Duration.ofSeconds(60))
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new ExternalProviderException("CLAUDE_HTTP_" + resp.statusCode(),
                        "Anthropic Claude retornou HTTP " + resp.statusCode() + ".");
            }
            JsonNode root = objectMapper.readTree(resp.body());
            String content = root.path("content").path(0).path("text").asText("");
            Integer inTok = root.path("usage").hasNonNull("input_tokens") ? root.path("usage").get("input_tokens").asInt() : null;
            Integer outTok = root.path("usage").hasNonNull("output_tokens") ? root.path("usage").get("output_tokens").asInt() : null;
            return new IaCompletionResult(content, inTok, outTok, System.currentTimeMillis() - start);
        } catch (ExternalProviderException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Falha ao chamar Claude: {}", e.getClass().getSimpleName());
            throw new ExternalProviderException("CLAUDE_IO_ERROR", "Falha de comunicação com Anthropic Claude.");
        }
    }

    private IaCompletionResult chamarGemini(String apiKey, String modelo, String userMsg, long start) {
        try {
            String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/" + modelo + ":generateContent?key=" + apiKey;
            Map<String, Object> body = Map.of(
                    "systemInstruction", Map.of("parts", List.of(Map.of("text", SYSTEM_PROMPT))),
                    "contents", List.of(Map.of("parts", List.of(Map.of("text", userMsg))))
            );
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new ExternalProviderException("GEMINI_HTTP_" + resp.statusCode(),
                        "Google Gemini retornou HTTP " + resp.statusCode() + ".");
            }
            JsonNode root = objectMapper.readTree(resp.body());
            String content = root.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText("");
            Integer inTok = root.path("usageMetadata").hasNonNull("promptTokenCount") ? root.path("usageMetadata").get("promptTokenCount").asInt() : null;
            Integer outTok = root.path("usageMetadata").hasNonNull("candidatesTokenCount") ? root.path("usageMetadata").get("candidatesTokenCount").asInt() : null;
            return new IaCompletionResult(content, inTok, outTok, System.currentTimeMillis() - start);
        } catch (ExternalProviderException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Falha ao chamar Gemini: {}", e.getClass().getSimpleName());
            throw new ExternalProviderException("GEMINI_IO_ERROR", "Falha de comunicação com Google Gemini.");
        }
    }
}
