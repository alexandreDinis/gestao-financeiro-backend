CREATE TABLE regra_categorizacao (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    padrao_descricao VARCHAR(160) NOT NULL,
    tipo_correspondencia VARCHAR(20) NOT NULL,
    direcao VARCHAR(15),
    vinculo_id BIGINT REFERENCES conta_externa_vinculo(id),
    acao_sugerida VARCHAR(30) NOT NULL DEFAULT 'CATEGORIZAR',
    categoria_id BIGINT REFERENCES categoria(id),
    conta_destino_padrao_id BIGINT REFERENCES conta(id),
    prioridade INT NOT NULL DEFAULT 0,
    vezes_aplicada INT NOT NULL DEFAULT 0,
    ativa BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0
);

CREATE INDEX idx_regra_cat_tenant_ativa ON regra_categorizacao (tenant_id, ativa, prioridade DESC) WHERE deleted_at IS NULL;

CREATE TABLE item_importado (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    conexao_id BIGINT REFERENCES conexao_externa(id),
    vinculo_id BIGINT REFERENCES conta_externa_vinculo(id),
    conta_destino_importacao_id BIGINT REFERENCES conta(id),
    cartao_destino_importacao_id BIGINT REFERENCES cartao_credito(id),
    provedor VARCHAR(30) NOT NULL,
    id_externo VARCHAR(160) NOT NULL,
    hash_conteudo VARCHAR(64) NOT NULL,
    data_original DATE NOT NULL,
    data_final DATE,
    descricao_original VARCHAR(255) NOT NULL,
    descricao_final VARCHAR(255),
    valor_original NUMERIC(19,2) NOT NULL,
    valor_final NUMERIC(19,2),
    tipo_movimento VARCHAR(25) NOT NULL,
    parcela_atual INT,
    total_parcelas INT,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDENTE',
    acao_sugerida VARCHAR(30) DEFAULT 'CATEGORIZAR',
    origem_sugestao VARCHAR(25),
    justificativa_sugestao VARCHAR(255),
    categoria_sugerida_id BIGINT REFERENCES categoria(id),
    conta_destino_sugerida_id BIGINT REFERENCES conta(id),
    regra_aplicada_id BIGINT REFERENCES regra_categorizacao(id),
    match_sugerido_tipo VARCHAR(30),
    match_sugerido_id BIGINT,
    categoria_id BIGINT REFERENCES categoria(id),
    transacao_id BIGINT REFERENCES transacao(id),
    parcela_id BIGINT REFERENCES parcela(id),
    payload_resumo TEXT,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0,
    CONSTRAINT uk_item_tenant_provedor_ext UNIQUE (tenant_id, provedor, id_externo)
);

CREATE INDEX idx_item_importado_tenant_status ON item_importado (tenant_id, status, data_original DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_item_importado_tenant_hash ON item_importado (tenant_id, hash_conteudo) WHERE deleted_at IS NULL;
