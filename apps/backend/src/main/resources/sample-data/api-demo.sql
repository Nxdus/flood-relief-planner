-- Synthetic API fixture. The locations, distances, flood conditions and capacities are illustrative.
INSERT INTO node (node_no, kind, name, latitude, longitude, capacity_m3) VALUES
    (0, 'DEPOT', 'Demo depot', 18.790, 98.985, 100),
    (1, 'COMMUNITY', 'Market district', 18.795, 98.989, NULL),
    (2, 'COMMUNITY', 'School district', 18.797, 98.991, NULL),
    (3, 'COMMUNITY', 'Canal district', 18.805, 99.003, NULL),
    (4, 'LAUNCH_POINT', 'Demo launch point', 18.804, 99.002, NULL);

INSERT INTO transport_mode
    (code, name, kind, capacity_kg, speed_kmh_low, speed_kmh_mid, speed_kmh_high,
     min_water_level_m, max_water_level_m, total_time_limit_min)
VALUES
    ('TRUCK', 'Demo truck', 'ROAD', 60, 30, 40, 50, NULL, 0.6, NULL),
    ('BOAT', 'Demo boat', 'WATER', 25, 15, 20, 25, 0.6, NULL, NULL),
    ('DRONE', 'Demo drone', 'AIR', 5, 30, 40, 50, 0.6, NULL, 10);

INSERT INTO relief_kit
    (name, weight_kg_low, weight_kg_mid, weight_kg_high, volume_m3_low, volume_m3_mid, volume_m3_high)
VALUES ('Demo relief kit', 4, 5, 6, 0.04, 0.05, 0.06);

INSERT INTO scenario
    (name, description, sort_order, response_time_coeff, evac_low, evac_mid, evac_high)
VALUES
    ('Demo mixed flood', 'Truck and boat can serve all three affected communities.', 1, 1, 0.05, 0.10, 0.15),
    ('Demo blocked crossing', 'The boat cannot reach Canal district. An optional drone launch point is nearby.',
     2, 1, 0.05, 0.10, 0.15);

INSERT INTO scenario_community (scenario_id, node_id, households, water_level_m)
SELECT s.id, n.id, data.households, data.water_level
FROM (VALUES
    ('Demo mixed flood', 1, 7, 0.25),
    ('Demo mixed flood', 2, 5, 0.55),
    ('Demo mixed flood', 3, 12, 1.10),
    ('Demo blocked crossing', 3, 12, 1.30)
) AS data (scenario_name, node_no, households, water_level)
JOIN scenario s ON s.name = data.scenario_name
JOIN node n ON n.node_no = data.node_no;

INSERT INTO road_link (from_node_id, to_node_id, mode_id, scenario_id, distance_km, accessible, source)
SELECT origin.id, destination.id, mode.id, s.id, data.distance, data.accessible, 'MANUAL'
FROM (VALUES
    (0, 1, 'TRUCK', NULL, 1.0, TRUE),
    (1, 0, 'TRUCK', NULL, 1.0, TRUE),
    (0, 2, 'TRUCK', NULL, 1.2, TRUE),
    (2, 0, 'TRUCK', NULL, 1.2, TRUE),
    (1, 2, 'TRUCK', NULL, 0.5, TRUE),
    (2, 1, 'TRUCK', NULL, 0.5, TRUE),
    (0, 3, 'BOAT', NULL, 2.0, TRUE),
    (3, 0, 'BOAT', NULL, 2.2, TRUE),
    (0, 3, 'BOAT', 'Demo blocked crossing', 2.0, FALSE)
) AS data (from_no, to_no, mode_code, scenario_name, distance, accessible)
JOIN node origin ON origin.node_no = data.from_no
JOIN node destination ON destination.node_no = data.to_no
JOIN transport_mode mode ON mode.code = data.mode_code
LEFT JOIN scenario s ON s.name = data.scenario_name;
