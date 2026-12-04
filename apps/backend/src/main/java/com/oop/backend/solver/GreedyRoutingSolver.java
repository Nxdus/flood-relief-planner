package com.oop.backend.solver;

import com.oop.backend.domain.Model.Node;
import com.oop.backend.domain.Model.RunStatus;
import com.oop.backend.solver.RoutingProblem.Mode;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class GreedyRoutingSolver implements RoutingSolver {
    private record Service(Node origin, Mode mode) {}
    private record Insertion(int index, int pendingIndex, double addedTime) {}

    @Override
    public Result solve(RoutingProblem problem, int timeLimitS, Cancellation cancellation) {
        var routes = new ArrayList<Route>();
        var remainders = new LinkedHashMap<Service, List<Delivery>>();
        var tripCounts = new HashMap<Mode, Integer>();
        var durations = new HashMap<Mode, Double>();

        for (var zone : problem.zones()) {
            cancellation.check();
            var service = shortestService(problem, zone.node());
            if (service == null) return infeasible("Greedy found no direct round trip for " + zone.node().name());
            int capacity = service.mode().capacity();
            int full = zone.demand() / capacity;
            if (full > problem.maxTrips() - tripCounts.getOrDefault(service.mode(), 0)) {
                return infeasible(service.mode().transport().code() + " exceeds maxTrips in the greedy plan");
            }
            for (int k = 0; k < full; k++) {
                cancellation.check();
                if (!add(problem, route(service, List.of(new Delivery(zone.node(), capacity))),
                        routes, tripCounts, durations)) return limit(service.mode());
            }
            if (zone.demand() % capacity > 0) {
                remainders.computeIfAbsent(service, ignored -> new ArrayList<>())
                        .add(new Delivery(zone.node(), zone.demand() % capacity));
            }
        }

        for (var entry : remainders.entrySet()) {
            var service = entry.getKey();
            var pending = entry.getValue();
            while (!pending.isEmpty()) {
                cancellation.check();
                var stops = new ArrayList<Delivery>();
                int space = service.mode().capacity();
                while (space > 0 && !pending.isEmpty()) {
                    var insertion = bestInsertion(service, stops, pending);
                    if (insertion == null) break;
                    var delivery = pending.get(insertion.pendingIndex());
                    int units = Math.min(space, delivery.units());
                    stops.add(insertion.index(), new Delivery(delivery.node(), units));
                    if (units == delivery.units()) pending.remove(insertion.pendingIndex());
                    else pending.set(insertion.pendingIndex(), new Delivery(delivery.node(), delivery.units() - units));
                    space -= units;
                }
                if (stops.isEmpty()) return infeasible("Greedy could not assemble a complete trip");
                if (!add(problem, route(service, stops), routes, tripCounts, durations)) return limit(service.mode());
            }
        }
        return new Result(RunStatus.FEASIBLE, routes, 0.0, null);
    }

    private Service shortestService(RoutingProblem problem, Node node) {
        Service best = null;
        double shortest = Double.POSITIVE_INFINITY;
        for (var mode : problem.modes()) {
            for (var origin : mode.origins()) {
                var out = mode.leg(origin.id(), node.id());
                var back = mode.leg(node.id(), origin.id());
                if (out != null && back != null && out.minutes() + back.minutes() < shortest) {
                    shortest = out.minutes() + back.minutes();
                    best = new Service(origin, mode);
                }
            }
        }
        return best;
    }

    private Insertion bestInsertion(Service service, List<Delivery> stops, List<Delivery> pending) {
        Insertion best = null;
        for (int candidate = 0; candidate < pending.size(); candidate++) {
            var delivery = pending.get(candidate);
            for (int i = 0; i <= stops.size(); i++) {
                long from = i == 0 ? service.origin().id() : stops.get(i - 1).node().id();
                long to = i == stops.size() ? service.origin().id() : stops.get(i).node().id();
                var first = service.mode().leg(from, delivery.node().id());
                var second = service.mode().leg(delivery.node().id(), to);
                if (first == null || second == null) continue;
                double prior = from == to ? 0 : service.mode().leg(from, to).minutes();
                double added = first.minutes() + second.minutes() - prior;
                if (best == null || added < best.addedTime()) best = new Insertion(i, candidate, added);
            }
        }
        return best;
    }

    private Route route(Service service, List<Delivery> stops) {
        return new Route(service.origin(), service.mode(), stops, service.mode().duration(service.origin(), stops));
    }

    private boolean add(RoutingProblem problem, Route route, List<Route> routes,
                        Map<Mode, Integer> counts, Map<Mode, Double> durations) {
        int count = counts.merge(route.mode(), 1, Integer::sum);
        double duration = durations.merge(route.mode(), route.duration(), Double::sum);
        var limit = route.mode().transport().totalTimeLimitMin();
        if (count > problem.maxTrips() || limit != null && duration > limit + 1e-8) return false;
        routes.add(route);
        return true;
    }

    private Result limit(Mode mode) {
        return infeasible(mode.transport().code() + " exceeds maxTrips or its total time budget in the greedy plan");
    }

    private Result infeasible(String message) { return Result.failure(RunStatus.INFEASIBLE, message); }
}
