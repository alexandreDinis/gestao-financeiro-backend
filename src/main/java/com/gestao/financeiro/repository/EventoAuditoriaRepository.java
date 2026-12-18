package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.EventoAuditoria;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventoAuditoriaRepository extends JpaRepository<EventoAuditoria, Long> {
    Page<EventoAuditoria> findByTenantIdOrderByCreatedAtDesc(Long tenantId, Pageable pageable);
}
