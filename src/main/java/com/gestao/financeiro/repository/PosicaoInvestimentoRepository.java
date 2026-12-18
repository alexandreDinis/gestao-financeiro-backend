package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.PosicaoInvestimento;
import com.gestao.financeiro.entity.enums.FontePosicaoInvestimento;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface PosicaoInvestimentoRepository extends JpaRepository<PosicaoInvestimento, Long> {

    @Query("""
        SELECT p FROM PosicaoInvestimento p
        JOIN FETCH p.ativo
        JOIN FETCH p.contaInvestimento
        WHERE p.tenantId = :tenantId
          AND p.deletedAt IS NULL
          AND (CAST(:dataLimite AS date) IS NULL OR p.dataReferencia <= :dataLimite)
        ORDER BY p.dataReferencia DESC, p.id DESC
    """)
    List<PosicaoInvestimento> findAllByTenantAteData(
            @Param("tenantId") Long tenantId,
            @Param("dataLimite") LocalDate dataLimite
    );

    Optional<PosicaoInvestimento> findByTenantIdAndAtivoIdAndContaInvestimentoIdAndDataReferenciaAndFonte(
            Long tenantId,
            Long ativoId,
            Long contaInvestimentoId,
            LocalDate dataReferencia,
            FontePosicaoInvestimento fonte
    );

    @Query("""
        SELECT p FROM PosicaoInvestimento p
        JOIN FETCH p.ativo
        JOIN FETCH p.contaInvestimento
        WHERE p.tenantId = :tenantId AND p.ativo.id = :ativoId AND p.contaInvestimento.id = :contaId
          AND p.deletedAt IS NULL
        ORDER BY p.dataReferencia DESC, p.id DESC
    """)
    List<PosicaoInvestimento> findUltimasPorAtivoEConta(
            @Param("tenantId") Long tenantId,
            @Param("ativoId") Long ativoId,
            @Param("contaId") Long contaId
    );
}
