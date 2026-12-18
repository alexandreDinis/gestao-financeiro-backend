package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.ContaExternaVinculo;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ContaExternaVinculoRepository extends JpaRepository<ContaExternaVinculo, Long> {
    List<ContaExternaVinculo> findByConexaoId(Long conexaoId);
    Optional<ContaExternaVinculo> findByConexaoIdAndContaExternaId(Long conexaoId, String contaExternaId);
}
