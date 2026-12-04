package com.oop.backend.map;

import com.oop.backend.domain.Model.ModeKind;
import com.oop.backend.domain.Model.Node;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
class GraphHopperRoadProvider implements DistanceProvider {
    private final GraphHopperNetwork network;

    GraphHopperRoadProvider(GraphHopperNetwork network) { this.network = network; }

    @Override
    public ModeKind kind() { return ModeKind.ROAD; }

    @Override
    public Optional<Leg> leg(Node from, Node to) { return network.leg("road", from, to); }
}
