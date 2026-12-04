package com.oop.backend.solver;

import com.oop.backend.domain.Model.Node;
import com.oop.backend.domain.Model.TransportMode;

import java.util.List;
import java.util.Map;

public record RoutingProblem(List<Zone> zones, List<Mode> modes, int maxTrips) {
    public RoutingProblem {
        zones = List.copyOf(zones);
        modes = List.copyOf(modes);
    }

    public record Zone(Node node, int demand) {}
    public record Arc(long from, long to) {}
    public record Leg(double minutes, String geometry) {}

    public record Mode(TransportMode transport, int capacity, List<Node> origins, Map<Arc, Leg> legs) {
        public Mode {
            origins = List.copyOf(origins);
            legs = Map.copyOf(legs);
        }

        public Leg leg(long from, long to) { return legs.get(new Arc(from, to)); }

        public double duration(Node origin, List<RoutingSolver.Delivery> stops) {
            long previous = origin.id();
            double duration = 0;
            for (var stop : stops) {
                duration += leg(previous, stop.node().id()).minutes();
                previous = stop.node().id();
            }
            return duration + leg(previous, origin.id()).minutes();
        }
    }
}
