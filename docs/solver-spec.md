# Solver specification

This is what `CrispModelBuilder`, `MilpRoutingSolver` and `GreedyRoutingSolver` must implement.

The model is copied from the paper's rendered equations: §2.2, Eqs. (1)–(25), and §3, Eqs. (26)–(30), on pp. 507–509.
It uses the paper's own symbols. The paper's text alone does not fully define the model in a few places; §5 lists each
such case with the evidence used to decide it. **Implement §3 exactly. Change it only through §5.**

## 1. Pipeline

```
POST /api/runs ─► RunService (async) ─► CrispModelBuilder.build(scenario, alpha, modes, |K|) ─► RoutingProblem
                                                                                              │
                         SolverRun + Trip + TripStop rows ◄── RoutingSolver.solve(problem, options)
```

- `RoutingProblem` is immutable and crisp. It holds no JPA entities, so solvers can be unit-tested without a database.
- A run moves `QUEUED → RUNNING → OPTIMAL | FEASIBLE | INFEASIBLE | FAILED`.

## 2. Notation (paper p. 507)

**Indices**

| Paper | Meaning | Source in this repo |
| --- | --- | --- |
| $I$ | depots, $i \in \{0,1\}$ | `node.kind = DEPOT` |
| $L$ | drone launch points (§5.2 point `D`; not an index in Eqs. 1–30, see D6) | `node.kind = LAUNCH_POINT` |
| $J$ | affected zones (communities), $j \in \{2..26\}$ | `scenario_community` rows of the scenario |
| $N = I \cup J$ | all nodes | communities outside the scenario are not in the model |
| $M$ | transportation modes | `solver_run.modes` |
| $K$ | trip numbers $\{0..K\}$, **one set per mode, shared by all depots** | `solver_run.max_trips` = $\lvert K\rvert$ |

**Parameters**

| Paper | Meaning | Source |
| --- | --- | --- |
| $Vcapacity_m$ | vehicle capacity (kg) | `transport_mode.capacity_kg` |
| $Scapacity_i$ | depot capacity (m³) | `node.capacity_m3` |
| $\tilde w, \tilde v$ | kit weight (kg), kit volume (m³) | `relief_kit.weight_kg_*`, `volume_m3_*` |
| $\widetilde{pe}$ | proportion of expected evacuation | `scenario.evac_*` |
| $\widetilde{TIME}_{ijm}$ | travel time from $i$ to $j$ by $m$ | from `road_link.distance_km` and mode speed (§4) |
| $fam_j$ | households in zone $j$ | `scenario_community.households` |
| $a_{ijm}$ | 1 if arc $(i,j)$ is accessible by $m$ | `road_link.accessible`; a scenario row overrides the default row; a missing row means 0 |
| $b_{im}$ | 1 if node $i$ is accessible by $m$ | `TransportMode.canServe(waterLevelM)` for zones; 1 for depots |
| $\alpha$ | feasibility degree | `solver_run.alpha` |

**Decision variables**

| Paper | Type | Meaning |
| --- | --- | --- |
| $X_{ijmk}$ | binary (19) | travel from $i$ to $j$ by mode $m$ on trip $k$ |
| $Q_{ijmk}$ | ≥ 0 (22) | load carried on that arc |
| $Z_{ij}$ | binary (20) | depot $i$ serves zone $j$ |
| $visit_{jmk}$ | binary (21) | zone $j$ is visited by mode $m$ on trip $k$ |
| $demand_j$ | ≥ 0 (23) | kits needed by zone $j$ |
| $delivered_{jmk}$ | ≥ 0 (24) | kits delivered to $j$ by mode $m$ on trip $k$ |
| $u_{jmk}$ | integer (25) | MTZ sequence |

A trip is the pair $(m, k)$. Its origin is not an index; Eqs. (5)–(7) choose it (a depot, or a launch point for AIR
modes, see D6).

## 3. Crisp model (paper Eqs. 26–30 plus 2–12, 14, 18–25)

**Fuzzy → crisp (§3).** The paper writes $\tilde d = (d^p, d^m, d^o)$. Table 5 lists every fuzzy value in ascending
order, so $d^p$ = `low`, $d^m$ = `mid` and $d^o$ = `high` in this repo. Then:

$$E_1 = \tfrac{d^p + d^m}{2},\quad E_2 = \tfrac{d^m + d^o}{2},\quad EV = \tfrac{d^p + 2d^m + d^o}{4},\quad d_\alpha = \alpha E_2 + (1-\alpha) E_1$$

The paper applies the **same** $d_\alpha$ to $\widetilde{pe}$ (27), $\tilde v$ (28) and $\tilde w$ (29, 30). §5.4
confirms the direction: "each increasing level of α implies a higher rate of evacuation, resulting in a decrease in
the quantity of relief kits", and the kits get heavier. `FuzzyTriangular` implements `E1`, `E2`, `EV` and `crispAt(α)`.

**Objective (26)**

$$\min Z = \sum_{i \in N}\sum_{j \in N, j \ne i}\sum_{k \in K}\sum_{m \in M} EV(\widetilde{TIME}_{ijm})\, X_{ijmk}$$

**Constraints**

| Eq. | Constraint | For all |
| --- | --- | --- |
| (2) | $X_{ijmk} \le a_{ijm}\, b_{im}$ | $i,j \in N,\ m,\ k,\ i \ne j$ |
| (3) | $\sum_{i \in N} X_{ijmk} = visit_{jmk}$ | $j \in J,\ m,\ k$ |
| (4) | $\sum_{i \in I} Z_{ij} = 1$ | $j \in J$ |
| (5) | $\sum_{i \in I}\sum_{j \in J} X_{ijmk} \le 1$ (leave a depot at most once) | $m,\ k$ |
| (6) | $\sum_{i \in I}\sum_{j \in J} X_{jimk} \le 1$ (enter a depot at most once) | $m,\ k$ |
| (7) | $\sum_{j \in J} X_{ijmk} = \sum_{j \in J} X_{jimk}$ (return to the same depot) | $i \in I,\ m,\ k$ |
| (8) | $\sum_{i \in N}\sum_{m}\sum_{k} X_{ijmk} \ge 1$ | $j \in J$ |
| (9) | $\sum_{m}\sum_{k} X_{ijmk} \le \lvert K\rvert\, Z_{ij}$ | $i \in I,\ j \in J$ |
| (10) | $\sum_{i \in N} X_{ijmk} = \sum_{i \in N} X_{jimk}$ | $j \in N,\ m,\ k$ |
| (11) | $\sum_{i \in N} Q_{ijmk} - \sum_{i \in N} Q_{jimk} = delivered_{jmk}$ | $j \in J,\ m,\ k$ |
| (12) | $\sum_{m}\sum_{k} delivered_{jmk} = demand_j$ | $j \in J$ |
| (27) | $(1 - pe_\alpha)\, fam_j \le demand_j$ | $j \in J$ |
| (14) | $delivered_{jmk} \ge visit_{jmk}$ | $j \in J,\ m,\ k$ |
| (28) | $v_\alpha \sum_{j \in J}\sum_{m}\sum_{k} delivered_{jmk} \le Scapacity_i$ | $i \in I$ |
| (29) | $w_\alpha \sum_{i \in N} delivered_{imk} \le Vcapacity_m$ | $m,\ k$ |
| (30) | $w_\alpha\, Q_{ijmk} \le Vcapacity_m\, X_{ijmk}$ | $i \in N,\ j \in J,\ m,\ k,\ i \ne j$ |
| (18) | $u_{imk} - u_{jmk} + \lvert J\rvert\, X_{ijmk} \le \lvert J\rvert - 1$ | $i \in N,\ j \in J,\ m,\ k,\ i \ne j$ |

What these equations imply:

- **No pass-through stops.** Every visit delivers at least one kit (14). The paper's "intermediate node" routes, such
  as `0-9-26-0`, deliver at every node on the route.
- **Fixed modes per zone.** The modes that can serve a zone follow from $b_{im}$. With the sample modes, truck
  (≤ 0.6 m) and boat (> 0.6 m) never overlap, so the paper's "single mode per community" assumption holds without a
  constraint. The equations have no such constraint, and §5.2 splits node 3 between boat and drone.
- **Depot assignment ($Z$) only constrains first legs.** By (9), $Z$ limits the arcs from depot $i$ directly into zone
  $j$; zones in the middle of a route are not tied to $Z$.
- **Depot capacity is checked against all kits.** (28) compares the total kits of every trip with each depot's
  capacity, not just that depot's own kits. Implement both as written.

## 4. Travel time

The paper gives $\widetilde{TIME}_{ijm}$ as a fuzzy parameter "based on distance and vehicle speed" (§4). Time is
$d/\text{speed}$, so this repo builds it from `road_link.distance_km` $d$ and mode speed $(s^L, s^M, s^H)$:

$$EV(\widetilde{TIME}_{ijm}) = \rho \cdot 60\, d_{ijm} \cdot \tfrac14\left(\tfrac{1}{s^H} + \tfrac{2}{s^M} + \tfrac{1}{s^L}\right)$$

- The fuzzy order flips: the slowest speed gives the longest time. $EV$ is symmetric, so the flip does not change the
  objective.
- $\rho$ is `scenario.response_time_coeff`, applied as a multiplier (**team decision**). The paper only says the
  coefficients come from [23] and gives no formula.

## 5. Implementation decisions

| # | Decision | Why |
| --- | --- | --- |
| D1 | $demand_j$ and $delivered_{jmk}$ are **integers**, so $demand_j = \lceil (1-pe_\alpha)\, fam_j \rceil$, computed as a constant | (23)–(24) only say ≥ 0, but Table 6 is integral. With continuous demand Scenario 1 totals 150.0; the table says 151, which equals the sum of per-zone ceilings. Each boat trip carries 68 = ⌊1000 / 14.54⌋ |
| D2 | (18) is applied to $i, j \in J$ only | $u$ is only defined for $j \in J$ (25), and depot arcs need no MTZ row |
| D3 | Modes with `total_time_limit_min` get $\sum_{i,j,k} EV(\widetilde{TIME}_{ijm}) X_{ijmk} \le L_m$ | §5.2 states the 300 min drone limit in the text, not as an equation |
| D4 | Only create $X$, $Q$ where $a_{ijm} b_{im} = 1$ | equivalent to (2), and makes the model smaller |
| D5 | Symmetry breaking: trip $k$ of mode $m$ is used only if trip $k-1$ is | faster solving; does not change the optimal objective |
| D6 | For AIR modes, Eqs. (5)–(7) use the launch points $L$ in place of $I$. Arcs between a launch point and zones use haversine distance (`HaversineProvider`). (4), (9) and (28) stay on depots, so drone kits still count against depot capacity as (28) is written | §5.2 launches drones from a separate point `D` "as close as possible to the affected zones". Users create and move launch points; to launch from a depot, place one at the depot's coordinates |

The MILP uses an equivalent projected load formulation. The directed route and MTZ constraints form a single closed trip. Its load on any inbound arc is the sum of its remaining deliveries, so the trip capacity and delivery bounds imply arc capacity and load balance. Likewise, the first-leg assignment variables are created only for possible depot–community departures. An unassigned community can be assigned to any depot without changing the route.

Values from the paper for $\lvert K\rvert$:

- §5.4 runs Scenario 4 with $\lvert K\rvert = 18$.
- Scenario 5 needs 47 boat trips, so $\lvert K\rvert \ge 47$.
- The API default of 50 covers both.

## 6. Pre-checks

These run before a run is queued. On failure the API returns `422 MODEL_INFEASIBLE` with a message that names the node or mode where applicable.

- Every $j \in J$ has some mode $m$ with $b_{jm} = 1$ and an arc path from a depot to $j$ and back.
- Every chosen mode carries at least one kit: $\lfloor Vcapacity_m / w_\alpha \rfloor \ge 1$.
- A chosen AIR mode needs at least one launch point with coordinates.
- Depot capacity (28) holds: $v_\alpha \sum_j demand_j \le \min_i Scapacity_i$.
- For each mode, zones that only that mode can serve require at least $\lceil\sum_j demand_j / U_m\rceil$ trips, where $U_m = \lfloor Vcapacity_m / w_\alpha \rfloor$. The bound allows shared trips, so several zones can use the same slot. If the bound exceeds $\lvert K\rvert$, suggest a larger `maxTrips`.
- A listed affected zone with zero kits makes Eqs. (8), (12) and (14) jointly infeasible. Remove unaffected zones from the scenario.

## 7. `MilpRoutingSolver` (OR-Tools)

- Use `MPSolver.createSolver("SCIP")`, `setTimeLimit(timeLimitS × 1000)`, and `setHint` with the greedy solution.
- Map the OR-Tools `ResultStatus`:

| `ResultStatus` | `solver_run.status` | Stored |
| --- | --- | --- |
| `OPTIMAL`, gap ≤ 1e-6 | `OPTIMAL` | objective; bound = objective |
| `OPTIMAL` at the 2% gap limit, or `FEASIBLE` | `FEASIBLE` | objective, `best_bound_min = objective().bestBound()` |

SCIP runs with `RELATIVE_MIP_GAP = 0.02`: it stops once the incumbent is within 2% of the best bound. OR-Tools reports
that stop as `OPTIMAL`, so the backend maps the result to `OPTIMAL` only when the remaining gap is ≤ 1e-6.
| `INFEASIBLE` | `INFEASIBLE` | message |
| `NOT_SOLVED` (time limit, no incumbent), `UNBOUNDED`, `ABNORMAL`, `MODEL_INVALID` | `FAILED` | message |

- Store `runtime_s` as the wall-clock time around `solve()`.

**Size.** There are about $\lvert N\rvert^2 \lvert M\rvert \lvert K\rvert$ binaries before pruning. Scenario 5 has
27 nodes, 2 modes and 50 trips, about 73,000 binaries. The paper's Gurobi run stopped at 10 h, so expect `FEASIBLE`
there; Table 6 solves Scenarios 1–3 in under 11 s.

## 8. `GreedyRoutingSolver` (baseline and warm start)

1. Assign each zone to the depot and allowed mode with the smallest round-trip time.
2. Send $\lfloor demand_j / U_m \rfloor$ full trips $i \to j \to i$.
3. Group the remainders by depot and mode, then build trips by nearest-neighbour insertion until $U_m$ is reached.
4. Check $\lvert K\rvert$ and D3. Return `FEASIBLE`, or `INFEASIBLE` with the reason. Never return `OPTIMAL`.

## 9. Writing results

For every trip $(m,k)$ that leaves an origin $i$ (depot or launch point), follow $X > 0.5$ from $i$ until the trip
returns to $i$.

- **`trip`:**
  - `origin_id` = $i$, `mode_id` = $m$, `trip_no` numbered 1.. per (run, origin, mode)
  - `load_units` = $\sum_j delivered_{jmk}$
  - `duration_min` = $\sum EV(\widetilde{TIME})$ over the trip's arcs
- **`trip_stop`:** one row per zone in visit order, with `seq` starting at 1 and `delivered_units` ≥ 1. The origin is
  `trip.origin_id`, not a stop.
- **`objective_min`:** $\sum$ `duration_min`. Also return the time per mode, since Table 9 and §5.2 report it.

## 10. Tests

| Test | Expectation |
| --- | --- |
| `FuzzyTriangular` E1/E2/EV/`crispAt` | hand-computed values |
| Direction of α | larger α: higher evacuation, fewer kits, heavier kit (§5.4) |
| Demand on the sample dataset at α = 0.5 | 151, 1012, 1361 |
| Kits per trip at α = 0.5 ($w_\alpha$ = 14.54 kg) | truck 825, boat 68, drone 1 (Tables 6–7) |
| Tiny instance: 1 depot, 2 zones, truck | known optimum and route |
| Split delivery: demand 150, boat | 3 trips, each delivering ≥ 1 |
| Unreachable zone | `INFEASIBLE` from the pre-check |
| Time limit of 1 s on a large instance | `FEASIBLE` or `FAILED`, never an exception |
| Greedy objective vs MILP | greedy ≥ MILP on the same instance |
| Table 6 routing times (37.87 / 53.11 / 69.55 min) | close, not exact, once OSM distances are loaded |
