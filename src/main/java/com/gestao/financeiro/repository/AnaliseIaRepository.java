package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.AnaliseIa;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;

public interface AnaliseIaRepository extends JpaRepository<AnaliseIa, Long> {
    Page<AnaliseIa> findByTenantIdOrderByCreatedAtDesc(Long tenantId, Pageable pageable);
    long countByTenantIdAndCreatedAtAfter(Long tenantId, LocalDateTime desde);
}
