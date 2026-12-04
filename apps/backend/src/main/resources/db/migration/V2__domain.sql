-- Domain schema for the fuzzy multi-depot, multi-trip, multimodal flood-relief VRP
-- (Phutthanawong et al., EASR 2026;53(4):505-518, docs/14-812-25.pdf).
-- Triangular fuzzy numbers are stored ascending as (low, mid, high) = (a, b, c), a <= b <= c.
-- Which end is "pessimistic" depends on the parameter (low speed, high weight), so the crisp
-- transformation decides that, not the column name.
-- Enum-like columns use VARCHAR + CHECK so JPA @Enumerated(EnumType.STRING) maps directly.

-- Depots and communities share one table so road links can reference either (paper nodes N = D U Z).
-- `node_no` is the node index used in the paper (depots 0,1; communities 2..26).
CREATE TABLE node (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    node_no      INTEGER NOT NULL UNIQUE,
    kind         VARCHAR(16) NOT NULL CHECK (kind IN ('DEPOT', 'COMMUNITY')),
    name         VARCHAR(160) NOT NULL,
    latitude     DOUBLE PRECISION CHECK (latitude BETWEEN -90 AND 90),
    longitude    DOUBLE PRECISION CHECK (longitude BETWEEN -180 AND 180),
    capacity_m3  DOUBLE PRECISION CHECK (capacity_m3 > 0),  -- depots only
    CHECK ((kind = 'DEPOT') = (capacity_m3 IS NOT NULL))
);

-- Mode m, user-defined (e.g. TRUCK, BOAT, DRONE, PICKUP). Speed is a triangular fuzzy number (km/h).
-- `kind` tells the routing/distance code how the mode moves:
--   ROAD  = road network, respects one-way;  WATER = flooded streets, ignores one-way;  AIR = straight line.
-- A mode can serve a community when min_water_level_m < water level <= max_water_level_m (NULL = unbounded).
CREATE TABLE transport_mode (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code                 VARCHAR(32) NOT NULL UNIQUE CHECK (code ~ '^[A-Z][A-Z0-9_]*$'),
    name                 VARCHAR(80) NOT NULL,
    kind                 VARCHAR(8) NOT NULL CHECK (kind IN ('ROAD', 'WATER', 'AIR')),
    capacity_kg          DOUBLE PRECISION NOT NULL CHECK (capacity_kg > 0),
    speed_kmh_low       DOUBLE PRECISION NOT NULL,
    speed_kmh_mid        DOUBLE PRECISION NOT NULL,
    speed_kmh_high        DOUBLE PRECISION NOT NULL,
    min_water_level_m    DOUBLE PRECISION,
    max_water_level_m    DOUBLE PRECISION,
    total_time_limit_min DOUBLE PRECISION CHECK (total_time_limit_min > 0),  -- e.g. drone budget (paper §5.2)
    CHECK (speed_kmh_low <= speed_kmh_mid AND speed_kmh_mid <= speed_kmh_high),
    CHECK (min_water_level_m IS NULL OR max_water_level_m IS NULL OR min_water_level_m < max_water_level_m)
);

-- Emergency relief kit (at most one row; the app upserts it): fuzzy weight (kg) and volume (m3).
CREATE TABLE relief_kit (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    singleton        BOOLEAN NOT NULL DEFAULT TRUE UNIQUE CHECK (singleton),  -- enforces one row
    name             VARCHAR(80) NOT NULL,
    weight_kg_low   DOUBLE PRECISION NOT NULL,
    weight_kg_mid    DOUBLE PRECISION NOT NULL,
    weight_kg_high    DOUBLE PRECISION NOT NULL,
    volume_m3_low   DOUBLE PRECISION NOT NULL,
    volume_m3_mid    DOUBLE PRECISION NOT NULL,
    volume_m3_high    DOUBLE PRECISION NOT NULL,
    CHECK (weight_kg_low <= weight_kg_mid AND weight_kg_mid <= weight_kg_high),
    CHECK (volume_m3_low <= volume_m3_mid AND volume_m3_mid <= volume_m3_high)
);

-- Flood scenario s, user-defined (the paper uses five, by risk level), with its fuzzy evacuation proportion
-- and response-time coefficient. sort_order only orders lists.
CREATE TABLE scenario (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name                 VARCHAR(120) NOT NULL UNIQUE,
    description          VARCHAR(500),
    sort_order           INTEGER NOT NULL DEFAULT 0,
    p1_stage_min_m       DOUBLE PRECISION,
    p1_stage_max_m       DOUBLE PRECISION,
    response_time_coeff  DOUBLE PRECISION NOT NULL CHECK (response_time_coeff > 0),
    evac_low            DOUBLE PRECISION NOT NULL CHECK (evac_low BETWEEN 0 AND 1),
    evac_mid             DOUBLE PRECISION NOT NULL CHECK (evac_mid BETWEEN 0 AND 1),
    evac_high             DOUBLE PRECISION NOT NULL CHECK (evac_high BETWEEN 0 AND 1),
    CHECK (evac_low <= evac_mid AND evac_mid <= evac_high)
);

-- Households and predicted water level of a community in a scenario (paper Tables 2-3).
-- A community absent from a scenario is not affected.
CREATE TABLE scenario_community (
    scenario_id    BIGINT NOT NULL REFERENCES scenario (id) ON DELETE CASCADE,
    node_id        BIGINT NOT NULL REFERENCES node (id),
    households     INTEGER NOT NULL CHECK (households >= 0),
    water_level_m  DOUBLE PRECISION NOT NULL CHECK (water_level_m >= 0),
    PRIMARY KEY (scenario_id, node_id)
);

-- Directed arc i -> j for a mode; accessible = a_ij^m. Travel time = distance / fuzzy speed.
-- scenario_id NULL = applies to every scenario; a scenario-specific row overrides it (e.g. bridge flooded).
CREATE TABLE road_link (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    from_node_id BIGINT NOT NULL REFERENCES node (id),
    to_node_id   BIGINT NOT NULL REFERENCES node (id),
    mode_id      BIGINT NOT NULL REFERENCES transport_mode (id),
    scenario_id  BIGINT REFERENCES scenario (id) ON DELETE CASCADE,
    distance_km  DOUBLE PRECISION NOT NULL CHECK (distance_km >= 0),
    accessible   BOOLEAN NOT NULL DEFAULT TRUE,
    -- OSM = computed from OpenStreetMap (ODbL), CSV = imported, MANUAL = entered by hand.
    -- Recomputing from OSM never overwrites CSV/MANUAL rows unless asked to.
    source       VARCHAR(8) NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('OSM', 'CSV', 'MANUAL')),
    geometry     TEXT,                     -- encoded polyline (precision 5) of the path, for drawing; NULL = straight line
    CHECK (from_node_id <> to_node_id)
);
CREATE UNIQUE INDEX uq_road_link ON road_link (from_node_id, to_node_id, mode_id, COALESCE(scenario_id, 0));

-- One execution of the solver for a scenario at feasibility degree alpha.
CREATE TABLE solver_run (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    scenario_id     BIGINT NOT NULL REFERENCES scenario (id),
    solver          VARCHAR(32) NOT NULL,
    alpha           DOUBLE PRECISION NOT NULL CHECK (alpha BETWEEN 0 AND 1),
    modes           TEXT[] NOT NULL,       -- mode codes allowed in this run, e.g. {TRUCK,BOAT}
    max_trips       INTEGER NOT NULL CHECK (max_trips > 0),  -- |T|: trip limit per depot (paper Eq. 9)
    time_limit_s    INTEGER CHECK (time_limit_s > 0),
    status          VARCHAR(16) NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'OPTIMAL', 'FEASIBLE', 'INFEASIBLE', 'FAILED')),
    message         VARCHAR(500),          -- reason for INFEASIBLE / FAILED
    objective_min   DOUBLE PRECISION,      -- total transportation time (min)
    best_bound_min  DOUBLE PRECISION,
    runtime_s       DOUBLE PRECISION,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- A trip starts and ends at one depot, uses one mode.
CREATE TABLE trip (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id        BIGINT NOT NULL REFERENCES solver_run (id) ON DELETE CASCADE,
    depot_id      BIGINT NOT NULL REFERENCES node (id),
    mode_id       BIGINT NOT NULL REFERENCES transport_mode (id),
    trip_no       INTEGER NOT NULL CHECK (trip_no >= 0),
    load_units    INTEGER NOT NULL CHECK (load_units >= 0),
    duration_min  DOUBLE PRECISION NOT NULL CHECK (duration_min >= 0)
);

-- Ordered stops of a trip; delivered_units supports split delivery across trips.
CREATE TABLE trip_stop (
    trip_id          BIGINT NOT NULL REFERENCES trip (id) ON DELETE CASCADE,
    seq              INTEGER NOT NULL CHECK (seq >= 1),
    node_id          BIGINT NOT NULL REFERENCES node (id),
    delivered_units  INTEGER NOT NULL CHECK (delivered_units >= 0),
    PRIMARY KEY (trip_id, seq)
);

CREATE INDEX idx_scenario_community_node ON scenario_community (node_id);
CREATE INDEX idx_road_link_mode ON road_link (mode_id, scenario_id);
CREATE INDEX idx_solver_run_scenario ON solver_run (scenario_id);
CREATE INDEX idx_trip_run ON trip (run_id);
