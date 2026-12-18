package com.gestao.financeiro.scheduler;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.entity.ConexaoExterna;
import com.gestao.financeiro.entity.enums.OrigemSync;
import com.gestao.financeiro.entity.enums.StatusConexao;
import com.gestao.financeiro.integration.pluggy.PluggyClient;
import com.gestao.financeiro.repository.ConexaoExternaRepository;
import com.gestao.financeiro.service.SincronizacaoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Polling diário agendado para conexões Meu Pluggy ativas.
 * Isola explicitamente o TenantContext em cada execução (requisito multi-tenant em @Scheduled).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SincronizacaoScheduler {

    private final ConexaoExternaRepository conexaoRepository;
    private final SincronizacaoService sincronizacaoService;
    private final PluggyClient pluggyClient;

    // Executa diariamente às 06:00
    @Scheduled(cron = "${PLUGGY_SYNC_CRON:0 0 6 * * *}")
    public void executarSincronizacaoDiaria() {
        if (!pluggyClient.isConfigurado()) {
            return;
        }

        List<ConexaoExterna> conexoes = conexaoRepository.findByStatusAndSincronizacaoAutomaticaTrue(StatusConexao.ATIVA);
        if (conexoes.isEmpty()) {
            return;
        }

        log.info("Iniciando sincronização diária Pluggy para {} conexão(ões) ativa(s).", conexoes.size());
        for (ConexaoExterna c : conexoes) {
            try {
                TenantContext.setTenantId(c.getTenantId());
                sincronizacaoService.sincronizarConexao(c.getId(), null, OrigemSync.AGENDADA);
            } catch (Exception e) {
                log.warn("[tenant={}] Falha na sync agendada da conexão id={}: {}", c.getTenantId(), c.getId(), e.getMessage());
            } finally {
                TenantContext.clear();
            }
        }
    }
}
