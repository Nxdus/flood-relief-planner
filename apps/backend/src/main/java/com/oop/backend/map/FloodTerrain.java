package com.oop.backend.map;

/** A north-up elevation grid in decimetres with a mask of rivers, canals and other water bodies. */
record FloodTerrain(int columns, int rows, double west, double north, double step,
                    short[] elevationDm, byte[] river) {
    static final short NO_ELEVATION = Short.MIN_VALUE;

    int cell(double latitude, double longitude) {
        int column = (int) Math.floor((longitude - west) / step);
        int row = (int) Math.floor((north - latitude) / step);
        return column >= 0 && column < columns && row >= 0 && row < rows ? row * columns + column : -1;
    }

    double longitude(int column) { return west + column * step; }
    double latitude(int row) { return north - row * step; }
}
