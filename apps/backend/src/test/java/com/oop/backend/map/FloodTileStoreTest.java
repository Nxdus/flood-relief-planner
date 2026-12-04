package com.oop.backend.map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;

import static com.oop.backend.map.FloodTileStore.TILE_CELLS;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FloodTileStoreTest {
    @Test
    void readsCellsAcrossATileEdgeAndLeavesMissingTilesEmpty(@TempDir Path directory) throws IOException {
        FloodTileFixtures.write(directory, 18, 98, (row, column) -> elevation(row, column),
                (row, column) -> column == TILE_CELLS - 1 ? 1 : 0);
        var store = new FloodTileStore(directory.toString());
        double cell = 1.0 / TILE_CELLS;

        // Two cells either side of 99° E, at the latitude of row 10 in N18E098.
        double latitude = 19 - 10 * cell;
        var terrain = store.window(latitude, 99 - 2 * cell, latitude, 99 + cell);

        assertEquals(4, terrain.columns());
        assertEquals(1, terrain.rows());
        assertEquals(elevation(10, 3598), terrain.elevationDm()[terrain.cell(latitude, 99 - 2 * cell)]);
        assertEquals(elevation(10, 3599), terrain.elevationDm()[terrain.cell(latitude, 99 - cell)]);
        assertEquals(FloodTerrain.NO_ELEVATION, terrain.elevationDm()[terrain.cell(latitude, 99)]);
        assertEquals(1, terrain.river()[terrain.cell(latitude, 99 - cell)]);
        assertEquals(0, terrain.river()[terrain.cell(latitude, 99 - 2 * cell)]);
    }

    private static short elevation(int row, int column) {
        return (short) (row * 7 + column % 1000);
    }
}
