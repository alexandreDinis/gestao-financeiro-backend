package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.ItemImportado;
import com.gestao.financeiro.entity.enums.AcaoStaging;
import com.gestao.financeiro.entity.enums.ProvedorConexao;
import com.gestao.financeiro.entity.enums.StatusItemImportado;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ItemImportadoRepository extends JpaRepository<ItemImportado, Long> {

    /** Indica se a parcela de cartão já foi conciliada com outro item da Caixa de Entrada. */
    @Query(value = """
        SELECT COUNT(1) > 0 FROM item_importado
        WHERE tenant_id = :tenantId AND parcela_id = :parcelaId
          AND status IN ('CONCILIADO', 'APROVADO') AND deleted_at IS NULL
    """, nativeQuery = true)
    boolean existsParcelaJaConciliada(
            @Param("tenantId") Long tenantId,
            @Param("parcelaId") Long parcelaId
    );

    @Query(value = """
        SELECT COUNT(1) > 0 FROM item_importado
        WHERE tenant_id = :tenantId AND provedor = :provedor AND id_externo = :idExterno
    """, nativeQuery = true)
    boolean existsByTenantIdAndProvedorAndIdExternoIgnoreSoftDelete(
            @Param("tenantId") Long tenantId,
            @Param("provedor") String provedor,
            @Param("idExterno") String idExterno
    );

    @Query(value = """
        SELECT COUNT(1) > 0 FROM item_importado
        WHERE tenant_id = :tenantId AND hash_conteudo = :hashConteudo
    """, nativeQuery = true)
    boolean existsByTenantIdAndHashConteudoIgnoreSoftDelete(
            @Param("tenantId") Long tenantId,
            @Param("hashConteudo") String hashConteudo
    );

    @Query("""
        SELECT i FROM ItemImportado i
        LEFT JOIN FETCH i.contaDestinoImportacao
        LEFT JOIN FETCH i.cartaoDestinoImportacao c
        LEFT JOIN FETCH c.conta
        LEFT JOIN FETCH i.categoriaSugerida
        LEFT JOIN FETCH i.contaDestinoSugerida
        LEFT JOIN FETCH i.categoria
        WHERE i.id = :id AND i.tenantId = :tenantId AND i.deletedAt IS NULL
    """)
    Optional<ItemImportado> findDetailedByIdAndTenantId(@Param("id") Long id, @Param("tenantId") Long tenantId);

    @Query(value = """
        SELECT i FROM ItemImportado i
        LEFT JOIN FETCH i.contaDestinoImportacao
        LEFT JOIN FETCH i.cartaoDestinoImportacao c
        LEFT JOIN FETCH c.conta
        LEFT JOIN FETCH i.categoriaSugerida
        LEFT JOIN FETCH i.contaDestinoSugerida
        LEFT JOIN FETCH i.categoria
        WHERE i.tenantId = :tenantId
          AND i.deletedAt IS NULL
          AND (:status IS NULL OR i.status = :status)
          AND (:acao IS NULL OR i.acaoSugerida = :acao)
          AND (:contaId IS NULL OR i.contaDestinoImportacao.id = :contaId)
          AND (:cartaoId IS NULL OR i.cartaoDestinoImportacao.id = :cartaoId)
          AND (CAST(:dataInicio AS date) IS NULL OR i.dataOriginal >= :dataInicio)
          AND (CAST(:dataFim AS date) IS NULL OR i.dataOriginal <= :dataFim)
          AND (:buscaPattern = '' OR LOWER(i.descricaoOriginal) LIKE :buscaPattern)
        ORDER BY i.dataOriginal DESC, i.id DESC
    """, countQuery = """
        SELECT COUNT(i) FROM ItemImportado i
        WHERE i.tenantId = :tenantId
          AND i.deletedAt IS NULL
          AND (:status IS NULL OR i.status = :status)
          AND (:acao IS NULL OR i.acaoSugerida = :acao)
          AND (:contaId IS NULL OR i.contaDestinoImportacao.id = :contaId)
          AND (:cartaoId IS NULL OR i.cartaoDestinoImportacao.id = :cartaoId)
          AND (CAST(:dataInicio AS date) IS NULL OR i.dataOriginal >= :dataInicio)
          AND (CAST(:dataFim AS date) IS NULL OR i.dataOriginal <= :dataFim)
          AND (:buscaPattern = '' OR LOWER(i.descricaoOriginal) LIKE :buscaPattern)
    """)
    Page<ItemImportado> buscarComFiltros(
            @Param("tenantId") Long tenantId,
            @Param("status") StatusItemImportado status,
            @Param("acao") AcaoStaging acao,
            @Param("contaId") Long contaId,
            @Param("cartaoId") Long cartaoId,
            @Param("dataInicio") LocalDate dataInicio,
            @Param("dataFim") LocalDate dataFim,
            @Param("buscaPattern") String buscaPattern,
            Pageable pageable
    );

    long countByTenantIdAndStatusAndDeletedAtIsNull(Long tenantId, StatusItemImportado status);

    @Query("""
        SELECT COUNT(i) FROM ItemImportado i
        WHERE i.tenantId = :tenantId AND i.status = 'PENDENTE' AND i.deletedAt IS NULL
          AND (i.categoriaSugerida IS NOT NULL OR i.contaDestinoSugerida IS NOT NULL OR i.matchSugeridoId IS NOT NULL)
    """)
    long countProntosParaAprovacao(@Param("tenantId") Long tenantId);

    @Query("""
        SELECT COUNT(i) FROM ItemImportado i
        WHERE i.tenantId = :tenantId AND i.status = 'PENDENTE' AND i.deletedAt IS NULL
          AND (i.acaoSugerida <> 'CATEGORIZAR' OR i.matchSugeridoId IS NOT NULL)
    """)
    long countConciliacoesETransferencias(@Param("tenantId") Long tenantId);

    List<ItemImportado> findByTenantIdAndStatusAndDeletedAtIsNull(Long tenantId, StatusItemImportado status);

    Optional<ItemImportado> findFirstByTenantIdAndHashConteudoAndStatusAndDeletedAtIsNull(
            Long tenantId,
            String hashConteudo,
            StatusItemImportado status
    );
}
