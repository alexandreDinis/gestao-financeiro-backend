package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.ClasseAtivo;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "ativo_investimento", uniqueConstraints = {
        @UniqueConstraint(name = "uk_ativo_tenant_codigo_classe",
                columnNames = {"tenant_id", "codigo", "classe"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AtivoInvestimento extends TenantEntity {

    @Column(nullable = false, length = 40)
    private String codigo;

    @Column(nullable = false, length = 160)
    private String nome;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private ClasseAtivo classe;

    @Column(nullable = false, length = 10)
    @Builder.Default
    private String moeda = "BRL";

    @Column(length = 120)
    private String emissor;

    @Column(length = 20)
    private String indexador;

    @Column(name = "taxa_contratada", precision = 10, scale = 4)
    private BigDecimal taxaContratada;

    @Column(name = "data_vencimento")
    private LocalDate dataVencimento;

    @Column(length = 40)
    private String liquidez;
}
