package com.gestao.financeiro.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gestao.financeiro.entity.TokenAssistente;
import com.gestao.financeiro.exception.BusinessException;
import com.gestao.financeiro.integration.ia.IaProviderGateway;
import com.gestao.financeiro.security.AgentRateLimiter;
import com.gestao.financeiro.security.AgentTokenAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class IaAndAgenteSecurityTest {

    @Test
    void deveBloquearEnvVarForaDaAllowlistDeIA() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("JWT_SECRET", "super-secret-jwt")
                .withProperty("IA_MUSE_API_KEY", "muse-key-ok");
        IaProviderGateway gw = new IaProviderGateway(env, new ObjectMapper());

        assertTrue(gw.isChaveConfigurada("IA_MUSE_API_KEY"));
        assertFalse(gw.isChaveConfigurada("JWT_SECRET"), "Nunca deve aceitar JWT_SECRET como chave de IA");
        assertThrows(BusinessException.class, () -> gw.validarEnvRefPermitida("JWT_SECRET"));
        assertThrows(BusinessException.class, () -> gw.validarEnvRefPermitida("DB_PASSWORD"));
        assertDoesNotThrow(() -> gw.validarEnvRefPermitida("IA_MUSE_API_KEY"));
    }

    @Test
    void deveValidarHashSha256ERevogacaoImediataDoTokenDoSete() {
        String raw = "gf_ag_token_de_teste_123456";
        String h1 = AgentTokenAuthenticationFilter.sha256(raw);
        String h2 = AgentTokenAuthenticationFilter.sha256(raw);
        assertEquals(h1, h2);
        assertNotEquals(raw, h1);

        TokenAssistente ativo = TokenAssistente.builder()
                .nome("Sete")
                .prefixoToken("gf_ag_token_")
                .tokenHash(h1)
                .escopos("INBOX_LER,INBOX_SUGERIR")
                .ativo(true)
                .expiraEm(LocalDateTime.now().plusDays(30))
                .build();
        assertTrue(ativo.isValidoAgora());

        // Revogação imediata invalida o token na hora
        ativo.setRevogadoEm(LocalDateTime.now());
        ativo.setAtivo(false);
        assertFalse(ativo.isValidoAgora());

        // Token expirado também é rejeitado
        TokenAssistente expirado = TokenAssistente.builder()
                .ativo(true)
                .expiraEm(LocalDateTime.now().minusMinutes(1))
                .build();
        assertFalse(expirado.isValidoAgora());
    }

    @Test
    void escoposDoSeteNaoPodemIncluirAprovacaoOuEscritaFinanceira() {
        assertFalse(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("INBOX_APROVAR"));
        assertFalse(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("TRANSACAO_CRIAR"));
        assertFalse(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("PAGAMENTO_EXECUTAR"));
        assertFalse(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("TRANSACAO_EXCLUIR"));
        assertFalse(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("CONTA_EDITAR"));
        assertTrue(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("INBOX_SUGERIR"));
        assertTrue(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("RESUMO_LER"));
        assertTrue(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("SALDOS_LER"));
        assertTrue(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("LANCAMENTOS_LER"));
        assertTrue(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("RECORRENCIAS_LER"));
        assertTrue(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("METAS_LER"));
        assertTrue(TokenAssistenteService.ESCOPOS_PERMITIDOS.contains("SAUDE_LER"));
    }

    @Test
    void rateLimiterBloqueiaExcessoPorToken() {
        AgentRateLimiter limiter = new AgentRateLimiter(3);
        assertTrue(limiter.allow(10L));
        assertTrue(limiter.allow(10L));
        assertTrue(limiter.allow(10L));
        assertFalse(limiter.allow(10L), "4a requisição na mesma janela deve ser bloqueada (429)");
        // Outro token tem janela independente
        assertTrue(limiter.allow(20L));
    }

    @Test
    void executarComIdempotenciaPermiteEscrita() throws NoSuchMethodException {
        var method = AgenteBridgeService.class.getMethod(
                "executarComIdempotencia", String.class, java.util.function.Supplier.class);
        var tx = method.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertNotNull(tx, "executarComIdempotencia deve ter @Transactional explícito para não herdar readOnly=true da classe");
        assertFalse(tx.readOnly(), "executarComIdempotencia deve permitir escrita (readOnly=false)");
    }

    @Test
    void bridgeControllerExpoeAliasSincronizar() throws NoSuchMethodException {
        var method = com.gestao.financeiro.controller.AgenteBridgeController.class
                .getMethod("dispararSync", Long.class, String.class);
        var mapping = method.getAnnotation(org.springframework.web.bind.annotation.PostMapping.class);
        assertNotNull(mapping);
        var paths = java.util.Arrays.asList(mapping.value());
        assertTrue(paths.contains("/conexoes/sincronizar"));
        assertTrue(paths.contains("/sincronizar"));
    }
}
