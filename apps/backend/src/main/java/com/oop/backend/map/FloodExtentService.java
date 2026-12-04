package com.oop.backend.map;

import com.oop.backend.data.DomainStore;
import com.oop.backend.domain.Model.CommunityData;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.util.PolygonExtracter;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@Service
public class FloodExtentService {
    private static final GeometryFactory GEOMETRY = new GeometryFactory();
    private static final int SUPPORT_RADIUS_M = 1000;
    private static final double METERS_PER_DEGREE = 111_320;
    /** Extra terrain read around each district so the support circle never reaches the window edge. */
    private static final double WINDOW_MARGIN_M = SUPPORT_RADIUS_M + 100;
    /** About 60 × 60 km of 1" cells; larger chains of districts are estimated one district at a time. */
    private static final long MAX_WINDOW_CELLS = 4_000_000;
    private final DomainStore store;
    private final TerrainSource terrain;

    public FloodExtentService(DomainStore store, TerrainSource terrain) {
        this.store = store;
        this.terrain = terrain;
    }

    /** Supplies the elevation and water grid covering a latitude–longitude box. */
    interface TerrainSource {
        FloodTerrain window(double south, double west, double north, double east);
    }

    public record Extent(String type, Status status, int anchorCount, Double waterSurfaceM,
                         boolean touchesModelEdge, int supportRadiusM, List<Feature> features) {}
    public record Feature(String type, Map<String, Object> properties, Shape geometry) {}
    public record Shape(String type, List<List<List<List<Double>>>> coordinates) {}
    public enum Status { ESTIMATED, NO_ANCHORS, NO_TERRAIN, NO_CONNECTED_FLOOD }
    private record Anchor(int cell, double surface, double depth) {}
    private record Outline(Geometry geometry, boolean touchesEdge) {}
    private record Box(double south, double west, double north, double east, List<CommunityData> readings) {
        boolean overlaps(Box other) {
            return south <= other.north && other.south <= north && west <= other.east && other.west <= east;
        }

        Box merge(Box other) {
            var all = new ArrayList<>(readings);
            all.addAll(other.readings);
            return new Box(Math.min(south, other.south), Math.min(west, other.west),
                    Math.max(north, other.north), Math.max(east, other.east), all);
        }

        long cells() {
            return (long) Math.ceil((north - south) * FloodTileStore.TILE_CELLS + 1)
                    * (long) Math.ceil((east - west) * FloodTileStore.TILE_CELLS + 1);
        }
    }

    public Extent estimate(long scenarioId) {
        store.scenario(scenarioId);
        return estimate(terrain, store.communities(scenarioId));
    }

    static Extent estimate(FloodTerrain terrain, List<CommunityData> communities) {
        return estimate((south, west, north, east) -> terrain, communities);
    }

    static Extent estimate(TerrainSource source, List<CommunityData> communities) {
        var readings = communities.stream()
                .filter(community -> community.node().located() && community.waterLevelM() > 0).toList();
        if (readings.isEmpty()) return extent(Status.NO_ANCHORS, 0, null, false, List.of());

        var surfaces = new ArrayList<Double>();
        var total = new ArrayList<Geometry>();
        var atLeastHalf = new ArrayList<Geometry>();
        var atLeastOne = new ArrayList<Geometry>();
        boolean touchesEdge = false;
        for (var box : windows(readings)) {
            var terrain = source.window(box.south(), box.west(), box.north(), box.east());
            var anchors = anchors(terrain, box.readings());
            if (anchors.isEmpty()) continue;
            anchors.forEach(anchor -> surfaces.add(anchor.surface()));

            double[] depths = localDepths(terrain, anchors);
            boolean[] reached = connectedCells(terrain, depths);
            Outline flooded = outline(terrain, reached, depths, 0);
            if (flooded.geometry().isEmpty()) continue;
            double[] displayDepths = smoothDepths(terrain, reached, depths);
            Geometry half = intersectAreas(flooded.geometry(), outline(terrain, reached, displayDepths, 0.5).geometry());
            total.add(flooded.geometry());
            atLeastHalf.add(half);
            atLeastOne.add(intersectAreas(half, outline(terrain, reached, displayDepths, 1).geometry()));
            touchesEdge |= flooded.touchesEdge();
        }
        if (surfaces.isEmpty()) return extent(Status.NO_TERRAIN, 0, null, false, List.of());
        Collections.sort(surfaces);
        double surface = (surfaces.get((surfaces.size() - 1) / 2) + surfaces.get(surfaces.size() / 2)) / 2;
        if (total.isEmpty()) {
            return extent(Status.NO_CONNECTED_FLOOD, surfaces.size(), surface, false, List.of());
        }

        Geometry all = union(total);
        Geometry half = union(atLeastHalf);
        Geometry one = union(atLeastOne);
        var features = new ArrayList<Feature>();
        addBand(features, OverlayNGRobust.overlay(all, half, OverlayNG.DIFFERENCE), 0, 0.5);
        addBand(features, OverlayNGRobust.overlay(half, one, OverlayNG.DIFFERENCE), 0.5, 1.0);
        addBand(features, one, 1, null);
        return extent(Status.ESTIMATED, surfaces.size(), surface, touchesEdge, features);
    }

    /** Groups districts whose terrain windows overlap so their readings interpolate together. */
    private static List<Box> windows(List<CommunityData> readings) {
        var boxes = new ArrayList<Box>();
        for (var reading : readings) {
            var node = reading.node();
            double latitudeMargin = WINDOW_MARGIN_M / METERS_PER_DEGREE;
            double longitudeMargin = latitudeMargin / Math.max(0.1, Math.cos(Math.toRadians(node.latitude())));
            boxes.add(new Box(node.latitude() - latitudeMargin, node.longitude() - longitudeMargin,
                    node.latitude() + latitudeMargin, node.longitude() + longitudeMargin, List.of(reading)));
        }
        for (boolean merged = true; merged; ) {
            merged = false;
            outer:
            for (int i = 0; i < boxes.size(); i++) {
                for (int j = i + 1; j < boxes.size(); j++) {
                    if (boxes.get(i).overlaps(boxes.get(j))) {
                        boxes.set(i, boxes.get(i).merge(boxes.remove(j)));
                        merged = true;
                        break outer;
                    }
                }
            }
        }
        var result = new ArrayList<Box>();
        for (var box : boxes) {
            if (box.cells() <= MAX_WINDOW_CELLS) {
                result.add(box);
                continue;
            }
            for (var reading : box.readings()) result.addAll(windows(List.of(reading)));
        }
        return result;
    }

    private static List<Anchor> anchors(FloodTerrain terrain, List<CommunityData> readings) {
        var anchors = new ArrayList<Anchor>();
        for (var reading : readings) {
            int cell = terrain.cell(reading.node().latitude(), reading.node().longitude());
            if (cell >= 0 && terrain.elevationDm()[cell] != FloodTerrain.NO_ELEVATION) {
                anchors.add(new Anchor(cell, terrain.elevationDm()[cell] / 10.0 + reading.waterLevelM(),
                        reading.waterLevelM()));
            }
        }
        return anchors;
    }

    private static Geometry union(List<Geometry> parts) {
        return parts.size() == 1 ? parts.getFirst() : UnaryUnionOp.union(parts);
    }

    private static Geometry intersectAreas(Geometry first, Geometry second) {
        var intersection = OverlayNGRobust.overlay(first, second, OverlayNG.INTERSECTION);
        var polygons = new ArrayList<Polygon>();
        for (var part : PolygonExtracter.getPolygons(intersection)) polygons.add((Polygon) part);
        return GEOMETRY.createMultiPolygon(polygons.toArray(Polygon[]::new));
    }

    static double[] smoothDepths(FloodTerrain terrain, boolean[] reached, double[] depths) {
        int columns = terrain.columns();
        int rows = terrain.rows();
        var wetLand = new boolean[depths.length];
        for (int cell = 0; cell < depths.length; cell++) {
            wetLand[cell] = reached[cell] && terrain.river()[cell] == 0;
        }
        var current = depths;
        var window = new double[9];
        for (int pass = 0; pass < 2; pass++) {
            var next = current.clone();
            for (int row = 0; row < rows; row++) {
                for (int column = 0; column < columns; column++) {
                    int cell = row * columns + column;
                    if (!wetLand[cell]) continue;
                    int count = 0;
                    for (int y = Math.max(0, row - 1); y <= Math.min(rows - 1, row + 1); y++) {
                        for (int x = Math.max(0, column - 1); x <= Math.min(columns - 1, column + 1); x++) {
                            int neighbor = y * columns + x;
                            if (!wetLand[neighbor]) continue;
                            // Do not transfer a color diagonally across a dry corner or the river.
                            if (!wetLand[row * columns + x] && !wetLand[y * columns + column]) continue;
                            window[count++] = current[neighbor];
                        }
                    }
                    Arrays.sort(window, 0, count);
                    next[cell] = (window[(count - 1) / 2] + window[count / 2]) / 2;
                }
            }
            current = next;
        }
        return current;
    }

    private static Outline outline(FloodTerrain terrain, boolean[] reached, double[] depths, double minimumDepth) {
        var strips = new ArrayList<Geometry>();
        boolean touchesEdge = false;
        for (int row = 0; row < terrain.rows(); row++) {
            int column = 0;
            while (column < terrain.columns()) {
                if (!floodedLand(terrain, reached, depths, row, column, minimumDepth)) {
                    column++;
                    continue;
                }
                int start = column;
                while (column < terrain.columns() && floodedLand(terrain, reached, depths, row, column, minimumDepth)) column++;
                touchesEdge |= row == 0 || row == terrain.rows() - 1 || start == 0 || column == terrain.columns();
                strips.add(GEOMETRY.toGeometry(new Envelope(
                        terrain.longitude(start), terrain.longitude(column),
                        terrain.latitude(row + 1), terrain.latitude(row))));
            }
        }
        if (strips.isEmpty()) {
            return new Outline(GEOMETRY.createMultiPolygon(), false);
        }

        Geometry union = UnaryUnionOp.union(strips);
        double minimumArea = terrain.step() * terrain.step() * 1.5;
        var visible = new ArrayList<Geometry>();
        for (int i = 0; i < union.getNumGeometries(); i++) {
            var polygon = (Polygon) union.getGeometryN(i);
            if (polygon.getArea() < minimumArea) continue;
            var holes = new ArrayList<LinearRing>();
            for (int hole = 0; hole < polygon.getNumInteriorRing(); hole++) {
                var interior = polygon.getInteriorRingN(hole);
                if (GEOMETRY.createPolygon(interior).getArea() >= minimumArea) holes.add(interior);
            }
            visible.add(GEOMETRY.createPolygon(polygon.getExteriorRing(), holes.toArray(LinearRing[]::new)));
        }
        if (visible.isEmpty()) {
            return new Outline(GEOMETRY.createMultiPolygon(), false);
        }

        Geometry outline = TopologyPreservingSimplifier.simplify(UnaryUnionOp.union(visible), terrain.step() * 0.8);
        return new Outline(outline, touchesEdge);
    }

    private static void addBand(List<Feature> features, Geometry geometry, double minDepthM, Double maxDepthM) {
        var polygons = new ArrayList<List<List<List<Double>>>>();
        for (var component : PolygonExtracter.getPolygons(geometry)) {
            var polygon = (Polygon) component;
            if (polygon.isEmpty()) continue;
            var rings = new ArrayList<List<List<Double>>>();
            rings.add(ring(polygon.getExteriorRing(), true));
            for (int hole = 0; hole < polygon.getNumInteriorRing(); hole++) {
                rings.add(ring(polygon.getInteriorRingN(hole), false));
            }
            polygons.add(rings);
        }
        if (polygons.isEmpty()) return;
        Map<String, Object> attributes = maxDepthM == null
                ? Map.of("minDepthM", minDepthM)
                : Map.of("minDepthM", minDepthM, "maxDepthM", maxDepthM);
        features.add(new Feature("Feature", attributes, new Shape("MultiPolygon", polygons)));
    }

    private static Extent extent(Status status, int anchors, Double surface, boolean edge, List<Feature> features) {
        return new Extent("FeatureCollection", status, anchors, surface, edge, SUPPORT_RADIUS_M, features);
    }

    private static double[] localDepths(FloodTerrain terrain, List<Anchor> anchors) {
        int count = terrain.elevationDm().length;
        var weights = new double[count];
        var levels = new double[count];
        var nearest = new double[count];
        Arrays.fill(nearest, Double.POSITIVE_INFINITY);
        int columns = terrain.columns();
        double stepY = terrain.step() * METERS_PER_DEGREE;
        double midLatitude = terrain.latitude(terrain.rows() / 2);
        double stepX = stepY * Math.cos(Math.toRadians(midLatitude));
        int rowRadius = (int) Math.ceil(SUPPORT_RADIUS_M / stepY);
        int columnRadius = (int) Math.ceil(SUPPORT_RADIUS_M / stepX);
        double supportSquared = (double) SUPPORT_RADIUS_M * SUPPORT_RADIUS_M;

        for (var anchor : anchors) {
            int anchorRow = anchor.cell() / columns;
            int anchorColumn = anchor.cell() % columns;
            for (int row = Math.max(0, anchorRow - rowRadius); row <= Math.min(terrain.rows() - 1, anchorRow + rowRadius); row++) {
                for (int column = Math.max(0, anchorColumn - columnRadius); column <= Math.min(columns - 1, anchorColumn + columnRadius); column++) {
                    double x = (column - anchorColumn) * stepX;
                    double y = (row - anchorRow) * stepY;
                    double distanceSquared = x * x + y * y;
                    if (distanceSquared > supportSquared) continue;
                    int cell = row * columns + column;
                    double weight = 1 / Math.max(distanceSquared, stepY * stepY);
                    // The water surface falls to the reading's ground level at the support edge, so the
                    // outline follows rising terrain instead of ending in a circle.
                    levels[cell] += (anchor.surface() - anchor.depth() * distanceSquared / supportSquared) * weight;
                    weights[cell] += weight;
                    nearest[cell] = Math.min(nearest[cell], distanceSquared);
                }
            }
        }
        var depths = new double[count];
        for (int cell = 0; cell < count; cell++) {
            short elevation = terrain.elevationDm()[cell];
            if (weights[cell] == 0 || elevation == FloodTerrain.NO_ELEVATION) {
                depths[cell] = Double.NEGATIVE_INFINITY;
                continue;
            }
            // Ground below the reading's level would otherwise stay deep right up to the edge; fade
            // the depth to zero at 1 km from the nearest reading so it shades out on all sides.
            depths[cell] = (levels[cell] / weights[cell] - elevation / 10.0) * (1 - nearest[cell] / supportSquared);
        }
        return depths;
    }

    private static boolean[] connectedCells(FloodTerrain terrain, double[] depths) {
        int columns = terrain.columns();
        int rows = terrain.rows();
        var reached = new boolean[depths.length];
        var queue = new int[depths.length];
        int tail = 0;
        for (int cell = 0; cell < depths.length; cell++) {
            if (terrain.river()[cell] != 0 && depths[cell] >= -1e-9) {
                reached[cell] = true;
                queue[tail++] = cell;
            }
        }
        for (int head = 0; head < tail; head++) {
            int cell = queue[head];
            int column = cell % columns;
            int row = cell / columns;
            if (column > 0) tail = enqueue(cell - 1, depths, reached, queue, tail);
            if (column + 1 < columns) tail = enqueue(cell + 1, depths, reached, queue, tail);
            if (row > 0) tail = enqueue(cell - columns, depths, reached, queue, tail);
            if (row + 1 < rows) tail = enqueue(cell + columns, depths, reached, queue, tail);
        }
        return reached;
    }

    private static int enqueue(int cell, double[] depths, boolean[] reached, int[] queue, int tail) {
        if (reached[cell] || depths[cell] < -1e-9) return tail;
        reached[cell] = true;
        queue[tail] = cell;
        return tail + 1;
    }

    private static boolean floodedLand(FloodTerrain terrain, boolean[] reached, double[] depths,
                                       int row, int column, double minimumDepth) {
        int cell = row * terrain.columns() + column;
        return reached[cell] && terrain.river()[cell] == 0 && depths[cell] + 1e-9 >= minimumDepth;
    }

    private static List<List<Double>> ring(LineString line, boolean exterior) {
        var points = line.getCoordinates();
        boolean forward = Orientation.isCCW(points) == exterior;
        var coordinates = new ArrayList<List<Double>>(points.length);
        for (int i = 0; i < points.length; i++) {
            var point = points[forward ? i : points.length - 1 - i];
            coordinates.add(List.of(point.x, point.y));
        }
        return coordinates;
    }
}
