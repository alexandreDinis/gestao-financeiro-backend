CREATE TABLE ativo_investimento (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    codigo VARCHAR(40) NOT NULL,
    nome VARCHAR(160) NOT NULL,
    classe VARCHAR(25) NOT NULL,
    moeda VARCHAR(10) NOT NULL DEFAULT 'BRL',
    emissor VARCHAR(120),
    indexador VARCHAR(20),
    taxa_contratada NUMERIC(10,4),
    data_vencimento DATE,
    liquidez VARCHAR(40),
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0,
    CONSTRAINT uk_ativo_tenant_codigo_classe UNIQUE (tenant_id, codigo, classe)
);

CREATE INDEX idx_ativo_inv_tenant_classe ON ativo_investimento (tenant_id, classe) WHERE deleted_at IS NULL;

CREATE TABLE posicao_investimento (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    ativo_id BIGINT NOT NULL REFERENCES ativo_investimento(id),
    conta_investimento_id BIGINT NOT NULL REFERENCES conta(id),
    vinculo_id BIGINT REFERENCES conta_externa_vinculo(id),
    quantidade NUMERIC(19,8) NOT NULL,
    preco_medio NUMERIC(19,6) NOT NULL,
    preco_atual NUMERIC(19,6),
    valor_bruto_atual NUMERIC(19,2) NOT NULL,
    valor_liquido_estimado NUMERIC(19,2),
    data_referencia DATE NOT NULL,
    fonte VARCHAR(25) NOT NULL,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0,
    CONSTRAINT uk_posicao_snapshot UNIQUE (tenant_id, ativo_id, conta_investimento_id, data_referencia, fonte)
);

CREATE INDEX idx_posicao_inv_tenant_data ON posicao_investimento (tenant_id, data_referencia DESC) WHERE deleted_at IS NULL;

CREATE TABLE movimentacao_investimento (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    ativo_id BIGINT NOT NULL REFERENCES ativo_investimento(id),
    conta_investimento_id BIGINT NOT NULL REFERENCES conta(id),
    tipo VARCHAR(25) NOT NULL,
    data DATE NOT NULL,
    quantidade NUMERIC(19,8),
    preco_unitario NUMERIC(19,6),
    valor_total NUMERIC(19,2) NOT NULL,
    id_externo VARCHAR(160),
    status VARCHAR(20) NOT NULL DEFAULT 'APROVADO',
    transacao_caixa_id BIGINT REFERENCES transacao(id),
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0
);

CREATE UNIQUE INDEX uk_mov_inv_tenant_ext
    ON movimentacao_investimento (tenant_id, id_externo)
    WHERE id_externo IS NOT NULL AND deleted_at IS NULL;

CREATE INDEX idx_mov_inv_tenant_data ON movimentacao_investimento (tenant_id, data DESC) WHERE deleted_at IS NULL;

ALTER TABLE meta_financeira
    ADD COLUMN tipo_meta VARCHAR(35) NOT NULL DEFAULT 'LIVRE',
    ADD COLUMN vincular_saldo_investimentos BOOLEAN NOT NULL DEFAULT FALSE;
