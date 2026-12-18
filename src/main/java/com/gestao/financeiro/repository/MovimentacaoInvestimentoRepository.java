package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.MovimentacaoInvestimento;
import com.gestao.financeiro.entity.enums.TipoMovimentacaoInvestimento;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public interface MovimentacaoInvestimentoRepository extends JpaRepository<MovimentacaoInvestimento, Long> {

    @Query("""
        SELECT m FROM MovimentacaoInvestimento m
        JOIN FETCH m.ativo
        JOIN FETCH m.contaInvestimento
        WHERE m.tenantId = :tenantId
          AND m.deletedAt IS NULL
          AND (:ativoId IS NULL OR m.ativo.id = :ativoId)
          AND (:tipo IS NULL OR m.tipo = :tipo)
          AND (CAST(:inicio AS date) IS NULL OR m.data >= :inicio)
          AND (CAST(:fim AS date) IS NULL OR m.data <= :fim)
        ORDER BY m.data DESC, m.id DESC
    """)
    List<MovimentacaoInvestimento> buscarComFiltros(
            @Param("tenantId") Long tenantId,
            @Param("ativoId") Long ativoId,
            @Param("tipo") TipoMovimentacaoInvestimento tipo,
            @Param("inicio") LocalDate inicio,
            @Param("fim") LocalDate fim
    );

    @Query("""
        SELECT COALESCE(SUM(m.valorTotal), 0)
        FROM MovimentacaoInvestimento m
        WHERE m.tenantId = :tenantId
          AND m.deletedAt IS NULL
          AND m.status = 'APROVADO'
          AND m.tipo IN :tipos
          AND m.data >= :desde
    """)
    BigDecimal somarPorTiposDesde(
            @Param("tenantId") Long tenantId,
            @Param("tipos") List<TipoMovimentacaoInvestimento> tipos,
            @Param("desde") LocalDate desde
    );
}
