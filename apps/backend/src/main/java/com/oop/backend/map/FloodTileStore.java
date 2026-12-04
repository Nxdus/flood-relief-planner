package com.oop.backend.map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

/**
 * Reads windows from 1° FABDEM terrain tiles (see scripts/prepare-thailand-flood-tiles.py).
 * Tiles are pixel-is-point: cell centres lie on whole arc-seconds, so tile N18E098 holds the
 * centres from 98° to 98°59'59" east and from 19° down to 18°00'01" north.
 */
@Component
public class FloodTileStore implements FloodExtentService.TerrainSource {
    public static final int TILE_CELLS = 3600;
    private static final int MAGIC = 0x464c4431;
    private final Path directory;

    public FloodTileStore(@Value("${app.flood.tiles-dir:}") String directory) {
        this.directory = directory.isBlank() ? null : Path.of(directory);
    }

    @Override
    public FloodTerrain window(double south, double west, double north, double east) {
        int x0 = column(west);
        int y0 = row(north);
        int columns = column(east) - x0 + 1;
        int rows = row(south) - y0 + 1;
        var elevation = new short[columns * rows];
        var water = new byte[columns * rows];
        Arrays.fill(elevation, FloodTerrain.NO_ELEVATION);
        if (directory != null) {
            for (int tileY = Math.floorDiv(y0, TILE_CELLS); tileY <= Math.floorDiv(y0 + rows - 1, TILE_CELLS); tileY++) {
                for (int tileX = Math.floorDiv(x0, TILE_CELLS); tileX <= Math.floorDiv(x0 + columns - 1, TILE_CELLS); tileX++) {
                    var file = directory.resolve(tileName(tileY, tileX));
                    if (!Files.isRegularFile(file)) continue;
                    try {
                        copy(file, tileX * TILE_CELLS, tileY * TILE_CELLS, x0, y0, columns, rows, elevation, water);
                    } catch (IOException exception) {
                        throw new UncheckedIOException("Cannot read flood terrain tile " + file, exception);
                    }
                }
            }
        }
        double step = 1.0 / TILE_CELLS;
        return new FloodTerrain(columns, rows, (x0 - 0.5) * step, 90 - (y0 - 0.5) * step, step, elevation, water);
    }

    /** Global index of the cell whose centre is nearest to the longitude. */
    static int column(double longitude) { return (int) Math.floor(longitude * TILE_CELLS + 0.5); }

    /** Global index, counted south from 90° N, of the cell whose centre is nearest to the latitude. */
    static int row(double latitude) { return (int) Math.floor((90 - latitude) * TILE_CELLS + 0.5); }

    static String tileName(int tileY, int tileX) {
        int south = 89 - tileY;
        if (south < 0 || tileX < 0 || tileX >= 180) return "outside";
        return "N%02dE%03d.bin.gz".formatted(south, tileX);
    }

    private static void copy(Path file, int tileX0, int tileY0, int x0, int y0, int columns, int rows,
                             short[] elevation, byte[] water) throws IOException {
        int fromX = Math.max(x0, tileX0);
        int toX = Math.min(x0 + columns, tileX0 + TILE_CELLS);
        int fromY = Math.max(y0, tileY0);
        int toY = Math.min(y0 + rows, tileY0 + TILE_CELLS);
        try (var input = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(Files.newInputStream(file), 1 << 16), 1 << 16))) {
            if (input.readInt() != MAGIC || input.readInt() != TILE_CELLS || input.readInt() != TILE_CELLS) {
                throw new IOException("Not a " + TILE_CELLS + "-cell flood terrain tile");
            }
            double west = input.readDouble();
            double north = input.readDouble();
            double step = input.readDouble();
            double half = 0.5 / TILE_CELLS;
            if (Math.abs(west - (tileX0 / (double) TILE_CELLS - half)) > 1e-7
                    || Math.abs(north - (90 - tileY0 / (double) TILE_CELLS + half)) > 1e-7
                    || Math.abs(step - 1.0 / TILE_CELLS) > 1e-12) {
                throw new IOException("Tile origin does not match its file name");
            }

            var line = new byte[TILE_CELLS * 2];
            input.skipNBytes((long) (fromY - tileY0) * line.length);
            for (int y = fromY; y < toY; y++) {
                input.readFully(line);
                int target = (y - y0) * columns - x0;
                for (int x = fromX; x < toX; x++) {
                    int source = (x - tileX0) * 2;
                    elevation[target + x] = (short) ((line[source] << 8) | (line[source + 1] & 0xff));
                }
            }
            input.skipNBytes((long) (tileY0 + TILE_CELLS - toY) * line.length);
            input.skipNBytes((long) (fromY - tileY0) * TILE_CELLS);
            for (int y = fromY; y < toY; y++) {
                input.readFully(line, 0, TILE_CELLS);
                System.arraycopy(line, fromX - tileX0, water, (y - y0) * columns + fromX - x0, toX - fromX);
            }
        }
    }
}
