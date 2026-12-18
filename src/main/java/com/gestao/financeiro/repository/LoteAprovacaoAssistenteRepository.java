package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.LoteAprovacaoAssistente;
import com.gestao.financeiro.entity.enums.StatusLoteAssistente;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LoteAprovacaoAssistenteRepository extends JpaRepository<LoteAprovacaoAssistente, Long> {
    List<LoteAprovacaoAssistente> findByTenantIdAndStatusOrderByCreatedAtDesc(Long tenantId, StatusLoteAssistente status);
}
