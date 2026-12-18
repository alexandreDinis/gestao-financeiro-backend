package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.SincronizacaoExecucao;
import com.gestao.financeiro.entity.enums.StatusSyncExecucao;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SincronizacaoExecucaoRepository extends JpaRepository<SincronizacaoExecucao, Long> {
    Page<SincronizacaoExecucao> findByConexaoIdOrderByInicioEmDesc(Long conexaoId, Pageable pageable);
    boolean existsByConexaoIdAndStatus(Long conexaoId, StatusSyncExecucao status);
}
