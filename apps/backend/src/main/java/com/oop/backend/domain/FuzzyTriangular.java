package com.oop.backend.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record FuzzyTriangular(Double low, Double mid, Double high) {
    public FuzzyTriangular {
        if (low == null || mid == null || high == null || !Double.isFinite(low)
                || !Double.isFinite(mid) || !Double.isFinite(high) || low > mid || mid > high) {
            throw new IllegalArgumentException("Fuzzy values must be finite and ordered low <= mid <= high");
        }
    }

    public record Interval(double lower, double upper) {}

    public Interval expectedInterval() {
        return new Interval(low / 2 + mid / 2, mid / 2 + high / 2);
    }

    public double expectedValue() {
        var interval = expectedInterval();
        return interval.lower() / 2 + interval.upper() / 2;
    }

    public double crispAt(double alpha) {
        return crispDecimal(alpha).doubleValue();
    }

    public int remainingHouseholds(int households, double alpha) {
        return BigDecimal.ONE.subtract(crispDecimal(alpha)).multiply(BigDecimal.valueOf(households))
                .setScale(0, RoundingMode.CEILING).intValueExact();
    }

    public BigDecimal crispDecimal(double alpha) {
        if (!Double.isFinite(alpha) || alpha < 0 || alpha > 1) {
            throw new IllegalArgumentException("alpha must be between 0 and 1");
        }
        var degree = BigDecimal.valueOf(alpha);
        var outer = BigDecimal.valueOf(low).multiply(BigDecimal.ONE.subtract(degree))
                .add(BigDecimal.valueOf(high).multiply(degree));
        return outer.add(BigDecimal.valueOf(mid)).divide(BigDecimal.TWO);
    }
}
