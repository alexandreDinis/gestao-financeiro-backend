package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.ProvedorConexao;
import com.gestao.financeiro.entity.enums.StatusConexao;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "conexao_externa", uniqueConstraints = {
        @UniqueConstraint(name = "uk_conexao_tenant_provedor_item",
                columnNames = {"tenant_id", "provedor", "item_id_externo"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ConexaoExterna extends TenantEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ProvedorConexao provedor;

    @Column(name = "item_id_externo", nullable = false, length = 120)
    private String itemIdExterno;

    @Column(name = "instituicao_nome", nullable = false, length = 120)
    private String instituicaoNome;

    @Column(name = "instituicao_logo_url", length = 255)
    private String instituicaoLogoUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 35)
    @Builder.Default
    private StatusConexao status = StatusConexao.AGUARDANDO_AUTORIZACAO;

    @Column(name = "data_corte_inicial")
    private LocalDate dataCorteInicial;

    @Column(name = "consentimento_expira_em")
    private LocalDateTime consentimentoExpiraEm;

    @Column(name = "ultima_sincronizacao_em")
    private LocalDateTime ultimaSincronizacaoEm;

    @Column(name = "ultimo_erro_codigo", length = 60)
    private String ultimoErroCodigo;

    @Column(name = "ultimo_erro_mensagem", length = 255)
    private String ultimoErroMensagem;

    @Column(name = "sincronizacao_automatica", nullable = false)
    @Builder.Default
    private Boolean sincronizacaoAutomatica = true;
}
