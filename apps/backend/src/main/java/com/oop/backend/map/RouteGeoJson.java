package com.oop.backend.map;

import com.oop.backend.domain.Model.Node;
import com.oop.backend.solver.RoutingSolver.Route;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class RouteGeoJson {
    private RouteGeoJson() {}

    public record TripInfo(long id, int number, Route route) {}
    public record Collection(String type, List<Feature> features) {}
    public record Feature(String type, Geometry geometry, Map<String, ?> properties) {}
    public record Geometry(String type, Object coordinates) {}
    private record Point(Node node, long delivered) {}

    public static Collection of(List<TripInfo> trips) {
        var features = new ArrayList<Feature>();
        var points = new LinkedHashMap<Long, Point>();
        for (var item : trips) {
            var route = item.route();
            var current = route.origin();
            var line = new ArrayList<List<Double>>();
            points.putIfAbsent(current.id(), new Point(current, 0));
            boolean complete = true;
            for (var stop : route.stops()) {
                complete &= appendLeg(route, current, stop.node(), line);
                current = stop.node();
                points.merge(current.id(), new Point(current, stop.units()),
                        (left, right) -> new Point(left.node(), left.delivered() + right.delivered()));
            }
            complete &= appendLeg(route, current, route.origin(), line);
            if (complete && line.size() >= 2) {
                features.add(new Feature("Feature", new Geometry("LineString", line), Map.of(
                        "tripId", item.id(), "tripNo", item.number(), "mode", route.mode().transport().code(),
                        "originNodeNo", route.origin().nodeNo(), "loadUnits", route.load(),
                        "durationMin", route.duration())));
            }
        }
        for (var point : points.values()) {
            if (point.node().located()) {
                features.add(new Feature("Feature", new Geometry("Point", coordinates(point.node())), Map.of(
                        "nodeNo", point.node().nodeNo(), "name", point.node().name(),
                        "deliveredUnits", point.delivered())));
            }
        }
        return new Collection("FeatureCollection", List.copyOf(features));
    }

    private static boolean appendLeg(Route route, Node from, Node to, List<List<Double>> line) {
        var leg = route.mode().leg(from.id(), to.id());
        List<List<Double>> segment = decode(leg.geometry());
        if (segment.size() < 2) {
            if (!from.located() || !to.located()) return false;
            segment = List.of(coordinates(from), coordinates(to));
        }
        int start = !line.isEmpty() && line.getLast().equals(segment.getFirst()) ? 1 : 0;
        line.addAll(segment.subList(start, segment.size()));
        if (line.size() == 1) line.add(line.getFirst());
        return true;
    }

    private static List<Double> coordinates(Node node) { return List.of(node.longitude(), node.latitude()); }

    private static List<List<Double>> decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) return List.of();
        var points = new ArrayList<List<Double>>();
        int[] index = {0};
        long latitude = 0;
        long longitude = 0;
        try {
            while (index[0] < encoded.length()) {
                latitude += component(encoded, index);
                longitude += component(encoded, index);
                if (Math.abs(latitude) > 9_000_000 || Math.abs(longitude) > 18_000_000) return List.of();
                points.add(List.of(longitude / 1e5, latitude / 1e5));
            }
        } catch (IllegalArgumentException error) {
            return List.of();
        }
        return points;
    }

    private static long component(String polyline, int[] index) {
        long value = 0;
        for (int shift = 0; shift <= 30 && index[0] < polyline.length(); shift += 5) {
            int part = polyline.charAt(index[0]++) - 63;
            if (part < 0 || part > 63) break;
            value |= (long) (part & 31) << shift;
            if (part < 32) return (value & 1) == 0 ? value >> 1 : ~(value >> 1);
        }
        throw new IllegalArgumentException("Invalid encoded polyline");
    }
}
