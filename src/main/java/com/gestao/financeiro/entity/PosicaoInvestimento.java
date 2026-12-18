package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.FontePosicaoInvestimento;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "posicao_investimento", uniqueConstraints = {
        @UniqueConstraint(name = "uk_posicao_snapshot",
                columnNames = {"tenant_id", "ativo_id", "conta_investimento_id", "data_referencia", "fonte"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PosicaoInvestimento extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ativo_id", nullable = false)
    private AtivoInvestimento ativo;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conta_investimento_id", nullable = false)
    private Conta contaInvestimento;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vinculo_id")
    private ContaExternaVinculo vinculo;

    @Column(nullable = false, precision = 19, scale = 8)
    private BigDecimal quantidade;

    @Column(name = "preco_medio", nullable = false, precision = 19, scale = 6)
    private BigDecimal precoMedio;

    @Column(name = "preco_atual", precision = 19, scale = 6)
    private BigDecimal precoAtual;

    @Column(name = "valor_bruto_atual", nullable = false, precision = 19, scale = 2)
    private BigDecimal valorBrutoAtual;

    @Column(name = "valor_liquido_estimado", precision = 19, scale = 2)
    private BigDecimal valorLiquidoEstimado;

    @Column(name = "data_referencia", nullable = false)
    private LocalDate dataReferencia;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    @Builder.Default
    private FontePosicaoInvestimento fonte = FontePosicaoInvestimento.MANUAL;
}
