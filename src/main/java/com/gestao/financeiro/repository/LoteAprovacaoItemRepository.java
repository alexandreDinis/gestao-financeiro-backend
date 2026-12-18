package com.gestao.financeiro.repository;

import com.gestao.financeiro.entity.LoteAprovacaoItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LoteAprovacaoItemRepository extends JpaRepository<LoteAprovacaoItem, Long> {
    List<LoteAprovacaoItem> findByLoteId(Long loteId);
}
