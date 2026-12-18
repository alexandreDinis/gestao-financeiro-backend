CREATE TABLE evento_auditoria (
    id BIGSERIAL PRIMARY KEY,
    tenant_id BIGINT NOT NULL REFERENCES tenant(id),
    tipo VARCHAR(50) NOT NULL,
    ator_usuario_id BIGINT,
    origem VARCHAR(25) NOT NULL,
    referencia_tipo VARCHAR(40),
    referencia_id BIGINT,
    detalhe_curto VARCHAR(255),
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    created_by BIGINT,
    deleted_at TIMESTAMP,
    version BIGINT DEFAULT 0
);

CREATE INDEX idx_evento_auditoria_tenant ON evento_auditoria (tenant_id, created_at DESC) WHERE deleted_at IS NULL;
