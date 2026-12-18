package com.gestao.financeiro.entity;

import com.gestao.financeiro.entity.enums.ProvedorIa;
import com.gestao.financeiro.entity.enums.TipoAnaliseIa;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "analise_ia")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AnaliseIa extends TenantEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TipoAnaliseIa tipo;

    @Column(name = "referencia_periodo", length = 20)
    private String referenciaPeriodo;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String pergunta;

    @Column(name = "contexto_resumo", nullable = false, columnDefinition = "TEXT")
    private String contextoResumo;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String resposta;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ProvedorIa provedor;

    @Column(nullable = false, length = 80)
    private String modelo;

    @Column(name = "tokens_entrada")
    private Integer tokensEntrada;

    @Column(name = "tokens_saida")
    private Integer tokensSaida;

    @Column(name = "duracao_ms")
    private Long duracaoMs;
}
