package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.TipoMovimentacaoInvestimento;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "movimentacao_investimento")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MovimentacaoInvestimento extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ativo_id", nullable = false)
    private AtivoInvestimento ativo;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conta_investimento_id", nullable = false)
    private Conta contaInvestimento;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private TipoMovimentacaoInvestimento tipo;

    @Column(nullable = false)
    private LocalDate data;

    @Column(precision = 19, scale = 8)
    private BigDecimal quantidade;

    @Column(name = "preco_unitario", precision = 19, scale = 6)
    private BigDecimal precoUnitario;

    @Column(name = "valor_total", nullable = false, precision = 19, scale = 2)
    private BigDecimal valorTotal;

    @Column(name = "id_externo", length = 160)
    private String idExterno;

    @Column(nullable = false, length = 20)
    @Builder.Default
    private String status = "APROVADO";

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "transacao_caixa_id")
    private Transacao transacaoCaixa;
}
