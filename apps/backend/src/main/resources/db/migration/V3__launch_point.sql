-- Drone launch points (paper §5.2, point D) are nodes the user creates and moves like depots.
-- They have no capacity. Trips of an AIR mode start and end at a launch point.
ALTER TABLE node DROP CONSTRAINT node_kind_check;
ALTER TABLE node ADD CONSTRAINT node_kind_check CHECK (kind IN ('DEPOT', 'COMMUNITY', 'LAUNCH_POINT'));

-- A trip starts at a depot (ROAD/WATER modes) or a launch point (AIR modes).
ALTER TABLE trip RENAME COLUMN depot_id TO origin_id;
ALTER TABLE trip RENAME CONSTRAINT trip_depot_id_fkey TO trip_origin_id_fkey;
