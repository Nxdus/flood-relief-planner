package com.oop.backend.api;

public final class Checks {
    private Checks() {}

    public static <T> T required(String field, T value) {
        if (value == null) throw ApiError.invalid(field, "is required");
        return value;
    }

    public static String name(String field, String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw ApiError.invalid(field, "must contain between 1 and " + max + " characters");
        }
        return value;
    }

    public static double range(String field, Double value, double min, double max) {
        if (value == null || !Double.isFinite(value) || value < min || value > max) {
            throw ApiError.invalid(field, "must be between " + min + " and " + max);
        }
        return value;
    }

    public static double positive(String field, Double value) {
        if (value == null || !Double.isFinite(value) || value <= 0) {
            throw ApiError.invalid(field, "must be a finite positive number");
        }
        return value;
    }

    public static void coordinates(Double latitude, Double longitude) {
        if (latitude != null || longitude != null) {
            range("latitude", latitude, -90, 90);
            range("longitude", longitude, -180, 180);
        }
    }
}
