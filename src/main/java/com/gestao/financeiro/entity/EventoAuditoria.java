package com.gestao.financeiro.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

/**
 * Registro de auditoria para eventos sensíveis (conexões, sync, revogação, uso de IA).
 * Regra de segurança: nunca gravar segredos, descrições bancárias ou valores de transações.
 */
@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "evento_auditoria")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EventoAuditoria extends TenantEntity {

    @Column(nullable = false, length = 50)
    private String tipo;

    @Column(name = "ator_usuario_id")
    private Long atorUsuarioId;

    @Column(name = "token_assistente_id")
    private Long tokenAssistenteId;

    @Column(nullable = false, length = 25)
    private String origem;

    @Column(name = "referencia_tipo", length = 40)
    private String referenciaTipo;

    @Column(name = "referencia_id")
    private Long referenciaId;

    @Column(name = "detalhe_curto", length = 255)
    private String detalheCurto;
}
