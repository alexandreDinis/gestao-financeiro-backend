package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.ProvedorIa;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "provedor_ia_config")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProvedorIaConfig extends TenantEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ProvedorIa provedor;

    @Column(nullable = false, length = 80)
    private String modelo;

    @Column(name = "base_url", length = 255)
    private String baseUrl;

    @Column(name = "chave_env_ref", nullable = false, length = 60)
    private String chaveEnvRef;

    @Column(nullable = false)
    @Builder.Default
    private Boolean ativo = true;

    @Column(nullable = false)
    @Builder.Default
    private Boolean padrao = true;

    @Column(name = "limite_mensal_chamadas", nullable = false)
    @Builder.Default
    private Integer limiteMensalChamadas = 100;
}
