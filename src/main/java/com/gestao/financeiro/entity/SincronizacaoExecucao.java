package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.OrigemSync;
import com.gestao.financeiro.entity.enums.StatusSyncExecucao;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDateTime;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "sincronizacao_execucao")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SincronizacaoExecucao extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conexao_id", nullable = false)
    private ConexaoExterna conexao;

    @Column(name = "inicio_em", nullable = false)
    private LocalDateTime inicioEm;

    @Column(name = "fim_em")
    private LocalDateTime fimEm;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private StatusSyncExecucao status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private OrigemSync origem;

    @Column(name = "itens_lidos", nullable = false)
    @Builder.Default
    private Integer itensLidos = 0;

    @Column(name = "itens_novos", nullable = false)
    @Builder.Default
    private Integer itensNovos = 0;

    @Column(name = "itens_duplicados", nullable = false)
    @Builder.Default
    private Integer itensDuplicados = 0;

    @Column(name = "itens_erro", nullable = false)
    @Builder.Default
    private Integer itensErro = 0;

    @Column(name = "codigo_erro", length = 60)
    private String codigoErro;

    @Column(name = "mensagem_erro", length = 255)
    private String mensagemErro;
}
