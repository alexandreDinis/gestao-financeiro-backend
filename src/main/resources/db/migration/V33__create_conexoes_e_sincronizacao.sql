CREATE TABLE conexao_externa (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    provedor VARCHAR(30) NOT NULL,
    item_id_externo VARCHAR(120) NOT NULL,
    instituicao_nome VARCHAR(120) NOT NULL,
    instituicao_logo_url VARCHAR(255),
    status VARCHAR(35) NOT NULL,
    data_corte_inicial DATE,
    consentimento_expira_em TIMESTAMP,
    ultima_sincronizacao_em TIMESTAMP,
    ultimo_erro_codigo VARCHAR(60),
    ultimo_erro_mensagem VARCHAR(255),
    sincronizacao_automatica BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0,
    CONSTRAINT uk_conexao_tenant_provedor_item UNIQUE (tenant_id, provedor, item_id_externo)
);

CREATE INDEX idx_conexao_externa_tenant ON conexao_externa (tenant_id, status) WHERE deleted_at IS NULL;

CREATE TABLE conta_externa_vinculo (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    conexao_id BIGINT NOT NULL REFERENCES conexao_externa(id),
    conta_externa_id VARCHAR(120) NOT NULL,
    tipo VARCHAR(30) NOT NULL,
    nome_externo VARCHAR(150) NOT NULL,
    mascara_numero VARCHAR(30),
    moeda VARCHAR(10) NOT NULL DEFAULT 'BRL',
    conta_interna_id BIGINT REFERENCES conta(id),
    cartao_interno_id BIGINT REFERENCES cartao_credito(id),
    ignorar BOOLEAN NOT NULL DEFAULT FALSE,
    ativo BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0,
    CONSTRAINT uk_vinculo_conexao_conta_ext UNIQUE (conexao_id, conta_externa_id)
);

CREATE INDEX idx_vinculo_tenant_conexao ON conta_externa_vinculo (tenant_id, conexao_id) WHERE deleted_at IS NULL;

CREATE TABLE sincronizacao_execucao (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    conexao_id BIGINT NOT NULL REFERENCES conexao_externa(id),
    inicio_em TIMESTAMP NOT NULL,
    fim_em TIMESTAMP,
    status VARCHAR(25) NOT NULL,
    origem VARCHAR(25) NOT NULL,
    itens_lidos INT NOT NULL DEFAULT 0,
    itens_novos INT NOT NULL DEFAULT 0,
    itens_duplicados INT NOT NULL DEFAULT 0,
    itens_erro INT NOT NULL DEFAULT 0,
    codigo_erro VARCHAR(60),
    mensagem_erro VARCHAR(255),
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0
);

CREATE INDEX idx_sync_exec_tenant_conexao ON sincronizacao_execucao (tenant_id, conexao_id, inicio_em DESC) WHERE deleted_at IS NULL;

CREATE UNIQUE INDEX uk_sync_rodando_por_conexao
    ON sincronizacao_execucao (conexao_id)
    WHERE status = 'RODANDO' AND deleted_at IS NULL;
