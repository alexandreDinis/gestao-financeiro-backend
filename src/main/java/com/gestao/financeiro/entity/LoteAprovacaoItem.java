package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.AcaoStaging;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "lote_aprovacao_item", uniqueConstraints = {
        @UniqueConstraint(name = "uk_lote_item", columnNames = {"lote_id", "item_importado_id"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LoteAprovacaoItem extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "lote_id", nullable = false)
    private LoteAprovacaoAssistente lote;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "item_importado_id", nullable = false)
    private ItemImportado itemImportado;

    @Enumerated(EnumType.STRING)
    @Column(name = "acao_proposta", nullable = false, length = 30)
    private AcaoStaging acaoProposta;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "categoria_proposta_id")
    private Categoria categoriaProposta;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conta_destino_proposta_id")
    private Conta contaDestinoProposta;

    @Column(length = 255)
    private String justificativa;
}
