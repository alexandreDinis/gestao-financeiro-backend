package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.RegraCategorizacao;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RegraCategorizacaoRepository extends JpaRepository<RegraCategorizacao, Long> {

    @Query("""
        SELECT r FROM RegraCategorizacao r
        LEFT JOIN FETCH r.categoria
        LEFT JOIN FETCH r.contaDestinoPadrao
        WHERE r.tenantId = :tenantId AND r.deletedAt IS NULL
        ORDER BY r.ativa DESC, r.prioridade DESC, r.vezesAplicada DESC, r.id DESC
    """)
    List<RegraCategorizacao> findAllByTenantOrderByPrioridade(@Param("tenantId") Long tenantId);

    @Query("""
        SELECT r FROM RegraCategorizacao r
        LEFT JOIN FETCH r.categoria
        LEFT JOIN FETCH r.contaDestinoPadrao
        WHERE r.tenantId = :tenantId AND r.ativa = true AND r.deletedAt IS NULL
        ORDER BY r.prioridade DESC, LENGTH(r.padraoDescricao) DESC, r.vezesAplicada DESC
    """)
    List<RegraCategorizacao> findAtivasByTenant(@Param("tenantId") Long tenantId);

    Optional<RegraCategorizacao> findFirstByTenantIdAndPadraoDescricaoAndDeletedAtIsNull(Long tenantId, String padraoDescricao);
}
