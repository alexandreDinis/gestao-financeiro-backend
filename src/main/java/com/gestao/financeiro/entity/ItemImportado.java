package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.*;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "item_importado", uniqueConstraints = {
        @UniqueConstraint(name = "uk_item_tenant_provedor_ext",
                columnNames = {"tenant_id", "provedor", "id_externo"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ItemImportado extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conexao_id")
    private ConexaoExterna conexao;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vinculo_id")
    private ContaExternaVinculo vinculo;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conta_destino_importacao_id")
    private Conta contaDestinoImportacao;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cartao_destino_importacao_id")
    private CartaoCredito cartaoDestinoImportacao;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ProvedorConexao provedor;

    @Column(name = "id_externo", nullable = false, length = 160)
    private String idExterno;

    @Column(name = "hash_conteudo", nullable = false, length = 64)
    private String hashConteudo;

    @Column(name = "data_original", nullable = false)
    private LocalDate dataOriginal;

    @Column(name = "data_final")
    private LocalDate dataFinal;

    @Column(name = "descricao_original", nullable = false, length = 255)
    private String descricaoOriginal;

    @Column(name = "descricao_final", length = 255)
    private String descricaoFinal;

    @Column(name = "valor_original", nullable = false, precision = 19, scale = 2)
    private BigDecimal valorOriginal;

    @Column(name = "valor_final", precision = 19, scale = 2)
    private BigDecimal valorFinal;

    @Enumerated(EnumType.STRING)
    @Column(name = "tipo_movimento", nullable = false, length = 25)
    @Builder.Default
    private TipoMovimentoImportado tipoMovimento = TipoMovimentoImportado.OUTRO;

    @Column(name = "parcela_atual")
    private Integer parcelaAtual;

    @Column(name = "total_parcelas")
    private Integer totalParcelas;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private StatusItemImportado status = StatusItemImportado.PENDENTE;

    @Enumerated(EnumType.STRING)
    @Column(name = "acao_sugerida", length = 30)
    @Builder.Default
    private AcaoStaging acaoSugerida = AcaoStaging.CATEGORIZAR;

    @Enumerated(EnumType.STRING)
    @Column(name = "origem_sugestao", length = 25)
    private OrigemSugestaoStaging origemSugestao;

    @Column(name = "justificativa_sugestao", length = 255)
    private String justificativaSugestao;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "categoria_sugerida_id")
    private Categoria categoriaSugerida;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conta_destino_sugerida_id")
    private Conta contaDestinoSugerida;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "regra_aplicada_id")
    private RegraCategorizacao regraAplicada;

    @Enumerated(EnumType.STRING)
    @Column(name = "match_sugerido_tipo", length = 30)
    private TipoMatchStaging matchSugeridoTipo;

    @Column(name = "match_sugerido_id")
    private Long matchSugeridoId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "categoria_id")
    private Categoria categoria;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "transacao_id")
    private Transacao transacao;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parcela_id")
    private Parcela parcela;

    @Column(name = "payload_resumo", columnDefinition = "TEXT")
    private String payloadResumo;
}
