package com.oop.backend.map;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.IntBinaryOperator;
import java.util.zip.GZIPOutputStream;

import static com.oop.backend.map.FloodTileStore.TILE_CELLS;

/** Writes synthetic 1° terrain tiles in the format built by scripts/prepare-thailand-flood-tiles.py. */
public final class FloodTileFixtures {
    private FloodTileFixtures() {}

    /** Both functions take (row, column) within the tile; elevation is in decimetres. */
    public static void write(Path directory, int south, int west,
                             IntBinaryOperator elevationDm, IntBinaryOperator water) throws IOException {
        Files.createDirectories(directory);
        var file = directory.resolve("N%02dE%03d.bin.gz".formatted(south, west));
        double half = 0.5 / TILE_CELLS;
        try (var output = new DataOutputStream(new BufferedOutputStream(
                new GZIPOutputStream(Files.newOutputStream(file)), 1 << 16))) {
            output.writeInt(0x464c4431);
            output.writeInt(TILE_CELLS);
            output.writeInt(TILE_CELLS);
            output.writeDouble(west - half);
            output.writeDouble(south + 1 + half);
            output.writeDouble(1.0 / TILE_CELLS);
            for (int row = 0; row < TILE_CELLS; row++) {
                for (int column = 0; column < TILE_CELLS; column++) output.writeShort(elevationDm.applyAsInt(row, column));
            }
            for (int row = 0; row < TILE_CELLS; row++) {
                for (int column = 0; column < TILE_CELLS; column++) output.writeByte(water.applyAsInt(row, column));
            }
        }
    }
}
