-- Sample dataset "Chiang Mai 2024": the case study of Phutthanawong et al., EASR 2026;53(4):505-518
-- (https://doi.org/10.64960/easr.2026.265202). NOT a Flyway migration: loaded on demand by
-- POST /api/sample-data/chiang-mai-2024, inside one transaction, into an empty domain
-- (the endpoint clears or refuses first). Everything here can be edited or deleted afterwards.
--
-- This is the only sample dataset and the frontend's "Load demo data" dataset.
-- Included: depots (Table 4), modes / kit / scenarios (Table 5), the drone launch point D of the
-- boat-drone test (§5.2, Figure 7), and every community row with both households and water level
-- printed in Tables 2-3.
-- Check: ceil(households x (1 - evac_mid)) sums to 151 / 1012 / 1361 kits = Table 6 totals.
-- Missing household counts: Scenario 4 nodes 11-13 and Scenario 5 nodes 11-25.
-- Coordinates are approximate, georeferenced from Figure 4 (point D from Figure 7) against
-- OpenStreetMap landmarks (© OpenStreetMap contributors, https://www.openstreetmap.org/copyright).
-- No links are seeded: when OSM_PBF_PATH is configured, loading computes TRUCK and BOAT links
-- along OSM roads and waterways, so route lines follow the streets. Otherwise compute or import them later.

INSERT INTO node (node_no, kind, name, capacity_m3, latitude, longitude) VALUES
    ( 0, 'DEPOT', 'Chiang Mai Municipal Stadium',            1000, 18.800825, 98.990489),
    ( 1, 'DEPOT', 'Chiang Mai University Convention Center', 1000, 18.792382, 98.967047),
    ( 2, 'COMMUNITY', 'Community 2',  NULL, 18.763577, 98.999671),
    ( 3, 'COMMUNITY', 'Community 3',  NULL, 18.769193, 99.000476),
    ( 4, 'COMMUNITY', 'Community 4',  NULL, 18.764793, 98.996936),
    ( 5, 'COMMUNITY', 'Community 5',  NULL, 18.776638, 99.002494),
    ( 6, 'COMMUNITY', 'Community 6',  NULL, 18.782426, 99.003184),
    ( 7, 'COMMUNITY', 'Community 7',  NULL, 18.783327, 99.007204),
    ( 8, 'COMMUNITY', 'Community 8',  NULL, 18.780097, 99.011620),
    ( 9, 'COMMUNITY', 'Community 9',  NULL, 18.773046, 99.011550),
    (10, 'COMMUNITY', 'Community 10', NULL, 18.770897, 99.004404),
    (26, 'COMMUNITY', 'Community 26', NULL, 18.766627, 99.024371),
    (27, 'LAUNCH_POINT', 'Drone launch point D', NULL, 18.769770, 98.998710);

INSERT INTO transport_mode
    (code, name, kind, capacity_kg, speed_kmh_low, speed_kmh_mid, speed_kmh_high,
     min_water_level_m, max_water_level_m, total_time_limit_min)
VALUES
    ('TRUCK', 'Truck (10-wheel)', 'ROAD',  12000, 35, 40, 45, NULL, 0.6,  NULL),  -- water level <= 0.6 m
    ('BOAT',  'Boat',             'WATER',  1000, 25, 30, 35, 0.6,  NULL, NULL),  -- water level  > 0.6 m
    ('DRONE', 'Drone',            'AIR',      25, 35, 40, 45, NULL, NULL, 300);   -- boat-drone test (§5.2)

INSERT INTO relief_kit
    (name, weight_kg_low, weight_kg_mid, weight_kg_high, volume_m3_low, volume_m3_mid, volume_m3_high)
VALUES
    ('Emergency relief kit', 7.25, 14.83, 21.25, 0.03, 0.05, 0.09);

INSERT INTO scenario
    (name, description, sort_order, p1_stage_min_m, p1_stage_max_m, response_time_coeff, evac_low, evac_mid, evac_high)
VALUES
    ('Scenario 1', 'Flood risk level 1, Ping River P.1 4.2-4.4 m', 1, 4.2, 4.4, 1.20, 0.0485, 0.0909, 0.1333),
    ('Scenario 2', 'Flood risk level 2, Ping River P.1 4.4-4.5 m', 2, 4.4, 4.5, 1.44, 0.0902, 0.1789, 0.2675),
    ('Scenario 3', 'Flood risk level 3, Ping River P.1 4.5-4.6 m', 3, 4.5, 4.6, 1.72, 0.0903, 0.1782, 0.2661),
    ('Scenario 4', 'Flood risk level 4, Ping River P.1 4.6-4.7 m (community data incomplete)', 4, 4.6, 4.7, 2.01, 0.0950, 0.1877, 0.2807),
    ('Scenario 5', 'Flood risk level 5, Ping River P.1 4.7-4.8 m (community data incomplete)', 5, 4.7, 4.8, 2.42, 0.0813, 0.1610, 0.2404);

INSERT INTO scenario_community (scenario_id, node_id, households, water_level_m)
SELECT s.id, nd.id, v.households, v.water_level_m
FROM (VALUES
    -- scenario, node_no, households, water level (m)
    ('Scenario 1', 2,  12, 0.26),
    ('Scenario 1', 3, 153, 0.25),

    ('Scenario 2', 2,  16, 0.41),
    ('Scenario 2', 3, 572, 0.38),
    ('Scenario 2', 4,  13, 0.41),
    ('Scenario 2', 5, 477, 0.35),
    ('Scenario 2', 6, 152, 0.30),

    ('Scenario 3', 2,  16, 0.55),
    ('Scenario 3', 3, 572, 0.51),
    ('Scenario 3', 4,  13, 0.55),
    ('Scenario 3', 5, 477, 0.48),
    ('Scenario 3', 6, 152, 0.41),
    ('Scenario 3', 7,  44, 0.35),
    ('Scenario 3', 8,  10, 0.35),
    ('Scenario 3', 9,  31, 0.46),
    ('Scenario 3', 10, 335, 0.41),

    ('Scenario 4', 2,  16, 0.71),
    ('Scenario 4', 3, 572, 0.66),
    ('Scenario 4', 4,  13, 0.71),
    ('Scenario 4', 5, 477, 0.62),
    ('Scenario 4', 6, 152, 0.52),
    ('Scenario 4', 7, 119, 0.45),
    ('Scenario 4', 8, 373, 0.44),
    ('Scenario 4', 9,  63, 0.59),
    ('Scenario 4', 10, 335, 0.52),

    ('Scenario 5', 2,  16, 0.86),
    ('Scenario 5', 3, 572, 0.81),
    ('Scenario 5', 4,  13, 0.86),
    ('Scenario 5', 5, 477, 0.76),
    ('Scenario 5', 6, 152, 0.64),
    ('Scenario 5', 7, 119, 0.55),
    ('Scenario 5', 8, 429, 0.54),
    ('Scenario 5', 9, 574, 0.72),
    ('Scenario 5', 10, 385, 0.64),
    ('Scenario 5', 26,  46, 0.88)
) AS v (scenario_name, node_no, households, water_level_m)
JOIN scenario s ON s.name = v.scenario_name
JOIN node nd ON nd.node_no = v.node_no;
