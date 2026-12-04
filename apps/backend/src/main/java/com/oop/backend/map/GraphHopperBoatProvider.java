package com.oop.backend.map;

import com.oop.backend.domain.Model.ModeKind;
import com.oop.backend.domain.Model.Node;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
class GraphHopperBoatProvider implements DistanceProvider {
    private final GraphHopperNetwork network;

    GraphHopperBoatProvider(GraphHopperNetwork network) { this.network = network; }

    @Override
    public ModeKind kind() { return ModeKind.WATER; }

    @Override
    public Optional<Leg> leg(Node from, Node to) { return network.leg("water", from, to); }
}
