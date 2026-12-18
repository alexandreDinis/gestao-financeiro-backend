package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.ConexaoExterna;
import com.gestao.financeiro.entity.enums.ProvedorConexao;
import com.gestao.financeiro.entity.enums.StatusConexao;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ConexaoExternaRepository extends JpaRepository<ConexaoExterna, Long> {
    Optional<ConexaoExterna> findByTenantIdAndProvedorAndItemIdExterno(Long tenantId, ProvedorConexao provedor, String itemIdExterno);
    List<ConexaoExterna> findByStatusAndSincronizacaoAutomaticaTrue(StatusConexao status);
}
