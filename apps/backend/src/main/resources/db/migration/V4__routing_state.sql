ALTER TABLE road_link ADD COLUMN stale BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE solver_run ADD COLUMN route_geojson TEXT;
ALTER TABLE solver_run ADD COLUMN duration_by_mode TEXT;
ALTER TABLE trip ADD COLUMN mode_code VARCHAR(32);
ALTER TABLE trip ADD COLUMN origin_node_no INTEGER;
ALTER TABLE trip_stop ADD COLUMN node_no INTEGER;
ALTER TABLE trip_stop ADD COLUMN node_name VARCHAR(160);

CREATE TABLE solver_run_mode (
    run_id BIGINT NOT NULL REFERENCES solver_run(id) ON DELETE CASCADE,
    mode_id BIGINT NOT NULL REFERENCES transport_mode(id),
    PRIMARY KEY (run_id, mode_id)
);
INSERT INTO solver_run_mode (run_id, mode_id)
SELECT r.id, m.id FROM solver_run r JOIN transport_mode m ON m.code = ANY(r.modes);
CREATE INDEX idx_solver_run_mode ON solver_run_mode(mode_id);

CREATE TABLE active_run_node (
    run_id BIGINT NOT NULL REFERENCES solver_run(id) ON DELETE CASCADE,
    node_id BIGINT NOT NULL REFERENCES node(id),
    PRIMARY KEY (run_id, node_id)
);
CREATE INDEX idx_active_run_node ON active_run_node(node_id);
