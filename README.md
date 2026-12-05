# OOP Project

Monorepo: Next.js frontend + Spring Boot backend + PostgreSQL.

| Part     | Path            | Stack                                         | Port |
| -------- | --------------- | --------------------------------------------- | ---- |
| Frontend | `apps/frontend` | Next.js, TypeScript, Tailwind, shadcn/ui      | 3000 |
| Backend  | `apps/backend`  | Spring Boot 4, Java 25, Maven, JPA, Flyway    | 8080 |
| Database | `docker-compose.yml` | PostgreSQL 17                            | 5432 |

## Getting started

Requires Docker, JDK 25 or newer, and Node.js 24+.

```bash
cp .env.example .env
docker compose up -d
```

```bash
# Backend  → http://localhost:8080/actuator/health
cd apps/backend
./mvnw spring-boot:run
```

On Windows, point `JAVA_HOME` at the JDK installation directory before running Maven. These PowerShell commands use an OpenJDK 27 installation under `.jdks`. Run them from `apps/backend`.

```powershell
$env:JAVA_HOME = "$env:USERPROFILE\.jdks\openjdk-27"
.\mvnw.cmd -v
.\mvnw.cmd spring-boot:run
```

```bash
# Frontend → http://localhost:3000
cd apps/frontend
cp .env.example .env.local
npm install
npm run dev
```

## Configuration

| Variable               | Used by  | Default                                 |
| ---------------------- | -------- | --------------------------------------- |
| `POSTGRES_*`           | Database and backend | See `.env.example` |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Backend overrides | Uses the Compose port, database name and credentials from `.env` |
| `CORS_ALLOWED_ORIGINS` | Backend  | `http://localhost:3000`                 |
| `NEXT_PUBLIC_API_URL`  | Frontend | `http://localhost:8080`                 |
| `OSM_PBF_PATH`         | Backend  | Unset. Absolute path to an OpenStreetMap extract |
| `OSM_GRAPH_DIR`        | Backend  | `target/osm-graph` relative to the backend |
| `FLOOD_TILES_DIR`      | Backend  | `../../data/flood-tiles` relative to the backend. FABDEM terrain tiles for flood maps; build them with [these steps](docs/references.md#terrain-tiles) |

## Try the backend

The demo data is the paper's Chiang Mai case study. The [API demo walkthrough](docs/api-demo.md) shows the full flow.

1. Load the Chiang Mai case study with `POST /api/sample-data/chiang-mai-2024` and an empty JSON object, or press "Load demo data" in the frontend.
2. Check the seeded demand with `GET /api/scenarios/{id}/demand?alpha=0.5`. Scenarios 1–3 total 151, 1012 and 1361 kits.
3. The seed includes approximate node coordinates and drone launch point D. With `OSM_PBF_PATH` set, loading computes road and water links from OSM so routes follow the streets. Without it, add directed links by CSV or API, or call `POST /api/road-links/compute` once an extract is configured.
4. Submit a `GREEDY` or `MILP` run with `POST /api/runs`. Poll `/api/runs/{id}` and fetch `/api/runs/{id}/geojson` for the map.

See the [API contract](docs/api.md), [solver specification](docs/solver-spec.md) and [paper reference](docs/references.md). The seed includes complete community data for scenarios 1–3 and partial data for scenarios 4–5. Reproducing the paper's travel times also requires the original routes and distances. OSM-derived paths use road data provided by [OpenStreetMap contributors](https://www.openstreetmap.org/copyright).

Run the backend tests with `./mvnw test` from `apps/backend` (`.\mvnw.cmd test` in PowerShell). The API integration test uses the configured PostgreSQL server and creates its own temporary schema. The test database user needs permission to create schemas.
