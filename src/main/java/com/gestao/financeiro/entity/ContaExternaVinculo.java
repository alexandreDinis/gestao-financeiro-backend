package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.TipoVinculoExterno;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "conta_externa_vinculo", uniqueConstraints = {
        @UniqueConstraint(name = "uk_vinculo_conexao_conta_ext",
                columnNames = {"conexao_id", "conta_externa_id"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ContaExternaVinculo extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conexao_id", nullable = false)
    private ConexaoExterna conexao;

    @Column(name = "conta_externa_id", nullable = false, length = 120)
    private String contaExternaId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TipoVinculoExterno tipo;

    @Column(name = "nome_externo", nullable = false, length = 150)
    private String nomeExterno;

    @Column(name = "mascara_numero", length = 30)
    private String mascaraNumero;

    @Column(nullable = false, length = 10)
    @Builder.Default
    private String moeda = "BRL";

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conta_interna_id")
    private Conta contaInterna;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cartao_interno_id")
    private CartaoCredito cartaoInterno;

    @Column(nullable = false)
    @Builder.Default
    private Boolean ignorar = false;

    @Column(nullable = false)
    @Builder.Default
    private Boolean ativo = true;
}
