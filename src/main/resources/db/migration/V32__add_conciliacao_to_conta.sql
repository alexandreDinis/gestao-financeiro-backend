ALTER TABLE conta
    ADD COLUMN IF NOT EXISTS data_ultima_conciliacao DATE,
    ADD COLUMN IF NOT EXISTS nota_ultima_conciliacao VARCHAR(255);
