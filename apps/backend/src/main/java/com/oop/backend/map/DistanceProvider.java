package com.oop.backend.map;

import com.oop.backend.domain.Model.ModeKind;
import com.oop.backend.domain.Model.Node;

import java.util.Optional;

public interface DistanceProvider {
    ModeKind kind();
    Optional<Leg> leg(Node from, Node to);
    record Leg(double distanceKm, String geometry) {}
}
