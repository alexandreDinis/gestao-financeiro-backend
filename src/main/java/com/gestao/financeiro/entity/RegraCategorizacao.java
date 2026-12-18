package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.AcaoStaging;
import com.gestao.financeiro.entity.enums.DirecaoMovimento;
import com.gestao.financeiro.entity.enums.TipoCorrespondenciaRegra;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "regra_categorizacao")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RegraCategorizacao extends TenantEntity {

    @Column(name = "padrao_descricao", nullable = false, length = 160)
    private String padraoDescricao;

    @Enumerated(EnumType.STRING)
    @Column(name = "tipo_correspondencia", nullable = false, length = 20)
    @Builder.Default
    private TipoCorrespondenciaRegra tipoCorrespondencia = TipoCorrespondenciaRegra.CONTEM;

    @Enumerated(EnumType.STRING)
    @Column(name = "direcao", length = 15)
    private DirecaoMovimento direcao;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vinculo_id")
    private ContaExternaVinculo vinculo;

    @Enumerated(EnumType.STRING)
    @Column(name = "acao_sugerida", nullable = false, length = 30)
    @Builder.Default
    private AcaoStaging acaoSugerida = AcaoStaging.CATEGORIZAR;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "categoria_id")
    private Categoria categoria;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conta_destino_padrao_id")
    private Conta contaDestinoPadrao;

    @Column(nullable = false)
    @Builder.Default
    private Integer prioridade = 0;

    @Column(name = "vezes_aplicada", nullable = false)
    @Builder.Default
    private Integer vezesAplicada = 0;

    @Column(nullable = false)
    @Builder.Default
    private Boolean ativa = true;
}
