package com.oop.backend.solver;

import com.oop.backend.api.ApiError;
import com.oop.backend.data.DomainStore;
import com.oop.backend.domain.Model.*;
import com.oop.backend.map.HaversineProvider;
import com.oop.backend.solver.RoutingProblem.*;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;

@Component
public class CrispModelBuilder {
    private final DomainStore store;
    private final HaversineProvider air;

    public CrispModelBuilder(DomainStore store, HaversineProvider air) {
        this.store = store;
        this.air = air;
    }

    public RoutingProblem build(Scenario scenario, double alpha, List<TransportMode> transports, int maxTrips) {
        var communities = store.communities(scenario.id());
        var zones = communities.stream()
                .map(c -> new Zone(c.node(), scenario.demandOf(c.households(), alpha))).toList();
        var nodes = store.scenarioNodes(scenario.id());
        var depots = nodes.stream().filter(node -> node.kind() == NodeKind.DEPOT).toList();
        var launches = nodes.stream().filter(node -> node.kind() == NodeKind.LAUNCH_POINT && node.located()).toList();
        var kit = store.kit();
        var weight = kit.weightKg().crispDecimal(alpha);
        var volume = kit.volumeM3().crispDecimal(alpha);
        long totalDemand = zones.stream().mapToLong(Zone::demand).sum();
        var requiredVolume = volume.multiply(BigDecimal.valueOf(totalDemand));

        if (!zones.isEmpty() && depots.isEmpty()) throw ApiError.infeasible("At least one depot is required");
        for (var depot : depots) {
            if (requiredVolume.compareTo(BigDecimal.valueOf(depot.capacityM3())) > 0) {
                throw ApiError.infeasible("Depot " + label(depot) + " cannot hold the scenario's total kit volume");
            }
        }
        var links = store.effectiveCandidates(scenario.id());
        var modes = new ArrayList<Mode>();
        for (var transport : transports) {
            boolean airborne = transport.kind() == ModeKind.AIR;
            if (airborne && launches.isEmpty()) {
                throw ApiError.infeasible(transport.code() + " requires a launch point with coordinates");
            }
            int capacity = BigDecimal.valueOf(transport.capacityKg()).divideToIntegralValue(weight)
                    .min(BigDecimal.valueOf(Integer.MAX_VALUE)).intValueExact();
            if (capacity < 1) throw ApiError.infeasible(transport.code() + " cannot carry one relief kit");
            var origins = airborne ? launches : depots;
            var serveable = communities.stream().filter(c -> transport.canServe(c.waterLevelM()))
                    .map(c -> c.node().id()).collect(java.util.stream.Collectors.toSet());
            var legs = new LinkedHashMap<Arc, Leg>();
            for (var link : links) {
                if (link.modeId().equals(transport.id())) {
                    var key = new Arc(link.fromNodeId(), link.toNodeId());
                    if (!link.accessible()) legs.remove(key);
                    else legs.put(key, new Leg(transport.travelMinutes(link.distanceKm(),
                            scenario.responseTimeCoeff()), link.geometry()));
                }
            }
            // AIR takes its distances from coordinates. Explicit disabled AIR arcs still close a leg.
            if (airborne) addAirLegs(legs, links, transport, scenario, origins, zones);
            var originIds = origins.stream().map(Node::id).collect(java.util.stream.Collectors.toSet());
            legs.keySet().removeIf(arc -> !(serveable.contains(arc.from()) && serveable.contains(arc.to())
                    || originIds.contains(arc.from()) && serveable.contains(arc.to())
                    || serveable.contains(arc.from()) && originIds.contains(arc.to())));
            modes.add(new Mode(transport, capacity, origins, legs));
        }
        precheck(zones, modes, maxTrips);
        return new RoutingProblem(zones, modes, maxTrips);
    }

    private void addAirLegs(Map<Arc, Leg> legs, List<RoadLink> links, TransportMode mode, Scenario scenario,
                            List<Node> origins, List<Zone> zones) {
        var access = new HashMap<Arc, Boolean>();
        for (var link : links) {
            if (link.modeId().equals(mode.id())) {
                access.put(new Arc(link.fromNodeId(), link.toNodeId()), link.accessible());
            }
        }
        legs.clear();
        var nodes = new ArrayList<>(origins);
        zones.forEach(zone -> nodes.add(zone.node()));
        for (var from : nodes) {
            for (var to : nodes) {
                var arc = new Arc(from.id(), to.id());
                if (!from.id().equals(to.id()) && access.getOrDefault(arc, true)) {
                    air.leg(from, to).ifPresent(leg -> legs.put(arc,
                            new Leg(mode.travelMinutes(leg.distanceKm(), scenario.responseTimeCoeff()), null)));
                }
            }
        }
    }

    private void precheck(List<Zone> zones, List<Mode> modes, int maxTrips) {
        var service = new HashMap<Long, List<Mode>>();
        for (var mode : modes) {
            for (var origin : mode.origins()) {
                var forward = reachable(mode, origin.id(), false);
                var reverse = reachable(mode, origin.id(), true);
                for (long node : forward) {
                    if (node != origin.id() && reverse.contains(node)) {
                        var choices = service.computeIfAbsent(node, ignored -> new ArrayList<>());
                        if (!choices.contains(mode)) choices.add(mode);
                    }
                }
            }
        }
        var exclusiveDemand = new HashMap<Mode, Long>();
        for (var zone : zones) {
            var choices = service.getOrDefault(zone.node().id(), List.of());
            if (choices.isEmpty()) throw ApiError.infeasible("No accessible round-trip path for " + label(zone.node()));
            if (zone.demand() == 0) {
                throw ApiError.infeasible(label(zone.node()) + " needs zero kits, but every affected zone must receive a delivery");
            }
            if (choices.size() == 1) exclusiveDemand.merge(choices.getFirst(), (long) zone.demand(), Long::sum);
        }
        exclusiveDemand.forEach((mode, demand) -> {
            if (demand > (long) mode.capacity() * maxTrips) {
                throw ApiError.infeasible(mode.transport().code() + " needs more trip slots. Increase maxTrips.");
            }
        });
    }

    private Set<Long> reachable(Mode mode, long origin, boolean reverse) {
        var otherOrigins = mode.origins().stream().map(Node::id).filter(id -> id != origin).toList();
        var edges = new HashMap<Long, List<Long>>();
        for (var arc : mode.legs().keySet()) {
            long from = reverse ? arc.to() : arc.from();
            long to = reverse ? arc.from() : arc.to();
            if (!otherOrigins.contains(to)) edges.computeIfAbsent(from, ignored -> new ArrayList<>()).add(to);
        }
        var visited = new HashSet<Long>();
        var queue = new ArrayDeque<Long>();
        visited.add(origin);
        queue.add(origin);
        while (!queue.isEmpty()) {
            for (long next : edges.getOrDefault(queue.remove(), List.of())) {
                if (visited.add(next)) queue.add(next);
            }
        }
        return visited;
    }

    private String label(Node node) { return node.name() + " (node " + node.nodeNo() + ")"; }
}
