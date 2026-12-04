package com.oop.backend.map;

import com.oop.backend.domain.Model.CommunityData;
import com.oop.backend.domain.Model.Node;
import com.oop.backend.domain.Model.NodeKind;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FloodExtentServiceTest {
    private static final double STEP = 0.00025;
    private final FloodTerrain terrain = new FloodTerrain(5, 3, 0, 3 * STEP, STEP,
            new short[] {100, 103, 109, 100, 100, 100, 103, 105, 100, 100, 100, 103, 109, 100, 100},
            new byte[] {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0});

    @Test
    void higherDepthConnectsLandAcrossAnElevationBarrier() {
        var low = FloodExtentService.estimate(terrain, List.of(reading(1.5, 0.1)));
        var high = FloodExtentService.estimate(terrain, List.of(reading(1.5, 0.5)));

        assertEquals(FloodExtentService.Status.ESTIMATED, low.status());
        assertEquals(1, low.anchorCount());
        assertEquals(10.4, low.waterSurfaceM(), 1e-9);
        assertEquals(2 * STEP, eastEdge(low), 1e-9);
        assertEquals(5 * STEP, eastEdge(high), 1e-9);
    }

    @Test
    void leavesDistantLowGroundOutsideTheObservationRadius() {
        int columns = 100;
        var elevations = new short[columns * 3];
        Arrays.fill(elevations, (short) 100);
        var river = new byte[elevations.length];
        for (int row = 0; row < 3; row++) river[row * columns] = 1;
        var largeTerrain = new FloodTerrain(columns, 3, 0, 3 * STEP, STEP, elevations, river);
        var extent = FloodExtentService.estimate(largeTerrain, List.of(reading(1.5, 0.5)));

        assertEquals(FloodExtentService.Status.ESTIMATED, extent.status());
        assertEquals(1000, extent.supportRadiusM());
        assertEquals(37 * STEP, eastEdge(extent), 1e-9);
    }

    @Test
    void tapersTheReportedDepthToZeroAtTheSupportEdge() {
        int columns = 100;
        var elevations = new short[columns * 3];
        Arrays.fill(elevations, (short) 100);
        var river = new byte[elevations.length];
        for (int row = 0; row < 3; row++) river[row * columns] = 1;
        var flat = new FloodTerrain(columns, 3, 0, 3 * STEP, STEP, elevations, river);

        var extent = FloodExtentService.estimate(flat, List.of(reading(1.5, 0.8)));

        // On flat ground 0.8 m × (1 − (d / 1 km)²)² stays at least 0.5 m to about 457 m (16.4 cells).
        var shallow = extent.features().stream().filter(feature -> feature.properties().get("minDepthM").equals(0.0)).toList();
        var deeper = extent.features().stream().filter(feature -> feature.properties().get("minDepthM").equals(0.5)).toList();
        assertEquals(1, shallow.size());
        assertEquals(1, deeper.size());
        assertEquals(37 * STEP, eastEdge(shallow), 1e-9);
        assertTrue(eastEdge(deeper) > 15 * STEP && eastEdge(deeper) < 19 * STEP, () -> "edge " + eastEdge(deeper) / STEP);
    }

    @Test
    void separatesConnectedLandIntoThreeDepthBands() {
        int columns = 7;
        int rows = 4;
        var elevations = new short[columns * rows];
        var river = new byte[elevations.length];
        for (int row = 0; row < rows; row++) {
            System.arraycopy(new short[] {100, 112, 112, 107, 107, 100, 100},
                    0, elevations, row * columns, columns);
            river[row * columns] = 1;
        }
        var terrain = new FloodTerrain(columns, rows, 0, rows * STEP, STEP, elevations, river);
        var extent = FloodExtentService.estimate(terrain, List.of(reading(1.5, 0.2)));

        assertEquals(List.of(0.0, 0.5, 1.0),
                extent.features().stream().map(feature -> feature.properties().get("minDepthM")).toList());
        assertEquals(columns * STEP, eastEdge(extent), 1e-9);
    }

    @Test
    void smoothsIsolatedDepthSpikesWithoutCrossingTheRiverOrDryLand() {
        int columns = 6;
        int rows = 3;
        var reached = new boolean[columns * rows];
        var depths = new double[reached.length];
        var river = new byte[reached.length];
        for (int row = 0; row < rows; row++) {
            int start = row * columns;
            Arrays.fill(reached, start, start + columns, true);
            depths[start] = depths[start + 1] = 0.2;
            river[start + 2] = 1;
            depths[start + 2] = 3;
            reached[start + 3] = false;
            depths[start + 3] = -1;
            depths[start + 4] = depths[start + 5] = 1.3;
        }
        depths[columns + 1] = 2;
        var terrain = new FloodTerrain(columns, rows, 0, rows * STEP, STEP, new short[reached.length], river);

        var smoothed = FloodExtentService.smoothDepths(terrain, reached, depths);

        assertEquals(2, depths[columns + 1]);
        assertEquals(0.2, smoothed[columns + 1], 1e-9);
        assertEquals(3, smoothed[columns + 2]);
        assertEquals(-1, smoothed[columns + 3]);
        assertEquals(1.3, smoothed[columns + 4], 1e-9);
    }

    @Test
    void returnsNoExtentWithoutAFloodedCommunity() {
        var result = FloodExtentService.estimate(terrain, List.of(reading(1.5, 0)));
        assertEquals(FloodExtentService.Status.NO_ANCHORS, result.status());
        assertTrue(result.features().isEmpty());
    }

    @Test
    void reportsMissingTerrainForFloodedCommunitiesOutsideTheTiles() {
        var result = FloodExtentService.estimate(terrain, List.of(reading(1.5, 0), reading(20, 2)));
        assertEquals(FloodExtentService.Status.NO_TERRAIN, result.status());
        assertTrue(result.features().isEmpty());
    }

    @Test
    void estimatesDistantDistrictsInSeparateWindows() {
        var windows = new ArrayList<double[]>();
        FloodExtentService.TerrainSource source = (south, west, north, east) -> {
            windows.add(new double[] {south, west, north, east});
            return terrain;
        };
        var near = new CommunityData(new Node(1L, 1, NodeKind.COMMUNITY, "Near", 18.79, 98.99, null), 10, 1);
        var nearby = new CommunityData(new Node(2L, 2, NodeKind.COMMUNITY, "Nearby", 18.80, 98.99, null), 10, 1);
        var far = new CommunityData(new Node(3L, 3, NodeKind.COMMUNITY, "Far", 13.75, 100.5, null), 10, 1);

        FloodExtentService.estimate(source, List.of(near, nearby, far));

        assertEquals(2, windows.size());
        assertTrue(windows.stream().anyMatch(box -> box[0] < 18.79 && box[2] > 18.80));
        assertTrue(windows.stream().anyMatch(box -> box[0] < 13.75 && box[2] > 13.75));
    }

    private static CommunityData reading(double longitude, double depth) {
        return new CommunityData(new Node(1L, 1, NodeKind.COMMUNITY, "District", 1.5 * STEP, longitude * STEP, null), 10, depth);
    }

    private static double eastEdge(FloodExtentService.Extent extent) {
        return eastEdge(extent.features());
    }

    private static double eastEdge(List<FloodExtentService.Feature> features) {
        return features.stream().flatMap(feature -> feature.geometry().coordinates().stream())
                .flatMap(List::stream).flatMap(List::stream)
                .mapToDouble(point -> point.getFirst()).max().orElseThrow();
    }
}
