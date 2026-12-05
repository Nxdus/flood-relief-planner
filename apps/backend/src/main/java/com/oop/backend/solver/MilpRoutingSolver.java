package com.oop.backend.solver;

import com.google.ortools.Loader;
import com.google.ortools.linearsolver.MPConstraint;
import com.google.ortools.linearsolver.MPSolver;
import com.google.ortools.linearsolver.MPSolverParameters;
import com.google.ortools.linearsolver.MPVariable;
import com.oop.backend.domain.Model.ModeKind;
import com.oop.backend.domain.Model.Node;
import com.oop.backend.domain.Model.RunStatus;
import com.oop.backend.solver.RoutingProblem.Arc;
import com.oop.backend.solver.RoutingProblem.Mode;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class MilpRoutingSolver implements RoutingSolver {
    private static final double INF = Double.POSITIVE_INFINITY;
    /** SCIP stops once the incumbent is within 2% of the best bound. */
    static final double RELATIVE_GAP = 0.02;
    /** A smaller remaining gap counts as proved optimal. */
    private static final double OPTIMAL_GAP = 1e-6;
    private final GreedyRoutingSolver greedy;

    public MilpRoutingSolver(GreedyRoutingSolver greedy) { this.greedy = greedy; }

    @Override
    public Result solve(RoutingProblem problem, int timeLimitS, Cancellation cancellation) {
        if (problem.zones().isEmpty()) return new Result(RunStatus.OPTIMAL, List.of(), 0.0, null);
        cancellation.check();
        Loader.loadNativeLibraries();
        var solver = MPSolver.createSolver("SCIP");
        if (solver == null) return Result.failure(RunStatus.FAILED, "SCIP is unavailable");
        try {
            var model = new Model(solver, problem);
            model.build(cancellation);
            model.hint(greedy.solve(problem, timeLimitS, cancellation));
            solver.setTimeLimit(timeLimitS * 1000L);
            cancellation.register(solver::interruptSolve);
            var parameters = new MPSolverParameters();
            parameters.setDoubleParam(MPSolverParameters.DoubleParam.RELATIVE_MIP_GAP, RELATIVE_GAP);
            var status = solver.solve(parameters);
            cancellation.check();
            return switch (status) {
                case OPTIMAL, FEASIBLE -> {
                    var routes = model.routes();
                    // OR-Tools also reports OPTIMAL when SCIP stops at the gap limit, so check the gap itself.
                    double objective = solver.objective().value();
                    double bound = Math.min(objective, Math.max(0, solver.objective().bestBound()));
                    boolean optimal = objective - bound <= OPTIMAL_GAP * Math.max(1, Math.abs(objective));
                    yield new Result(optimal ? RunStatus.OPTIMAL : RunStatus.FEASIBLE, routes,
                            optimal ? objective : bound, null);
                }
                case INFEASIBLE -> Result.failure(RunStatus.INFEASIBLE, "SCIP proved the routing model infeasible");
                case NOT_SOLVED -> Result.failure(RunStatus.FAILED, "SCIP ended without an incumbent solution");
                default -> Result.failure(RunStatus.FAILED, "SCIP returned " + status);
            };
        } finally {
            cancellation.clear();
            solver.delete();
        }
    }

    private record Visit(MPVariable used, MPVariable delivered, MPVariable sequence,
                         MPConstraint incoming, MPConstraint balance) {}
    private record Slot(Mode mode, MPVariable used, Map<Arc, MPVariable> arcs, Map<Long, Visit> visits) {}

    private static final class Model {
        private final MPSolver solver;
        private final RoutingProblem problem;
        private final Map<Long, Node> communities = new LinkedHashMap<>();
        private final Map<Long, MPConstraint> demands = new HashMap<>();
        private final Map<Long, MPConstraint> depotChoices = new HashMap<>();
        private final Map<Arc, MPConstraint> firstLegLimits = new HashMap<>();
        private final Map<Arc, MPVariable> assignments = new HashMap<>();
        private final List<MPVariable> variables = new ArrayList<>();
        private final List<Slot> slots = new ArrayList<>();

        Model(MPSolver solver, RoutingProblem problem) {
            this.solver = solver;
            this.problem = problem;
        }

        void build(Cancellation cancellation) {
            long totalDemand = 0;
            for (var zone : problem.zones()) {
                long id = zone.node().id();
                communities.put(id, zone.node());
                demands.put(id, solver.makeConstraint(zone.demand(), zone.demand()));
                depotChoices.put(id, solver.makeConstraint(0, 1));
                totalDemand += zone.demand();
            }
            int size = (int) Math.min(totalDemand, problem.maxTrips());
            for (var mode : problem.modes()) {
                Double limit = mode.transport().totalTimeLimitMin();
                var timeBudget = limit == null ? null : solver.makeConstraint(0, limit);
                var reachable = new HashSet<Long>();
                for (var arc : mode.legs().keySet()) {
                    reachable.add(arc.from());
                    reachable.add(arc.to());
                }
                var arcs = mode.legs().keySet().stream()
                        .sorted(Comparator.comparingLong(Arc::from).thenComparingLong(Arc::to)).toList();
                MPVariable previous = null;
                for (int k = 0; k < size && !arcs.isEmpty(); k++) {
                    cancellation.check();
                    var slot = buildSlot(mode, reachable, arcs, timeBudget, previous);
                    slots.add(slot);
                    previous = slot.used();
                }
            }
            solver.objective().setMinimization();
        }

        private Slot buildSlot(Mode mode, Set<Long> reachable, List<Arc> arcs, MPConstraint timeBudget,
                               MPVariable previous) {
            var used = variable(0, 1);
            var departure = solver.makeConstraint(0, 0);
            departure.setCoefficient(used, -1);
            if (previous != null) {
                var symmetry = solver.makeConstraint(-INF, 0);
                symmetry.setCoefficient(used, 1);
                symmetry.setCoefficient(previous, -1);
            }
            var origins = new HashMap<Long, MPConstraint>();
            for (var origin : mode.origins()) origins.put(origin.id(), solver.makeConstraint(0, 0));
            var capacity = solver.makeConstraint(-INF, 0);
            capacity.setCoefficient(used, -mode.capacity());
            var visits = buildVisits(mode, reachable, capacity);
            var variablesByArc = new LinkedHashMap<Arc, MPVariable>();
            for (var arc : arcs) {
                var x = variable(0, 1);
                variablesByArc.put(arc, x);
                double time = mode.legs().get(arc).minutes();
                solver.objective().setCoefficient(x, time);
                if (timeBudget != null) timeBudget.setCoefficient(x, time);
                var fromVisit = visits.get(arc.from());
                var toVisit = visits.get(arc.to());
                if (fromVisit == null) {
                    departure.setCoefficient(x, 1);
                    origins.get(arc.from()).setCoefficient(x, 1);
                    if (mode.transport().kind() != ModeKind.AIR) firstLeg(arc).setCoefficient(x, 1);
                } else {
                    fromVisit.balance().setCoefficient(x, -1);
                }
                if (toVisit == null) {
                    origins.get(arc.to()).setCoefficient(x, -1);
                } else {
                    toVisit.incoming().setCoefficient(x, 1);
                    toVisit.balance().setCoefficient(x, 1);
                }
                if (fromVisit != null && toVisit != null) {
                    // Eq. 18 rules out disconnected community cycles, including zero-time cycles.
                    int n = communities.size();
                    var order = solver.makeConstraint(-INF, n - 1);
                    order.setCoefficient(fromVisit.sequence(), 1);
                    order.setCoefficient(toVisit.sequence(), -1);
                    order.setCoefficient(x, n);
                }
            }
            return new Slot(mode, used, variablesByArc, visits);
        }

        private Map<Long, Visit> buildVisits(Mode mode, Set<Long> reachable, MPConstraint capacity) {
            var visits = new LinkedHashMap<Long, Visit>();
            for (var zone : problem.zones()) {
                long id = zone.node().id();
                if (!reachable.contains(id)) continue;
                int upper = Math.min(zone.demand(), mode.capacity());
                var visit = variable(0, 1);
                var delivered = variable(0, upper);
                var sequence = variable(1, communities.size());
                var incoming = solver.makeConstraint(0, 0);
                incoming.setCoefficient(visit, -1);
                var balance = solver.makeConstraint(0, 0);
                var minDelivery = solver.makeConstraint(0, INF);
                minDelivery.setCoefficient(delivered, 1);
                minDelivery.setCoefficient(visit, -1);
                var maxDelivery = solver.makeConstraint(-INF, 0);
                maxDelivery.setCoefficient(delivered, 1);
                maxDelivery.setCoefficient(visit, -upper);
                demands.get(id).setCoefficient(delivered, 1);
                capacity.setCoefficient(delivered, 1);
                // Eqs. 11 and 30 are projected out. The load on each arc equals the
                // remaining deliveries on its connected route, bounded by Eq. 29.
                visits.put(id, new Visit(visit, delivered, sequence, incoming, balance));
            }
            return visits;
        }

        private MPConstraint firstLeg(Arc arc) {
            return firstLegLimits.computeIfAbsent(arc, key -> {
                var selected = variable(0, 1);
                assignments.put(key, selected);
                depotChoices.get(key.to()).setCoefficient(selected, 1);
                var limit = solver.makeConstraint(-INF, 0);
                limit.setCoefficient(selected, -problem.maxTrips());
                return limit;
            });
        }

        private MPVariable variable(int min, int max) {
            var variable = solver.makeIntVar(min, max, "");
            variables.add(variable);
            return variable;
        }

        void hint(Result result) {
            if (result.status() != RunStatus.FEASIBLE) return;
            var byMode = new HashMap<Mode, ArrayDeque<Route>>();
            for (var route : result.routes()) {
                byMode.computeIfAbsent(route.mode(), ignored -> new ArrayDeque<>()).add(route);
            }
            var values = new double[variables.size()];
            for (var slot : slots) {
                for (var visit : slot.visits().values()) values[visit.sequence().index()] = 1;
                var queue = byMode.get(slot.mode());
                if (queue == null || queue.isEmpty()) continue;
                var route = queue.remove();
                values[slot.used().index()] = 1;
                long previous = route.origin().id();
                int sequence = 0;
                var assignment = assignments.get(new Arc(previous, route.stops().getFirst().node().id()));
                if (slot.mode().transport().kind() != ModeKind.AIR && assignment != null) values[assignment.index()] = 1;
                for (var stop : route.stops()) {
                    long id = stop.node().id();
                    values[slot.arcs().get(new Arc(previous, id)).index()] = 1;
                    var visit = slot.visits().get(id);
                    values[visit.used().index()] = 1;
                    values[visit.delivered().index()] = stop.units();
                    values[visit.sequence().index()] = ++sequence;
                    previous = id;
                }
                values[slot.arcs().get(new Arc(previous, route.origin().id())).index()] = 1;
            }
            solver.setHint(variables.toArray(MPVariable[]::new), values);
        }

        List<Route> routes() {
            var result = new ArrayList<Route>();
            for (var slot : slots) {
                if (slot.used().solutionValue() < 0.5) continue;
                var next = new HashMap<Long, Long>();
                slot.arcs().forEach((arc, variable) -> {
                    if (variable.solutionValue() > 0.5) next.put(arc.from(), arc.to());
                });
                var origin = slot.mode().origins().stream().filter(node -> next.containsKey(node.id()))
                        .findFirst().orElseThrow();
                var stops = new ArrayList<Delivery>();
                long current = next.get(origin.id());
                while (current != origin.id()) {
                    int units = (int) Math.round(slot.visits().get(current).delivered().solutionValue());
                    stops.add(new Delivery(communities.get(current), units));
                    current = next.get(current);
                }
                result.add(new Route(origin, slot.mode(), stops, slot.mode().duration(origin, stops)));
            }
            return result;
        }
    }
}
