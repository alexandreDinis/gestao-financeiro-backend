package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.ProvedorIaConfig;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProvedorIaConfigRepository extends JpaRepository<ProvedorIaConfig, Long> {
    List<ProvedorIaConfig> findByTenantIdOrderByPadraoDescIdDesc(Long tenantId);
    Optional<ProvedorIaConfig> findFirstByTenantIdAndPadraoTrueAndAtivoTrue(Long tenantId);
}
