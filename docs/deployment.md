# Deployment

How the back-end of RouteWise runs on a server: one small virtual machine with Docker. The same `docker-compose.yml`
that runs on a laptop is used; the production overlay `docker-compose.prod.yml` adds HTTPS and closes the API port.

```mermaid
flowchart LR
    App["Android app / browser"] -- "HTTPS 443" --> Caddy
    subgraph Server["Server (Docker Compose)"]
        Caddy["Caddy\ncertificate + reverse proxy"] --> API["API (FastAPI)\n127.0.0.1:8000"]
        API --> DB[("PostgreSQL + PostGIS")]
        Cron["cron: price import, backup"] -.-> DB
    end
    API -- "HTTPS" --> OSRM["Routing engine (OSRM)"]
    Cron -. "download" .-> EC["EC Weekly Oil Bulletin"]
```

| Part | Where |
|---|---|
| Database, setup, API | `docker-compose.yml` (services `db`, `db-init`, `api`) |
| HTTPS and closed API port | `docker-compose.prod.yml`, `deploy/Caddyfile` |
| Price import and backup schedule | `deploy/routewise.cron`, `deploy/backup.sh` |
| Settings | `.env` on the server (never committed; template `.env.example`) |

## 1. The server
Any Linux VM with Docker works. The reference setup: Hetzner Cloud, Ubuntu 24.04, 2 vCPU, 4 GB RAM, 40 GB disk.

- A cloud firewall that lets in **only** TCP 22 (SSH), 80 and 443 (and ICMP). Outbound rules stay empty (all allowed).
- Log in with an SSH key, not with a password.
- Install Docker: `curl -fsSL https://get.docker.com | sh`.
- A 2 GB swap file is a cheap safety net on 4 GB: `fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile`.

## 2. First start
```bash
git clone https://github.com/ShadAre05/RouteWise && cd RouteWise
cp .env.example .env
```
Fill `.env` without showing the secrets (generates random passwords and the signing key):
```bash
for v in PG_SUPERUSER_PASSWORD RW_OWNER_PASSWORD RW_APP_PASSWORD RW_REPORTING_PASSWORD RW_ADMIN_PASSWORD; do
  sed -i "s|^$v=.*|$v=$(openssl rand -hex 24)|" .env
done
sed -i "s|^JWT_SECRET=.*|JWT_SECRET=$(openssl rand -hex 32)|" .env
chmod 600 .env
```
Then add these lines to `.env` (replace the address with the one of your server):
```
OSRM_BASE_URL=http://osrm:5000
OSRM_IMAGE=ghcr.io/project-osrm/osrm-backend:v5.27.1
SITE_ADDRESS=2-31-252-56.sslip.io
COMPOSE_FILE=docker-compose.yml:docker-compose.prod.yml
```
- **`SEED_FLAG` must stay empty.** Otherwise the demo users and demo data are loaded into the production database.
- `SITE_ADDRESS` is a name that points to the server. Without an own domain, `<ip with dashes>.sslip.io` works (it
  resolves to that IP). Caddy gets a free Let's Encrypt certificate for it by itself.
- `COMPOSE_FILE` makes the plain `docker compose ...` commands use the production overlay.

```bash
docker compose up -d --build
docker compose ps                      # db, api, caddy: healthy / running; db-init: Exited (0)
curl https://<SITE_ADDRESS>/health/ready    # {"status":"ready"}
```
API documentation: `https://<SITE_ADDRESS>/docs`. If the passwords in `.env` are changed after the first start, the
database volume has to be recreated (`docker compose down -v`, this deletes the data).

## 3. Fuel prices and backups
```bash
docker compose --profile import run --rm fuel-import       # real prices now
chmod +x deploy/backup.sh
cp deploy/routewise.cron /etc/cron.d/routewise && chmod 644 /etc/cron.d/routewise
```
The cron file runs the price import every morning (a bulletin that is already stored is ignored; a failure is written
to `fuel_import_log` and the old prices stay) and a database backup every night (`backups/`, 14 days are kept). Logs:
`/var/log/routewise-import.log` and `/var/log/routewise-backup.log`. Copy the backups off the server from time to time.

## 4. The routing engine
The trip calculation needs OSRM with map data. Two ways:

- **Public demo server** (`OSRM_BASE_URL=https://router.project-osrm.org`): works without preparation, but it is shared,
  has no availability promise, and is not meant for production use.
- **Own OSRM** (compose profile `routing`, used in production): prepare the map data once, see "Routing engine" in
  [`backend/README.md`](../backend/README.md). The preparation needs much more memory than the running service, so it
  is done on a temporary larger machine and the result is copied to the server. Measured for the eleven countries
  (LT, LV, EE, PL, CZ, SK, DE, DK, AT, HU, SI; 10.9 GB of downloaded `.pbf` files): peak memory 30.0 GB at
  `osrm-extract`, 15.6 GB at `osrm-partition`, 11.6 GB at `osrm-customize`, 17 GB of prepared files, on a 32 GB machine
  (Hetzner CCX33, deleted afterwards). The extraction does not fit in 32 GB of RAM without help: it failed with
  `std::bad_alloc` until a 64 GB swap file was added (`fallocate -l 64G /swapfile && chmod 600 /swapfile && mkswap
  /swapfile && swapon /swapfile`); use a machine with at least 64 GB of RAM or add the swap file. The first extraction
  of the eight countries (without Austria, Hungary and Slovenia) needed less. The running service uses `--mmap on` and fits the 4 GB server (about 1.6 GB of cache after
  the first requests, swap unused). With a cold cache the first long route takes about 7 s, later ones under 0.1 s;
  `deploy/osrm/warmup.sh` warms the cache after a start.
  Steps: `bash deploy/osrm/prepare.sh` on the temporary machine, copy `osrm-data/region.osrm*` to `~/RouteWise/osrm-data/`
  (for example with `rsync`), then `docker compose --profile routing up -d` and `bash deploy/osrm/warmup.sh`.
  After a reboot of the server the containers start by themselves (`restart: unless-stopped`) and the line `@reboot` of
  `deploy/routewise.cron` warms the cache again (log: `/var/log/routewise-warmup.log`); copy the cron file again after
  an update of this repository (section 3).

  **Backup and restore of the map data.** `osrm-data/` (17 GB) is not in Git and exists once, on the server; the
  database backups of section 3 do not contain it. It can always be rebuilt, so losing it costs time, not data:
  1. *Rebuild* (a few hours and a few euros): create a temporary 32 GB machine, add the swap file and run `prepare.sh` as above.
  2. *Snapshot* (fast restore): before the defense take a snapshot of the server in the Hetzner console (Snapshots → Create
     snapshot; billed by the gigabyte per month, delete it with the server afterwards). A new server created from the
     snapshot already has `osrm-data/`, the database and `.env`; only the address has to be moved (floating IP or the
     new `*.sslip.io` address in the app and in `SITE_ADDRESS`).
  3. *Copy to a computer* (optional, needs about 14 GB and a good connection):
     `rsync -avP root@<server>:~/RouteWise/osrm-data/ ./osrm-data-backup/`; to restore, `rsync` it back with the
     arguments reversed and run `docker compose --profile routing up -d` and `bash deploy/osrm/warmup.sh`.
  The file names must stay as they are (`region.osrm*`), and the image version must match the data
  (`OSRM_IMAGE=ghcr.io/project-osrm/osrm-backend:v5.27.1`), otherwise OSRM stops with "Datatype size does not match".

## 5. Updates
```bash
cd ~/RouteWise && git pull && docker compose --profile routing up -d --build
```
The database setup (`db-init`) is idempotent and runs on every start, so new migrations are applied automatically.
`docker compose logs -f api` shows the JSON log lines (every line has the `request_id` that the API returns).

## 6. The Android app against this server
Build with the demo mode off and the HTTPS address (clear-text HTTP is allowed only for `10.0.2.2` and `localhost`):
```bash
./gradlew assembleDebug -PdemoMode=false -PapiBaseUrl=https://<SITE_ADDRESS>/
```

## 7. Security checklist
- Only 22, 80 and 443 are open; the API listens on `127.0.0.1` and is reached through Caddy. Check from outside:
  `curl http://<server ip>:8000/health/ready` must not connect.
- `.env` has the mode `600`, is not in Git, and `SEED_FLAG` is empty.
- Passwords and the JWT key are random and generated on the server.
- Backups contain user data (e-mail addresses, history): keep them private.

## 8. Costs and removal
Hetzner bills by the hour with a monthly cap; a powered-off server is **still billed**. To stop paying, delete the server
(and any volumes or addresses) in the Hetzner console after copying the backups.

## Known limits of this setup
- One server, no replication; a failure means restoring from the last backup.
- The public routing server is shared and may refuse requests; an own OSRM removes this dependency.
- Certificates for an `sslip.io` name depend on that free service; an own domain is more stable.
