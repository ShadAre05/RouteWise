# Containerization

Everything about how RouteWise is packed into containers: what is claimed, where it is implemented and how to check it.
The mobile client is a native Android application (Kotlin, Jetpack Compose): it is installed on a phone as an `.apk`, so it has
**no container and no frontend image**. Only the back-end side is containerized.

## 1. Quick start

```bash
git clone https://github.com/ShadAre05/RouteWise.git && cd RouteWise
cp .env.example .env                     # then put your own values into .env (no real secrets are in the repository)
docker compose up -d --build             # database, setup job, API
curl http://localhost:8000/health        # {"status":"ok"...}
open http://localhost:8000/docs          # Swagger UI
```

| Task | Command |
|---|---|
| development (reload, DEBUG logs, debugger on :5678) | `docker compose -f docker-compose.yml -f docker-compose.dev.yml up --build` |
| tests in containers (real PostGIS) | `docker compose -f docker-compose.yml -f docker-compose.test.yml run --rm tests` |
| production (HTTPS, closed ports) | `COMPOSE_FILE=docker-compose.yml:docker-compose.prod.yml` in `.env`, then `docker compose up -d --build` |
| fuel-price import | `docker compose --profile import run --rm fuel-import` |
| own routing engine | `docker compose --profile routing up -d osrm` |
| measure the metrics of section 9 | `bash deploy/measure.sh` (on a test machine) |

A live production instance runs this stack on a Hetzner server: https://2-31-252-56.sslip.io/docs (see `docs/deployment.md`).

## 2. What is claimed → where → how to verify

| Claimed | Where | How to verify |
|---|---|---|
| Separate Dockerfile for the service that is built | `backend/Dockerfile` (the other containers use official images: PostgreSQL/PostGIS, Caddy, OSRM) | `docker compose config --images` lists the images |
| Correct layer order (dependencies before code) | `backend/Dockerfile`: `COPY requirements.txt` → pip install → `COPY app` last | `docker history routewise-backend:1.0`; change a file in `backend/app` and rebuild: the pip layer says `CACHED` |
| Multi-stage build | `backend/Dockerfile`: stages `deps` → `runtime` → `dev` | `grep ^FROM backend/Dockerfile` |
| `.dockerignore` | `backend/.dockerignore` (build context of the API) and `.dockerignore` (root) | the image has no `tests`, `.env`, `.git`: `docker run --rm routewise-backend:1.0 ls -a /srv` |
| No cache and no build tools in the final image | pip cache is a BuildKit cache mount; the virtual environment is copied from stage `deps`; `PYTHONDONTWRITEBYTECODE` | `docker run --rm routewise-backend:1.0 du -sh /root/.cache 2>&1` (does not exist) |
| Settings from environment variables, none hard-coded | `docker-compose.yml` (`environment:`), `.env.example`, `backend/app/core/config.py` | section 6; `grep -rn "password" backend/app` finds no literal values |
| No secrets in images or in Git | `.env` is in `.gitignore`; `.env.example` holds only placeholders; the CI image job uses the built-in `GITHUB_TOKEN` | `git ls-files \| grep -i env`; `docker history --no-trunc routewise-backend:1.0 \| grep -i -E "pass\|secret\|token"` finds nothing |
| Non-root user | `backend/Dockerfile`: `useradd --uid 10001`, `USER appuser`; CI step checks it | `docker compose exec api id` → `uid=10001(appuser)` |
| `EXPOSE`, ports | `backend/Dockerfile` (8000), `docker-compose.yml` | `docker compose ps` |
| `HEALTHCHECK` for the long-running containers | `backend/Dockerfile` (API), `docker-compose.yml` (`db`), `docker-compose.prod.yml` (`caddy`), `docker-compose.yml` (`osrm`) | `docker compose ps` shows `(healthy)` |
| Start order | `depends_on` with `service_healthy` / `service_completed_successfully` | `docker compose up -d` and watch: `db` → `db-init` → `api` → `caddy` |
| Volumes for stateful data | `pgdata` (database), `caddy_data` (certificates) | `docker volume ls`; `docker compose down && docker compose up -d` keeps the data |
| Isolated networks | `docker-compose.yml`: `data` (`internal: true`) and `edge` | `docker network inspect routewise_data --format '{{.Internal}}'` → `true`; the database container has no internet: `docker compose exec db bash -c 'timeout 3 bash -c "</dev/tcp/1.1.1.1/53" && echo REACHABLE \|\| echo no route'` |
| Resource limits | `deploy.resources.limits` on every service in `docker-compose.yml` / prod overlay | `docker stats --no-stream` shows the limit in the MEM column |
| Graceful shutdown | exec-form `CMD` (uvicorn is PID 1), `STOPSIGNAL SIGTERM`, `stop_grace_period` | `time docker compose stop api` finishes in about a second, exit code 0: `docker inspect -f '{{.State.ExitCode}}' $(docker compose ps -aq api)` |
| Restart policies | `restart: unless-stopped` for long-running services, `"no"` for one-shot jobs | `docker inspect -f '{{.HostConfig.RestartPolicy.Name}}' …` |
| Logs to stdout in JSON, rotated | `backend/app/core/logging.py`, `x-logging` in `docker-compose.yml` | `docker compose logs api` shows JSON lines with `request_id`; `docker inspect -f '{{.HostConfig.LogConfig}}' …` |
| Separate configurations dev / test / prod | `docker-compose.dev.yml`, `docker-compose.test.yml`, `docker-compose.prod.yml` (overrides of the base file) | `docker compose -f docker-compose.yml -f <file> config` for each |
| Versioned images, no `latest` in production | `docker-compose.yml` (`routewise-backend:${IMAGE_TAG}`), prod overlay (`caddy:2.10-alpine`), CI tags `1.0.<run>` and the commit hash | `docker compose config --images`; the CI image job in `.github/workflows/backend.yml` |
| One image for API and importer | anchor `x-backend` in `docker-compose.yml` | `docker compose config --images` lists `routewise-backend` once |
| Build pipeline, cache, cleanup of old images | `.github/workflows/backend.yml`: jobs `quality`, `image` (layer cache `type=gha`, deletes old package versions), `compose` | the **Actions** tab of the repository |
| Container metrics (Prometheus format) | `deploy/Caddyfile` (`metrics`) | `docker compose exec caddy wget -qO- http://127.0.0.1:2019/metrics \| head` |
| Debug mode | `docker-compose.dev.yml`: `debugpy` on port 5678, `--reload`, `LOG_LEVEL=DEBUG` | attach a debugger to `localhost:5678` (the port is published on `127.0.0.1` only) |
| HTTPS, no open database port | `docker-compose.prod.yml`, `deploy/Caddyfile`, Hetzner firewall | `nmap` of the server shows only 22, 80, 443; `curl -I https://2-31-252-56.sslip.io/health` |
| Database backups | `deploy/backup.sh`, `deploy/routewise.cron` | `docs/deployment.md`, section "Backups" |

## 3. Architecture

```mermaid
flowchart LR
  phone["Android app"] -->|HTTPS 443| caddy
  subgraph host["Docker host (Hetzner CX23)"]
    subgraph edge["network: edge"]
      caddy["caddy<br/>reverse proxy, TLS"] --> api
      api["api (FastAPI)<br/>routewise-backend"]
      imp["fuel-import (job)<br/>routewise-backend"]
      osrm["osrm (profile routing, used in production)"]
    end
    subgraph data["network: data (internal, no internet)"]
      db[("db<br/>PostgreSQL 16 + PostGIS")]
      init["db-init (one-shot)<br/>postgres:16 client"]
    end
    api --- db
    imp --- db
    init --- db
    api -. routing .-> osrm
  end
  api -. only if OSRM_BASE_URL is changed (demo) .-> pub["router.project-osrm.org"]
  imp -. downloads bulletin .-> ec["European Commission"]
  db --- vol1[("volume pgdata")]
  caddy --- vol2[("volume caddy_data")]
```

The `api` and `fuel-import` containers are on both networks: they are the only ones that can reach the database and the internet.
The database is only on `data`, which has no outbound route.

### Build and delivery pipeline

```mermaid
flowchart LR
  push["git push"] --> q["CI job quality<br/>ruff, Spectral, pip-audit,<br/>tests + 80 % coverage on real PostGIS"]
  q --> img["CI job image<br/>docker buildx, layer cache,<br/>push ghcr.io/…/routewise-api:1.0.N + :sha"]
  img --> clean["delete old image versions<br/>(keep 5)"]
  push --> c["CI job compose<br/>validate 4 compose files,<br/>build, check non-root user"]
  push -. git pull on the server .-> srv["docker compose up -d --build"]
```

## 4. Images

| Image | Purpose | Base and why | Optimizations |
|---|---|---|---|
| `routewise-backend:1.0` (`backend/Dockerfile`, stage `runtime`) | API and importer | `python:3.13-slim`: official Debian-based image without compilers and docs, glibc (all wheels of the dependencies exist for it; Alpine/musl would need compiling). The same Python as in CI | multi-stage (packages installed in a stage that does not ship); pip cache in a BuildKit cache mount; no `.pyc`; requirements layer before code; non-root; no tests/docs/`.git` (`.dockerignore`); one image for two containers |
| `routewise-backend:dev` (stage `dev`) | development and tests only, never deployed | `runtime` + pytest, ruff, debugpy | adds only the dev requirements on top of `runtime` (shared layers) |
| `postgis/postgis:16-3.4` | database | the official PostGIS image of PostgreSQL 16; PostGIS is required for the route geometry. x86_64 only (no arm64 manifest, checked with `docker manifest inspect`) | pinned version; data in a volume |
| `postgres:16` | `db-init` only: runs the setup scripts with `psql` | the same major version as the server, so client and server tools match | the container exits after the job |
| `caddy:2.10-alpine` | HTTPS reverse proxy (production) | Alpine variant of the official image (small, contains `wget` for the health check) | pinned minor version; automatic certificates |
| `ghcr.io/project-osrm/osrm-backend` | own routing engine (profile `routing`; runs in production) | official image of the OSRM project; the version must be the one that prepared the map data (`deploy/osrm/prepare.sh`) | pinned to `v5.27.1` in `docker-compose.yml`; `OSRM_IMAGE` can override it |

Layer-caching strategy (`backend/Dockerfile`): the layers go from the least to the most often changed. `requirements.txt` → virtual
environment (rebuilt only when a dependency changes, about once a week) → application code (changes on every commit, a few
hundred kilobytes). On CI the cache lives between runs (`cache-from/to: type=gha`), locally in the BuildKit cache.
Measured values are in section 9.

## 5. Containers

| Container | Role | Ports | Volumes | Health check | Limits (memory / CPU) | Restart | Stop grace |
|---|---|---|---|---|---|---|---|
| `db` | PostgreSQL + PostGIS | 5432 inside `data` only (published only in dev) | `pgdata` → `/var/lib/postgresql/data` | `pg_isready -h 127.0.0.1` (TCP: the socket answers earlier than the real server) | 1 GB / 1.5 | unless-stopped | 30 s |
| `db-init` | roles, extensions, migrations, reference data; idempotent | – | `./database` read-only | – (one-shot, `service_completed_successfully`) | – | no | – |
| `api` | REST API | 8000 (prod: `127.0.0.1` only) | – (stateless) | `GET /health` every 15 s (Dockerfile) | 512 MB / 1.0 | unless-stopped | 20 s |
| `fuel-import` | downloads and loads the fuel prices; profile `import`, started by cron | – | `./imports` read-only | disabled (job; exit code is the result; the inherited check of port 8000 would only report `unhealthy`) | 256 MB / 0.5 | no | – |
| `osrm` | routing engine; profile `routing` | 5000 (published on `127.0.0.1` only) | `./osrm-data` read-only | a real request (`/nearest`, answer 200 or 400), every 30 s, start period 120 s: the map is read from disk after a reboot | 2 GB / 1.5 (a ceiling: the mmap'd map is page cache and can be dropped) | unless-stopped | default |
| `caddy` | TLS, HTTP→HTTPS, compression, proxy to `api` (prod overlay) | 80, 443, 443/udp | `caddy_data` (certificates), `caddy_config` | admin endpoint `:2019/config/` | 128 MB / 0.5 | unless-stopped | 10 s |

Every container writes its log to stdout/stderr; Docker keeps at most 3 files of 10 MB per container (`json-file`).
The API writes one JSON line per request with a `request_id` (also returned in the `X-Request-ID` header).

## 6. Environment variables

| Variable | Used by | Meaning | Example in `.env.example` |
|---|---|---|---|
| `PG_SUPERUSER`, `PG_SUPERUSER_PASSWORD` | `db`, `db-init` | PostgreSQL administrator (used only for the setup) | `postgres` / placeholder |
| `PGDATABASE` | `db-init`, `api` | database name | `routewise` |
| `RW_OWNER_PASSWORD` | `db-init` | owner of the schema (migrations) | placeholder |
| `RW_APP_PASSWORD` | `db-init`, `api` | role `rw_app` used by the API (no DDL) | placeholder |
| `RW_REPORTING_PASSWORD` | `db-init` | read-only role for reports | placeholder |
| `RW_ADMIN_PASSWORD` | `db-init`, `fuel-import` | role for reference-data management | placeholder |
| `JWT_SECRET` | `api` | signing key of the tokens, ≥ 32 characters | placeholder |
| `OSRM_BASE_URL` | `api` | routing engine URL | `http://osrm:5000` (own OSRM, also in production; the public demo server `https://router.project-osrm.org` works only for tests: it is shared and does not support `exclude=toll`) |
| `LOG_LEVEL` | `api` | `DEBUG` … `ERROR` | `INFO` |
| `API_PORT` | compose | published API port | `8000` |
| `IMAGE_TAG` | compose | tag of the built image | `1.0` |
| `OSRM_IMAGE` | compose | image of the routing engine | `ghcr.io/project-osrm/osrm-backend:v5.27.1` |
| `SEED_FLAG` | `db-init` | `--test-data` loads demo data; **empty in production** | empty |
| `FUEL_BULLETIN_URL` | `fuel-import` | link to the price file | empty |
| `SITE_ADDRESS` | `caddy` | public host name for the certificate | `2-31-252-56.sslip.io` |
| `COMPOSE_FILE` | compose | which files make up the stack | `docker-compose.yml:docker-compose.prod.yml` |

Further API settings with defaults (`OSRM_TIMEOUT_SECONDS`, `ACCESS_TOKEN_TTL_MINUTES`, `REFRESH_TOKEN_TTL_DAYS`, `CORS_ORIGINS`) are in `backend/README.md`.
Secrets are passed as environment variables from the `.env` file of the host (ignored by Git, mode 600 on the server). Docker/Swarm
secrets are not used: the stack runs on one host with Compose, and the application reads configuration from the environment.

## 7. Minimum resources

| | Minimum | Recommended |
|---|---|---|
| Stack without OSRM (db + api [+ caddy]) | 1 vCPU, 1.5 GB RAM, 5 GB disk | 2 vCPU, 4 GB RAM (the production server: Hetzner CX23, 2 vCPU / 4 GB + 2 GB swap) |
| With own OSRM | plus the map of the covered countries; `--mmap on` reads it from disk on demand, so RAM is not needed for all of it | the container limit is 2 GB; swap (2 GB) and the page cache do the rest on the 4 GB server; right after a start the container used 10 MiB (the map is read on demand), the use under load is not measured |

Actual use is in section 9.

## 8. Security restrictions of the criterion → status

| Restriction | Status |
|---|---|
| no secrets in Dockerfile / images / commits | met: only placeholders in `.env.example`; `.env` ignored |
| no `--privileged`, no default passwords | met: none used; passwords are set from `.env`, on the server they are random |
| no root without a reason | met for `api`/`fuel-import` (uid 10001); the official `db` image starts as root only to prepare the data folder and then runs PostgreSQL as `postgres`; the official `caddy` image runs as root (it binds ports 80/443); the OSRM image runs `osrm-routed` as root as well, with the map mounted read-only; not changed, limited by the resource limits and the read-only config mount |
| no `latest` in production | met: pinned tags, including `osrm-backend:v5.27.1` |
| stateful containers have volumes | met |
| no `node_modules`/venv/`.git` in the image | met (`.dockerignore`; the venv is built inside the image at `/opt/venv`, not copied from the host) |
| no runtime package installs | met: all packages are installed at build time |
| signals and exit codes | met: exec-form command, SIGTERM, one-shot jobs exit with a code |
| one process per container | met |
| no `COPY . .` | met: only `requirements.txt` and `app/` are copied |
| no private image in a public registry | the image is pushed to GHCR under the repository (the repository is public; the image contains only the open-source code) |
| no images with known CVEs | `pip-audit` checks the Python packages in CI; the base images are scanned only when the tag is updated: **not automated** |

## 9. Measured metrics

Measured on the Hetzner CX23 server (2 vCPU, 4 GB RAM, Docker 29.10), 2 December 2026.

| Metric | Value |
|---|---|
| Size of `routewise-backend:1.0` (multi-stage) | 304 MB on disk, 71 MB compressed (as stored in a registry) |
| Size of the first single-stage version (`routewise-backend:old`) | 304 MB on disk, 71 MB compressed: **the multi-stage build did not make the image smaller** (the dependencies, not the build tools, are the bulk; the base image `python:3.13-slim` has no compilers to drop) |
| Build time without cache (`docker compose build --no-cache api`) | 36.9 s, of which 22.9 s is installing the Python packages |
| Rebuild with unchanged layers | 2.3 s |
| Rebuild after a code change | only the last layer (`COPY app`) and the export are rebuilt; the packages layer stays cached |
| Cold start of the stack with an empty database, images already built (db → db-init → api healthy) | 41.9 s until the API is `healthy` (an upper bound: includes the 15 s interval of the first health check); `docker compose up -d` itself returned after 15.6 s: database healthy in 11 s, setup job finished in 15 s |
| Memory / CPU at rest | caddy 11.5 MiB / 0.0 %, api 67.8 MiB / 0.2 %, db 21.9 MiB / 0.0 % |
| Stop of the API (SIGTERM) | 0.9 s, exit code 0 |
| `osrm` after `docker compose --profile routing up -d` (14 December 2026) | `healthy` after less than 2 minutes (start period 120 s); memory right after the start 10.4 MiB of the 2 GiB limit, 4 processes |

What the multi-stage build and the cache mount give instead of a smaller image: the pip cache never enters a layer, the packages layer is
rebuilt only when `requirements.txt` changes, and the production image is separated from the `dev` image with the test tools.
Before the change `latest` and two image names for one code base were used; now one versioned image serves the API and the importer.

## 10. When `osrm` is down

- Right after a reboot or a restart `osrm` is `starting` until the map answers a request (up to the 120 s start period); the other containers do not wait for it, because it is an optional profile.
- While it is down or not ready, `POST /trips` cannot get a route: the API logs "routing engine unavailable" and answers **502 `upstream_unavailable`**; the app shows a retry panel and keeps the entered points. Search, history, vehicles and login are not affected.
- `docker compose ps` shows `osrm` as `unhealthy` after three failed checks (about 90 s); `restart: unless-stopped` restarts a crashed process. After a reboot `deploy/osrm/warmup.sh` (cron `@reboot`) waits for the engine and sends a first long route, so that the first user does not wait for the map to be read from disk.
- The health check does not make `api` wait for `osrm` (no `depends_on`): the API itself is healthy without routing, and the failure is reported per request instead of taking the whole API down.

## 11. Limitations

- the frontend is not containerized (native Android application);
- no Docker/Swarm secrets, no centralized log system and no Prometheus server: only the metrics endpoint of the proxy and JSON logs to stdout;
- base images are not scanned for CVEs automatically;
- the `osrm` process runs as root (the map volume is read-only, the port is published on `127.0.0.1` only); its 2 GB limit was checked only at rest (10 MiB after the start), not under load;
- the `postgis/postgis` image has no arm64 variant, so the stack needs an x86_64 host.
