# API contract (draft v1)

Contract between Backend (Spring Boot, `:8080`) and Frontend (Next.js, `NEXT_PUBLIC_API_URL`).
Schema: `V2__domain.sql`. Model: `docs/class-diagram.md`. Change this file in the same PR as the code.

## Conventions

- Base path `/api`, JSON, `camelCase`, UTF-8. Times in **minutes**, distances in **km**, weights in **kg**, volumes in **m³**, water level in **m**.
- IDs are `number` (database ids). `nodeNo` is a user-facing node number, unique per node. The sample dataset uses the
  paper's numbers: depots 0 and 1, communities 2 to 26.
- Nothing is hard-coded. Nodes, modes, scenarios and the relief kit are all data. A fresh database is empty; the
  Chiang Mai case study is loaded on demand (see "Sample data").
- Fuzzy numbers are `{ "low": n, "mid": n, "high": n }` with `low <= mid <= high` (ascending; not "pessimistic/optimistic").
- Requests with an `Accept` header that excludes `application/json` receive an empty `406 Not Acceptable` response.
- Other errors: `{ "status": 400, "error": "VALIDATION_FAILED", "message": "…", "fields": { "alpha": "must be between 0 and 1" } }` (`fields` optional).
  Used codes: `400 VALIDATION_FAILED`, `404 NOT_FOUND`, `409 CONFLICT`, `422 MODEL_INFEASIBLE`, `503 MAP_UNAVAILABLE`.
- Lists are plain arrays (small data); no paging in v1.

## Shared types

```ts
type Fuzzy = { low: number; mid: number; high: number };
type NodeKind = "DEPOT" | "COMMUNITY" | "LAUNCH_POINT"; // LAUNCH_POINT = drone take-off point (paper §5.2 "D")
type ModeCode = string;                 // user-defined, ^[A-Z][A-Z0-9_]*$ (e.g. "TRUCK", "BOAT", "DRONE")
type ModeKind = "ROAD" | "WATER" | "AIR"; // ROAD respects one-way, WATER ignores it, AIR = straight line
type RunStatus = "QUEUED" | "RUNNING" | "OPTIMAL" | "FEASIBLE" | "INFEASIBLE" | "FAILED";

type Node = {
  id: number; nodeNo: number; kind: NodeKind; name: string;
  latitude: number | null; longitude: number | null;
  capacityM3: number | null;            // depots only
};
type TransportMode = {
  id: number; code: ModeCode; name: string; kind: ModeKind; capacityKg: number; speedKmh: Fuzzy;
  minWaterLevelM: number | null; maxWaterLevelM: number | null; totalTimeLimitMin: number | null;
};
type ReliefKit = { id: number; name: string; weightKg: Fuzzy; volumeM3: Fuzzy };
type Scenario = {
  id: number; name: string; description: string | null; sortOrder: number;
  p1StageMinM: number | null; p1StageMaxM: number | null;
  responseTimeCoeff: number; evacuationProportion: Fuzzy;
};
```

## Reference data

| Method | Path | Notes |
| --- | --- | --- |
| GET | `/api/nodes?kind=DEPOT\|COMMUNITY\|LAUNCH_POINT` | `kind` optional |
| POST | `/api/nodes` | body = `Node` without `id`; `capacityM3` required iff `kind=DEPOT`; `409` if `nodeNo` exists. A `LAUNCH_POINT` needs coordinates before it can be used in a run |
| PUT | `/api/nodes/{id}` | full replace |
| PATCH | `/api/nodes/{id}/location` | body `{ latitude, longitude }`; used when a node is dragged or click-placed on the map. Existing OSM links of this node become stale and are marked inaccessible until recomputed or edited |
| DELETE | `/api/nodes/{id}` | `409` if referenced by links, scenarios or trips |
| GET | `/api/modes` | list `TransportMode` |
| POST | `/api/modes` | body = `TransportMode` without `id`; `409` if `code` exists |
| PUT | `/api/modes/{id}` | full replace (code, kind, capacity, speed, water-level limits, time budget) |
| DELETE | `/api/modes/{id}` | `409` if used by road links or trips |
| GET | `/api/relief-kit` | the `ReliefKit`; `404` if not set yet |
| PUT | `/api/relief-kit` | create or replace (only one kit exists) |
| GET | `/api/scenarios` | list `Scenario`, ordered by `sortOrder`, then `name` |
| POST | `/api/scenarios` | body = `Scenario` without `id`; `409` if `name` exists |
| POST | `/api/scenarios/{id}/copy` | body `{ name }`; copies the scenario, its communities and its scenario-specific road links (e.g. build a "worst case" from Scenario 5, paper §5.3) |
| PUT | `/api/scenarios/{id}` | full replace |
| DELETE | `/api/scenarios/{id}` | deletes its communities and scenario-specific links; `409` if it has solver runs |

## Scenario data

```ts
type ScenarioCommunity = {
  nodeId: number; nodeNo: number; name: string;
  households: number; waterLevelM: number;
  accessibleModes: ModeCode[];          // derived by backend from waterLevelM and mode limits
};
```

| Method | Path | Notes |
| --- | --- | --- |
| GET | `/api/scenarios/{id}/communities` | affected communities of the scenario |
| GET | `/api/scenarios/{id}/nodes` | map points assigned to a Planner scenario, or the shared reference nodes for legacy scenarios |
| GET | `/api/scenarios/{id}/flood-extent` | local GeoJSON footprint connected to rivers, canals or lakes, estimated from community water depths and FABDEM bare-earth terrain tiles covering Thailand. The FeatureCollection includes `status` (`ESTIMATED`; `NO_ANCHORS` when no located community has water above 0 m; `NO_TERRAIN` when no installed tile covers them; or `NO_CONNECTED_FLOOD`), `anchorCount`, `waterSurfaceM` (median of anchor elevations, EGM2008), `supportRadiusM`, and `touchesModelEdge` |
| PUT | `/api/scenarios/{id}/communities` | replace the whole list: `[{ nodeId, households, waterLevelM }]` |
| POST | `/api/scenario-communities/import` | `multipart/form-data` CSV `scenarioName,nodeNo,name,latitude,longitude,households,waterLevelM` (template in `docs/data/`); the scenario must exist (error row otherwise); creates missing community nodes; returns `{ created, updated, errors[] }` like road-link import |
| GET | `/api/scenarios/{id}/demand?alpha=0.5` | demand preview: `[{ nodeId, nodeNo, name, households, kits }]`, `kits = ceil(households × (1 − evacuation))` using the crisp form at `alpha` (paper Eq. 27) |

Each flood extent feature is a `MultiPolygon` with an inclusive `properties.minDepthM` and, for
the two shallower bands, an exclusive `properties.maxDepthM`. The band minima are 0, 0.5, and
1 m. Bands with no geometry are omitted.

## Road network

```ts
type RoadLink = {
  id: number; fromNodeId: number; toNodeId: number; modeId: number;
  scenarioId: number | null;            // null = all scenarios
  distanceKm: number; accessible: boolean;
  source: "OSM" | "CSV" | "MANUAL";
  geometry: string | null;              // encoded polyline (precision 5); null = draw a straight line
};
type ComputeLinksRequest = {
  modes?: ModeCode[];                   // default: all modes of kind ROAD or WATER (AIR needs no road data)
  overwrite?: boolean;                  // default false: keep CSV/MANUAL rows, replace only OSM rows
};
type ComputeLinksResult = {
  created: number; updated: number; skipped: number;
  missingCoordinates: { nodeId: number; nodeNo: number }[];   // nodes left out (no lat/lon)
  unreachable: { fromNodeNo: number; toNodeNo: number; mode: ModeCode }[];
};
```

| Method | Path | Notes |
| --- | --- | --- |
| GET | `/api/road-links?modeId=&scenarioId=` | both filters optional |
| POST | `/api/road-links` | `409` on duplicate (from, to, mode, scenario) |
| PUT | `/api/road-links/{id}` | |
| DELETE | `/api/road-links/{id}` | |
| POST | `/api/road-links/compute` | body `ComputeLinksRequest`; computes all-pairs links from OSM for nodes with coordinates (synchronous, seconds for ~27 nodes); returns `ComputeLinksResult`; `503 MAP_UNAVAILABLE` if no OSM extract is configured. Never touches scenario-specific rows |
| POST | `/api/road-links/import` | `multipart/form-data` CSV `fromNodeNo,toNodeNo,mode,scenarioName,distanceKm,accessible` (`mode` = mode code; empty `scenarioName` = all scenarios); rows get `source=CSV`; returns `{ "created": n, "updated": n, "errors": [{ "line": n, "message": "…" }] }` |

## Solving

The Planner creates a scenario and submits its MILP run in one transaction using
`POST /api/runs/planner`. The body includes `name`, `alpha`, `evacuationPercent`
and `points` (up to 50). Each point includes `kind`, `name`, `latitude` and
`longitude`. Depots require `capacityM3`, and districts require `households`
and `waterLevelM`. At least one depot and one district are required. A located
launch point enables the configured AIR modes for Planner scenarios.

A scenario created this way can be edited or deleted from the Planner:

- `GET /api/runs/planner/{scenarioId}` returns `{ scenarioId, name, evacuationPercent, points }`
  in the same point shape. Scenarios without Planner points (sample and legacy data) return `404`.
- `PUT /api/runs/planner/{scenarioId}` takes the same body as `POST`, replaces the scenario's
  points, links and communities, deletes its earlier runs, and submits a new MILP run (`202`).
  A failed request leaves the scenario unchanged.
- `DELETE /api/runs/planner/{scenarioId}` deletes the scenario with its points and runs (`204`),
  cancelling any queued or running solve. `DELETE /api/scenarios/{id}` still returns `409` while runs exist.

The backend computes scenario-specific road and water links using the configured
OpenStreetMap extract. It uses the existing transport modes and relief kit, with
Chiang Mai sample parameters for an empty catalog. On success it returns the
queued run with HTTP 202. Validation, routing or run submission errors roll back
the scenario, points and links.

```ts
type SolveRequest = {
  scenarioId: number;
  alpha: number;                        // feasibility degree, 0..1 (paper uses 0.5)
  solver: "MILP" | "GREEDY";
  timeLimitS?: number;                  // default 300; MILP only
  modes?: ModeCode[];                   // default: all modes of kind ROAD or WATER; add an AIR mode (drone) explicitly
  maxTrips?: number;                    // |K|: trip slots per mode, shared by all depots (paper set K); default 50
};
type RunSummary = {
  id: number; scenarioId: number; solver: string; alpha: number; timeLimitS: number | null;
  modes: ModeCode[]; maxTrips: number;
  status: RunStatus; message: string | null;    // message explains INFEASIBLE / FAILED
  objectiveMin: number | null; bestBoundMin: number | null; runtimeS: number | null;
  createdAt: string;                    // ISO-8601
  totalTrips: number | null;
};
type Stop = { seq: number; nodeId: number; nodeNo: number; name: string; deliveredUnits: number };
type Trip = {
  id: number; tripNo: number; originId: number; originNodeNo: number; mode: ModeCode;
  loadUnits: number; durationMin: number; stops: Stop[];   // route = origin, stops…, origin
  // origin = a depot for ROAD/WATER modes, a launch point for AIR modes
};
type RunDetail = RunSummary & { trips: Trip[]; durationByMode: Record<ModeCode, number> };
```

| Method | Path | Notes |
| --- | --- | --- |
| POST | `/api/runs` | body `SolveRequest`; **async**, returns `202` + `RunSummary` with `status=QUEUED` |
| GET | `/api/runs?scenarioId=` | list `RunSummary`, newest first |
| GET | `/api/runs/{id}` | `RunDetail`; poll every 2 s while `status` is `QUEUED` or `RUNNING` |
| DELETE | `/api/runs/{id}` | removes run and its trips; cancels if running |
| GET | `/api/runs/{id}/geojson` | GeoJSON `FeatureCollection` for the map. Each trip with sufficient shape or coordinate data has a `LineString` (encoded link geometry or straight segments), with `{ tripId, tripNo, mode, originNodeNo, loadUnits, durationMin }`. Each located visited node has a `Point` with `{ nodeNo, name, deliveredUnits }`. Coordinates are `[lon, lat]` (GeoJSON order) |

Rules:
- `POST /api/runs` returns `422 MODEL_INFEASIBLE` immediately if some community has no accessible mode/path, with `message` naming it.
- An AIR mode in `modes` needs at least one `LAUNCH_POINT` with coordinates, otherwise `422 MODEL_INFEASIBLE`. Every
  launch point may be used; move or delete launch points to change that.
- `status` after finish: `OPTIMAL` (proved), `FEASIBLE` (MILP incumbent with a bound, stopped at the 2% gap or the time limit, or a complete greedy plan), `INFEASIBLE`, or `FAILED`.
- Up to half the CPU cores (1–4) run at once, so a long MILP does not block short ones; extra `POST` calls stay `QUEUED` until a worker is free.
- A finished run keeps its result even if scenario data is edited later (results are not recomputed).

## Sample data

Fresh databases are empty (Flyway creates tables only). The paper's case study is an optional dataset:

| Method | Path | Notes |
| --- | --- | --- |
| GET | `/api/sample-data` | Lists the only dataset, the `chiang-mai-2024` case study, with `id`, `name`, and `description` |
| POST | `/api/sample-data/{id}` | body `{ replace?: boolean }`. If any domain data exists: `409` unless `replace=true`, which first deletes all nodes, modes, kit, scenarios, links and runs. When an OSM extract is configured, it then computes TRUCK and BOAT links from OSM (as `POST /api/road-links/compute`). Runs in one transaction. Returns `{ nodes, modes, scenarios, scenarioCommunities, roadLinks }` counts |

The scripts live in `apps/backend/src/main/resources/sample-data/`. See the [API demo walkthrough](api-demo.md) for a runnable example. Frontend: show "Load sample data"
in the empty state of the nodes/scenarios pages.

## Health

`GET /actuator/health` (already enabled).

## Frontend build order (works against mock data first)

1. Reference data pages (nodes, modes, kit, scenarios): list + create/edit/delete, "Load sample data" when empty.
2. Map page (Leaflet + react-leaflet, OSM tiles, attribution "© OpenStreetMap contributors"): show depots/communities,
   click-to-place or drag a node → `PATCH /api/nodes/{id}/location`, button "Recompute distances" → `POST /api/road-links/compute`.
3. Scenario editor (communities, demand preview); colour communities on the map by water level / accessible mode.
4. Road-network table and CSV import (mark flooded bridges per scenario here).
5. Run form → run detail: trips table + route map from `GET /api/runs/{id}/geojson`, one colour per mode.

## Decisions

- Drone launch points are `LAUNCH_POINT` nodes managed by the user (create, place on the map, delete). AIR trips start
  and end at one; to launch from a depot, place a launch point at the depot's coordinates.
- No authentication or login.
- Results of a run reference modes/scenario by id; deleting them is blocked (`409`) while runs exist. Delete runs first.
