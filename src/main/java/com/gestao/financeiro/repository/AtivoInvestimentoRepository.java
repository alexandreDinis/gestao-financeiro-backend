package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.AtivoInvestimento;
import com.gestao.financeiro.entity.enums.ClasseAtivo;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AtivoInvestimentoRepository extends JpaRepository<AtivoInvestimento, Long> {
    List<AtivoInvestimento> findByTenantIdOrderByClasseAscCodigoAsc(Long tenantId);
    Optional<AtivoInvestimento> findByTenantIdAndCodigoAndClasse(Long tenantId, String codigo, ClasseAtivo classe);
}
