# Deploy Seguro na Oracle (Tailscale privado + GHCR)

Este kit roda o **Gestão Financeira** na VM Oracle E2.1.Micro (1 OCPU / 952 MiB RAM) em **`https://financeiro.tail45a277.ts.net/`**, **sem abrir nenhuma porta pública** (`funnel` desligado, sem 80/443), preservando `~/app` e o container reserva `sistema-backend`.

---

## 1. Preparação na Oracle (uma única vez)

```bash
mkdir -p ~/financeiro/backups
# Copie os arquivos de infra/oracle/ para ~/financeiro/
cp .env.oracle.example ~/financeiro/.env
chmod 600 ~/financeiro/.env
chmod +x ~/financeiro/deploy-oracle.sh ~/financeiro/backup-db.sh
# Edite ~/financeiro/.env e preencha DB_PASSWORD e JWT_SECRET (openssl rand -base64 48)
```

### Login somente leitura no GHCR (nunca colar o token no repo/chat)
1. No GitHub → **Settings → Developer settings → Personal access tokens → Tokens (classic)** → gere um token com **apenas** o escopo `read:packages`.
2. Na máquina Oracle, faça login via `stdin`:
   ```bash
   echo "SEU_TOKEN_READ_PACKAGES" | docker login ghcr.io -u alexandreDinis --password-stdin
   chmod 600 ~/.docker/config.json
   ```

---

## 2. Subir e ativar Tailscale Serve (apenas tailnet)

```bash
cd ~/financeiro
docker compose -f docker-compose.oracle.yml --env-file .env up -d

# Garante o roteamento privado Tailscale Serve (/ -> tela 3000, /api -> backend 8080)
tailscale serve --bg --set-path / http://127.0.0.1:3000
tailscale serve --bg --set-path /api http://127.0.0.1:8080
tailscale serve status
```

Verificações esperadas:
- `https://financeiro.tail45a277.ts.net/login` → **`200`**
- `https://financeiro.tail45a277.ts.net/api/agente/catalogo` (sem token) → **`403`**

---

## 3. Ativar timers automáticos (Deploy + Backup diário)

```bash
mkdir -p ~/.config/systemd/user
cp ~/financeiro/financeiro-*.service ~/financeiro/financeiro-*.timer ~/.config/systemd/user/
systemctl --user daemon-reload
systemctl --user enable --now financeiro-deploy.timer financeiro-backup.timer
loginctl enable-linger "$USER"

# Conferir timers ativos
systemctl --user list-timers 'financeiro-*'
```

Como o deploy funciona daqui para frente:
1. Você faz merge na `main` no GitHub (`backend` ou `frontend`).
2. O **GitHub Actions** roda os testes unitários (no backend), faz build das imagens (`NEXT_PUBLIC_API_URL=/api` no frontend) e publica no **GHCR privado** (`latest` + `<sha>`).
3. Em até **10 minutos**, o `financeiro-deploy.timer` na Oracle detecta a nova imagem, executa `backup-db.sh`, sobe os containers, valida `/login` (`200`) e `/api/agente/catalogo` (`403`) e **faz rollback automático** se falhar.

---

## 4. Teste de Restauração de Backup (procedimento obrigatório periódico)

Para testar um `.sql.gz` **sem tocar no banco de produção**:

```bash
BACKUP="$(ls -t ~/financeiro/backups/financeiro_*.sql.gz | head -n 1)"
echo "Testando: $BACKUP"
gzip -t "$BACKUP"

# Sobe um container Postgres descartável na memória (sem rede/porta)
docker run -d --rm --name pg_restore_test \
  -e POSTGRES_PASSWORD=tmp_pass \
  -e POSTGRES_DB=restore_test \
  postgres:15-alpine
sleep 8

gunzip -c "$BACKUP" | docker exec -i pg_restore_test psql -v ON_ERROR_STOP=1 -U postgres -d restore_test >/dev/null
docker exec pg_restore_test psql -U postgres -d restore_test -c "SELECT count(*) AS transacoes FROM transacao; SELECT count(*) AS lancamentos FROM lancamento; SELECT count(*) AS contas FROM conta;"
docker stop pg_restore_test
```

Se as contagens baterem com produção e o comando sair com código `0`, o backup está 100% restaurável.

---

## 5. Regras de Ouro na Oracle
- **Nunca** apagar `~/app` nem o container reserva `sistema-backend`.
- **Nunca** ativar `tailscale funnel` nem abrir portas 80/443.
- **Nunca** commitar `.env` nem colar tokens GHCR/Sete no chat.
- A URL da Ponte do Sete na Oracle é `https://financeiro.tail45a277.ts.net/api/agente` (gere um token novo na UI da Oracle e salve apenas no cofre do Sete).
