package com.oop.backend.solver;

import com.oop.backend.domain.FuzzyTriangular;
import com.oop.backend.domain.Model.*;
import com.oop.backend.solver.RoutingProblem.*;
import com.oop.backend.solver.RoutingSolver.Cancellation;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RoutingSolverTest {
    private final GreedyRoutingSolver greedy = new GreedyRoutingSolver();
    private final MilpRoutingSolver milp = new MilpRoutingSolver(greedy);
    private final Node depot = node(1, NodeKind.DEPOT);
    private final Node a = node(2, NodeKind.COMMUNITY);
    private final Node b = node(3, NodeKind.COMMUNITY);

    @Test
    void computesPaperCrispValuesAndRoundsDemandExactly() {
        var weight = new FuzzyTriangular(7.25, 14.83, 21.25);
        assertEquals(11.04, weight.expectedInterval().lower(), 1e-10);
        assertEquals(18.04, weight.expectedInterval().upper(), 1e-10);
        assertEquals(14.54, weight.expectedValue(), 1e-10);
        assertEquals(14.54, weight.crispAt(0.5), 1e-10);
        assertTrue(weight.crispAt(0.8) > weight.crispAt(0.2));
        assertEquals(825, (int) (12000 / weight.crispAt(0.5)));
        assertEquals(68, (int) (1000 / weight.crispAt(0.5)));
        assertEquals(1, (int) (25 / weight.crispAt(0.5)));
        var evacuation = new FuzzyTriangular(0.0, 0.15, 0.25);
        assertEquals(28, evacuation.remainingHouseholds(32, 0.4));
        assertTrue(evacuation.remainingHouseholds(32, 0.75) < evacuation.remainingHouseholds(32, 0.25));
    }

    @Test
    void optimizesDirectedRouteAndMatchesOrBeatsGreedy() {
        var mode = mode(ModeKind.ROAD, 10, null, Map.of(
                new Arc(1, 2), leg(1), new Arc(2, 3), leg(1), new Arc(3, 1), leg(1),
                new Arc(1, 3), leg(5), new Arc(3, 2), leg(5), new Arc(2, 1), leg(5)));
        var problem = new RoutingProblem(List.of(new Zone(a, 3), new Zone(b, 3)), List.of(mode), 3);
        var heuristic = greedy.solve(problem, 5, new Cancellation());
        var exact = milp.solve(problem, 5, new Cancellation());
        assertEquals(RunStatus.FEASIBLE, heuristic.status());
        assertEquals(RunStatus.OPTIMAL, exact.status());
        assertEquals(3, exact.bestBound(), 1e-9);
        assertEquals(1, exact.routes().size());
        assertEquals(List.of(a, b), exact.routes().getFirst().stops().stream().map(RoutingSolver.Delivery::node).toList());
        assertTrue(heuristic.routes().stream().mapToDouble(RoutingSolver.Route::duration).sum() >= exact.bestBound());
    }

    @Test
    void splitsBoatDemandAndEnforcesModeTimeLimits() {
        var legs = Map.of(new Arc(1, 2), leg(1), new Arc(2, 1), leg(1));
        var mode = mode(ModeKind.WATER, 68, 6.0, legs);
        var result = milp.solve(new RoutingProblem(List.of(new Zone(a, 150)), List.of(mode), 3), 5, new Cancellation());
        assertEquals(RunStatus.OPTIMAL, result.status());
        assertEquals(3, result.routes().size());
        assertEquals(150, result.routes().stream().mapToInt(RoutingSolver.Route::load).sum());
        assertTrue(result.routes().stream().allMatch(route -> route.load() > 0 && route.load() <= 68));

        var tooSlow = mode(ModeKind.WATER, 68, 5.9, legs);
        assertEquals(RunStatus.INFEASIBLE, milp.solve(new RoutingProblem(List.of(new Zone(a, 150)),
                List.of(tooSlow), 3), 5, new Cancellation()).status());
    }

    @Test
    void packsSplitRemaindersWithinSharedTripSlots() {
        var c = node(4, NodeKind.COMMUNITY);
        var legs = new LinkedHashMap<Arc, Leg>();
        for (long from = 1; from <= 4; from++) {
            for (long to = 1; to <= 4; to++) {
                if (from != to) legs.put(new Arc(from, to), leg(1));
            }
        }
        var mode = mode(ModeKind.ROAD, 6, null, legs);
        var problem = new RoutingProblem(List.of(new Zone(a, 4), new Zone(b, 4), new Zone(c, 4)),
                List.of(mode), 2);
        for (var solver : List.of(greedy, milp)) {
            var result = solver.solve(problem, 5, new Cancellation());
            assertEquals(2, result.routes().size());
            assertEquals(12, result.routes().stream().mapToInt(RoutingSolver.Route::load).sum());
        }
    }

    private Mode mode(ModeKind kind, int capacity, Double time, Map<Arc, Leg> legs) {
        var transport = new TransportMode(1L, "TRANSPORT", "Transport", kind, (double) capacity,
                new FuzzyTriangular(30.0, 30.0, 30.0), null, null, time);
        return new Mode(transport, capacity, List.of(depot), legs);
    }

    private static Node node(long id, NodeKind kind) {
        return new Node(id, (int) id, kind, "Node " + id, null, null, kind == NodeKind.DEPOT ? 1000.0 : null);
    }

    private static Leg leg(double time) { return new Leg(time, null); }
}
