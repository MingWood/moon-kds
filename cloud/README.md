# Moon Cloud (`cloud/server`)

The cloud side of Moon KDS (DESIGN.md §7.4). It is **one more peer** in the shop's sync mesh, with
a durable Postgres log. The shop never depends on it: tablets keep working on the LAN if it is
down, and catch up when it's back (NFR-REL-07).

| What | Where |
|---|---|
| Upload and long-term store: tablets send every event; the cloud acks only what is committed, and tablets prune only what the cloud acked | `PgEventLog`, `kds.events`, `kds.device_cursors` |
| Relay between tablets that can't see each other on the LAN | `/kds/relay` WebSocket (same sync frames as the LAN) |
| Read models for Moonbase, folded by the **same core code** the tablets run | `ReadModel` → `kds.orders`, `order_items`, `ticket_timings`, views `kds.v_*` |
| Device registry, revocation | `kds.devices` (`revoked = true` refuses a tablet) |
| Health for uptime checks | `GET /kds/health` → 200 `{"status":"ok"}`, or 503 if the database is down |
| Internal API for Moonbase (not proxied) | `GET /internal/status` on port 8081, `Authorization: Bearer $KDS_INTERNAL_TOKEN` |
| Square webhook (WS-5) | not yet: `kds.square_orders` exists, the endpoint comes with the Square API path |

## How a tablet logs in

Nginx (and Cloudflare on staging) end TLS, so the LAN's client certificates can't reach the
server. Instead the server sends a random challenge on the WebSocket, and the tablet answers with
its shop certificate and a signature over the challenge with that certificate's key
(`core/net/CloudAuth.kt`). The server checks the certificate was issued by the shop CA, is in date,
and that the device isn't revoked. Only public material crosses the wire.

## History window

The cloud keeps everything forever, but serves a tablet that is behind only the last
`KDS_RELAY_WINDOW_HOURS` (default 36). Older events are below a *floor*, so a new or long-offline
tablet skips them instead of downloading years of history.

## Settings (environment)

| Variable | Required | Meaning |
|---|---|---|
| `KDS_DB_URL` | yes | `jdbc:postgresql://host:5432/database`. Migrations create and use only schema `kds`. |
| `KDS_DB_USER`, `KDS_DB_PASSWORD` | yes | Moon KDS's **own** database user (below). Also `KDS_DB_PASSWORD_FILE`. |
| `KDS_SHOP_CA_PEM` | yes in prod | The shop CA **certificate** (public, PEM). Or `KDS_SHOP_CA_FILE`. |
| `KDS_DEV_SHOP_SEED` | staging only | Trust the test CA that debug builds use, instead of a real shop CA. Never in prod. |
| `KDS_INTERNAL_TOKEN` | no | Enables the internal API. Also `KDS_INTERNAL_TOKEN_FILE`. |
| `KDS_SHOP_ZONE` | no | Shop time zone for business days and display numbers. Default `America/Los_Angeles`. |
| `KDS_RELAY_WINDOW_HOURS` | no | See above. Default 36. |
| `KDS_LOG_LEVEL` | no | Default `INFO`. |

Secrets live where Moonbase prod keeps its own: the box's `.env`, next to the Compose file, never
in the image, the Compose file or GitHub.

## Deploying on a Moonbase box

Staging is running (see *Staging* below, which has its own script). These steps have not been run
against the production box yet.

1. **Database user** (once, by hand, as the database admin). The schema is created by the server's
   first start:
   ```sql
   CREATE ROLE kds LOGIN PASSWORD '…';
   GRANT CREATE ON DATABASE <db> TO kds;      -- lets Flyway create schema kds, owned by kds
   CREATE ROLE kds_reader LOGIN PASSWORD '…'; -- Moonbase's read-only role (§7.4.4)
   ```
   The first migration grants `kds_reader` read access to the `kds.v_*` views if the role exists;
   if it's created later, run
   `GRANT USAGE ON SCHEMA kds TO kds_reader; GRANT SELECT ON kds.v_orders, kds.v_order_items, kds.v_ticket_timings, kds.v_devices TO kds_reader;`
   - **Staging:** the Postgres container already on the staging box. Data there is disposable.
   - **Production:** the production database, in a `kds` schema with this user.
2. **Files:** copy `cloud/deploy/compose.kds.yml` to e.g. `/srv/moon-kds/`, and write `/srv/moon-kds/.env`
   with the settings above (`chmod 600`).
3. **Nginx:** copy `cloud/deploy/nginx-kds.conf` to `/etc/nginx/snippets/moon-kds.conf`, `include` it
   in the Moonbase `server` block, then `nginx -t && systemctl reload nginx`.
4. **Start:**
   ```bash
   cd /srv/moon-kds && docker compose -f compose.kds.yml pull && docker compose -f compose.kds.yml up -d
   ```
   Then `curl -fsS https://<moonbase host>/kds/health`.
5. **Tablets:** build with `-PkdsCloudUrl=wss://<moonbase host>/kds/relay`, or put that URL in
   `cloud.txt` in the app's files. Cloud sync is off until a URL is set.

### Staging (moonbase-dev-env)

Staging has no Nginx or Compose: Moonbase runs under systemd behind CloudFront. `cloud/deploy/staging.py`
sets Moon Cloud up next to it, touching only resources tagged for the dev environment:

```bash
python3 cloud/deploy/staging.py db-setup   # role + database "kds" (Moonbase's database untouched)
python3 cloud/deploy/staging.py deploy     # image for the checked-out commit, as a capped container
python3 cloud/deploy/staging.py expose     # CloudFront /kds/* -> the box, port open to CloudFront only (own security group)
python3 cloud/deploy/staging.py smoke      # two simulated tablets through the public URL
```

The image is built by `.github/workflows/cloud-image.yml` and pushed to
`ghcr.io/mingwood/moon-kds-cloud` (`sha-<hash>`; `latest` on `main`). Pin `KDS_IMAGE` to a sha tag
in `.env` to deploy a specific build; set it back to roll back. Migrations only go forward.

The container is capped at 384 MB of memory and 0.75 CPU (the JVM heap at 192 MB), and idles at
about 130 MB, so it can't starve Moonbase on a small box.

## Building and testing locally

```bash
./gradlew :cloud:server:test
```
The tests start a real Postgres (embedded, no Docker needed) and real tablets that connect over the
WebSocket.

```bash
docker build -f cloud/server/Dockerfile -t moon-kds-cloud .
```
