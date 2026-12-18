package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.StatusLoteAssistente;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDateTime;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "lote_aprovacao_assistente")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LoteAprovacaoAssistente extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "token_assistente_id", nullable = false)
    private TokenAssistente tokenAssistente;

    @Column(nullable = false, length = 160)
    private String titulo;

    @Column(length = 500)
    private String observacao;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    @Builder.Default
    private StatusLoteAssistente status = StatusLoteAssistente.AGUARDANDO_REVISAO;

    @Column(name = "total_itens", nullable = false)
    @Builder.Default
    private Integer totalItens = 0;

    @Column(name = "revisado_em")
    private LocalDateTime revisadoEm;
}
