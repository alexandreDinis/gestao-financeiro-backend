package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.TokenAssistente;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TokenAssistenteRepository extends JpaRepository<TokenAssistente, Long> {
    Optional<TokenAssistente> findByTokenHash(String tokenHash);
    List<TokenAssistente> findByTenantIdOrderByAtivoDescCreatedAtDesc(Long tenantId);
}
