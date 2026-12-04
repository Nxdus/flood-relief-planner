package com.oop.backend.map;

import com.oop.backend.domain.Model.ModeKind;
import com.oop.backend.domain.Model.Node;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class HaversineProvider implements DistanceProvider {
    @Override
    public ModeKind kind() { return ModeKind.AIR; }

    @Override
    public Optional<Leg> leg(Node from, Node to) {
        if (!from.located() || !to.located()) return Optional.empty();
        double lat1 = Math.toRadians(from.latitude());
        double lat2 = Math.toRadians(to.latitude());
        double deltaLon = Math.toRadians(to.longitude() - from.longitude());
        double sinLat = Math.sin((lat2 - lat1) / 2);
        double sinLon = Math.sin(deltaLon / 2);
        double a = sinLat * sinLat + Math.cos(lat1) * Math.cos(lat2) * sinLon * sinLon;
        return Optional.of(new Leg(12742.0 * Math.asin(Math.sqrt(Math.clamp(a, 0, 1))), null));
    }
}
