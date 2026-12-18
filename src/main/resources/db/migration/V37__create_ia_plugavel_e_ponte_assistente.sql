CREATE TABLE provedor_ia_config (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    provedor VARCHAR(30) NOT NULL,
    modelo VARCHAR(80) NOT NULL,
    base_url VARCHAR(255),
    chave_env_ref VARCHAR(60) NOT NULL,
    ativo BOOLEAN NOT NULL DEFAULT FALSE,
    padrao BOOLEAN NOT NULL DEFAULT FALSE,
    limite_mensal_chamadas INT NOT NULL DEFAULT 100,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0
);

CREATE INDEX idx_provedor_ia_tenant ON provedor_ia_config (tenant_id, padrao) WHERE deleted_at IS NULL;

CREATE TABLE analise_ia (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    tipo VARCHAR(30) NOT NULL,
    referencia_periodo VARCHAR(20),
    pergunta TEXT NOT NULL,
    contexto_resumo TEXT NOT NULL,
    resposta TEXT NOT NULL,
    provedor VARCHAR(30) NOT NULL,
    modelo VARCHAR(80) NOT NULL,
    tokens_entrada INT,
    tokens_saida INT,
    duracao_ms BIGINT,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0
);

CREATE INDEX idx_analise_ia_tenant_data ON analise_ia (tenant_id, created_at DESC) WHERE deleted_at IS NULL;

CREATE TABLE token_assistente (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    nome VARCHAR(100) NOT NULL,
    prefixo_token VARCHAR(20) NOT NULL,
    token_hash VARCHAR(128) NOT NULL UNIQUE,
    escopos VARCHAR(255) NOT NULL,
    ativo BOOLEAN NOT NULL DEFAULT TRUE,
    expira_em TIMESTAMP,
    ultimo_uso_em TIMESTAMP,
    ultimo_ip VARCHAR(64),
    revogado_em TIMESTAMP,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0
);

CREATE INDEX idx_token_assistente_tenant ON token_assistente (tenant_id, ativo) WHERE deleted_at IS NULL;

CREATE TABLE lote_aprovacao_assistente (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    token_assistente_id BIGINT NOT NULL REFERENCES token_assistente(id),
    titulo VARCHAR(160) NOT NULL,
    observacao VARCHAR(500),
    status VARCHAR(30) NOT NULL DEFAULT 'AGUARDANDO_REVISAO',
    total_itens INT NOT NULL DEFAULT 0,
    revisado_em TIMESTAMP,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0
);

CREATE TABLE lote_aprovacao_item (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    lote_id BIGINT NOT NULL REFERENCES lote_aprovacao_assistente(id),
    item_importado_id BIGINT NOT NULL REFERENCES item_importado(id),
    acao_proposta VARCHAR(30) NOT NULL,
    categoria_proposta_id BIGINT REFERENCES categoria(id),
    conta_destino_proposta_id BIGINT REFERENCES conta(id),
    justificativa VARCHAR(255),
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0,
    CONSTRAINT uk_lote_item UNIQUE (lote_id, item_importado_id)
);

ALTER TABLE evento_auditoria
    ADD COLUMN token_assistente_id BIGINT REFERENCES token_assistente(id);
