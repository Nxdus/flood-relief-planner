# Class diagram (draft v2, based on docs/14-812-25.pdf)

Model: fuzzy scenario-based multi-depot, multi-trip, multimodal VRP with split delivery for last-mile flood relief
(Phutthanawong et al., EASR 2026;53(4)). Objective: minimise total transportation time per scenario.
Fuzzy parameters (speed, kit weight/volume, evacuation proportion) are triangular numbers stored ascending
`(low, mid, high)` and are turned into a crisp model for a chosen feasibility degree α (Jiménez method, paper §3).
The paper uses one crisp formula for every constrained parameter: `α·E2 + (1−α)·E1`, with values in ascending order.
Objective times use EV. Travel time is the reciprocal of speed, so its order flips: `time = (d/high, d/mid, d/low)`.
Full model: `solver-spec.md`.

```mermaid
classDiagram
    direction LR

    class FuzzyTriangular {
        <<value object>>
        -double low
        -double mid
        -double high
        +expectedValue() double
        +expectedInterval() Interval
        +crispAt(double alpha) double
    }

    class Node {
        <<abstract>>
        #Long id
        #int nodeNo
        #String name
        #Double latitude
        #Double longitude
    }
    class Depot {
        -double capacityM3
    }
    class Community
    class LaunchPoint
    Node <|-- LaunchPoint
    Node <|-- Depot
    Node <|-- Community

    class TransportMode {
        -String code
        -String name
        -ModeKind kind
        -double capacityKg
        -FuzzyTriangular speedKmh
        -Double minWaterLevelM
        -Double maxWaterLevelM
        -Double totalTimeLimitMin
        +canServe(double waterLevelM) boolean
    }
    class ReliefKit {
        -FuzzyTriangular weightKg
        -FuzzyTriangular volumeM3
    }
    class Scenario {
        -String name
        -String description
        -int sortOrder
        -double responseTimeCoeff
        -FuzzyTriangular evacuationProportion
        +demandOf(Community c, double alpha) int
    }
    class ScenarioCommunity {
        -int households
        -double waterLevelM
    }
    class RoadLink {
        -double distanceKm
        -boolean accessible
        -LinkSource source
        -String geometry
        +travelTimeMin(double alpha) double
    }

    class DistanceProvider {
        <<interface>>
        +kind() ModeKind
        +leg(Node from, Node to) Optional~Leg~
    }
    class GraphHopperRoadProvider {
        kind = ROAD
        OSM graph, respects oneway
    }
    class GraphHopperBoatProvider {
        kind = WATER
        OSM graph, ignores oneway
    }
    class HaversineProvider {
        kind = AIR
        straight line
    }
    class ModeKind {
        <<enumeration>>
        ROAD
        WATER
        AIR
    }
    TransportMode --> ModeKind
    DistanceProvider ..> ModeKind
    class Leg {
        <<record>>
        double distanceKm
        String geometry
    }
    class RoadNetworkService {
        -List~DistanceProvider~ providers
        +computeLinks(Set~TransportMode~ modes, boolean overwrite) ComputeResult
    }
    DistanceProvider <|.. GraphHopperRoadProvider
    DistanceProvider <|.. GraphHopperBoatProvider
    DistanceProvider <|.. HaversineProvider
    DistanceProvider ..> Leg
    RoadNetworkService --> DistanceProvider
    RoadNetworkService ..> RoadLink : creates / updates
    Scenario "1" --> "*" ScenarioCommunity
    ScenarioCommunity "*" --> "1" Community
    RoadLink "*" --> "2" Node : from / to
    RoadLink "*" --> "1" TransportMode
    TransportMode *-- FuzzyTriangular
    ReliefKit *-- FuzzyTriangular
    Scenario *-- FuzzyTriangular

    class RoutingSolver {
        <<interface>>
        +solve(RoutingProblem p, SolverOptions o) SolverRun
    }
    class MilpRoutingSolver {
        OR-Tools MPSolver
    }
    class GreedyRoutingSolver {
        baseline heuristic
    }
    RoutingSolver <|.. MilpRoutingSolver
    RoutingSolver <|.. GreedyRoutingSolver

    class CrispModelBuilder {
        +build(Scenario s, double alpha) RoutingProblem
    }
    class RoutingProblem {
        depots, communities, modes
        demand[], travelTime[m][i][j]
        accessible[m][i][j]
    }
    CrispModelBuilder ..> RoutingProblem
    CrispModelBuilder ..> Scenario
    RoutingSolver ..> RoutingProblem

    class SolverRun {
        -double alpha
        -Set~String~ modeCodes
        -int maxTrips
        -RunStatus status
        -double objectiveMin
        -double runtimeS
    }
    class Trip {
        -int tripNo
        -int loadUnits
        -double durationMin
    }
    class TripStop {
        -int seq
        -int deliveredUnits
    }
    SolverRun "*" --> "1" Scenario
    SolverRun "1" *-- "*" Trip
    Trip "*" --> "1" Node : origin (Depot or LaunchPoint)
    Trip "*" --> "1" TransportMode
    Trip "1" *-- "*" TripStop
    TripStop "*" --> "1" Node
```

## OOP concepts shown

| Concept | Where |
| --- | --- |
| Inheritance / abstraction | `Node` → `Depot`, `Community`, `LaunchPoint` (JPA single-table, discriminator `kind`) |
| Polymorphism / Strategy | `RoutingSolver` has two implementations, `MilpRoutingSolver` and `GreedyRoutingSolver` (a baseline to compare against). `DistanceProvider` has one implementation per mode: OSM road, OSM boat, and haversine for drone |
| Value object / encapsulation | `FuzzyTriangular` (immutable, owns EV/EI/α-cut logic), `TransportMode.canServe()` |
| Composition | `SolverRun` → `Trip` → `TripStop`; entities embed `FuzzyTriangular` |
| Builder / separation | `CrispModelBuilder` isolates fuzzy→crisp conversion from the solver |

## Mapping to tables

`node` (Depot, Community), `transport_mode`, `relief_kit`, `scenario`, `scenario_community`, `road_link`,
`solver_run`, `trip`, `trip_stop`.

**Nothing is fixed in the schema.** Nodes, modes, scenarios and the kit are ordinary rows that can be created, edited and
deleted. A mode's `kind` (`ROAD`/`WATER`/`AIR`) is the only thing code depends on: it picks the `DistanceProvider`.
Flyway creates tables only. The paper's case study is the optional sample dataset
`resources/sample-data/chiang-mai-2024.sql`, loaded by `POST /api/sample-data/chiang-mai-2024` (`SampleDataService`).

## Notes

- The full MILP (sets, crisp parameters, constraints, status mapping, greedy baseline) is in `solver-spec.md`.
- Demand per community = `ceil(households × (1 − evacuationProportion))` kits, using the crisp form of Eq. (27) at α
  (kit weight/volume decide how many fit per trip and per depot).
- Travel time (min) = `distanceKm / speedKmh × 60 × scenario.responseTimeCoeff`. **Team decision**: the paper takes the
  coefficient from Manopiniwes & Irohara [23] without giving the formula, so it is applied as a multiplier.
- Drone launch points are `LaunchPoint` nodes the user manages (paper §5.2 point `D`). AIR trips start and end there;
  ROAD/WATER trips start and end at a depot. No login or authentication.
- The trip set `|K|` (trips per mode, shared by all depots) is a run input (`maxTrips`). §5.4 uses 18 for Scenario 4;
  Scenario 5 needs ≥ 47 boat trips.
- Acceptance checks (paper Table 6, α = 0.5):
  - **Demand.** At α = 0.5, `ceil(households × (1 − EV(evacuation)))` gives
    151, 1012 and 1361 kits for scenarios 1, 2 and 3. These equal the Table 6 totals (151; 495 + 517; 536 + 825).
  - **Routing time.** Scenario 1: route `0-3-2-0`, **37.87 min**. Scenario 2: **53.11 min**. Scenario 3:
    **69.55 min**. This check needs road distances, which are not yet available (see `references.md`).
- On application start, runs still `QUEUED`/`RUNNING` must be marked `FAILED` (the async job is gone after a restart).

## Map / OpenStreetMap

- **Distances are computed offline, not on each solve.** GraphHopper (Java library, embedded in the backend) reads an
  OSM extract and builds the matrix between all nodes that have coordinates. The extract is `northern-zone-latest.osm.pbf`
  from Geofabrik (Thailand), configured by `OSM_PBF_PATH`, with the graph cached in `OSM_GRAPH_DIR`. The results are
  stored in `road_link` with `source = OSM`. The solver only reads `road_link`.
- **Mode rules.** These are assumptions, so state them in the report:
  - Truck uses the car profile and respects `oneway`.
  - Boat uses the same streets, now flooded, and ignores `oneway`.
  - Drone uses straight-line haversine distance from its launch point.
  - Bridges that flood in a given scenario are added by hand as scenario-specific `road_link` rows with
    `accessible = false`.
- **Coordinates.** Depots come from OSM. Community centroids are placed by clicking on the map, using paper Figure 3 as
  the reference, because OSM does not name municipal communities.
- **Expected deviation.** OSM distances are not the ones the paper used, so routing times will be close to Table 6
  but not exact. Demand checks stay exact.
- **Frontend.** Use Leaflet + react-leaflet with OSM tiles, and always show "© OpenStreetMap contributors". Do not
  bulk-download tiles from `tile.openstreetmap.org`.
- **Licence.** OSM-derived distances and geometry are ODbL. If they are exported or committed, attribute them to
  OpenStreetMap contributors under ODbL.
- The paper's Gurobi run for Scenario 5 hit a 10 h limit without proving optimality, so `solver_run.time_limit_s`,
  `status = FEASIBLE` and `best_bound_min` exist; expect OR-Tools to be practical for scenarios 1–4 and heuristic-quality for 5.
- The seed includes complete community data for scenarios 1–3 and partial data for scenarios 4–5 from Tables 2–3. Coordinates, road distances and the missing community rows must be supplied separately.
