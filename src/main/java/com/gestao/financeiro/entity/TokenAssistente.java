package com.gestao.financeiro.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDateTime;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "token_assistente")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TokenAssistente extends TenantEntity {

    @Column(nullable = false, length = 100)
    private String nome;

    @Column(name = "prefixo_token", nullable = false, length = 20)
    private String prefixoToken;

    @Column(name = "token_hash", nullable = false, unique = true, length = 128)
    private String tokenHash;

    @Column(nullable = false, length = 255)
    private String escopos;

    @Column(nullable = false)
    @Builder.Default
    private Boolean ativo = true;

    @Column(name = "expira_em")
    private LocalDateTime expiraEm;

    @Column(name = "ultimo_uso_em")
    private LocalDateTime ultimoUsoEm;

    @Column(name = "ultimo_ip", length = 64)
    private String ultimoIp;

    @Column(name = "revogado_em")
    private LocalDateTime revogadoEm;

    public boolean isValidoAgora() {
        if (!Boolean.TRUE.equals(ativo) || revogadoEm != null) return false;
        return expiraEm == null || expiraEm.isAfter(LocalDateTime.now());
    }
}
