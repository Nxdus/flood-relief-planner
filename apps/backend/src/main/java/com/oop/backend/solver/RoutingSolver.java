package com.oop.backend.solver;

import com.oop.backend.domain.Model.Node;
import com.oop.backend.domain.Model.RunStatus;

import java.util.List;
import java.util.concurrent.CancellationException;

public interface RoutingSolver {
    Result solve(RoutingProblem problem, int timeLimitS, Cancellation cancellation);

    record Delivery(Node node, int units) {}
    record Route(Node origin, RoutingProblem.Mode mode, List<Delivery> stops, double duration) {
        public Route { stops = List.copyOf(stops); }
        public int load() { return stops.stream().mapToInt(Delivery::units).sum(); }
    }

    record Result(RunStatus status, List<Route> routes, Double bestBound, String message) {
        public Result { routes = List.copyOf(routes); }

        public static Result failure(RunStatus status, String message) {
            return new Result(status, List.of(), null, message);
        }
    }

    final class Cancellation {
        private boolean cancelled;
        private Runnable interrupt;

        public synchronized void cancel() {
            cancelled = true;
            if (interrupt != null) interrupt.run();
        }

        public synchronized void check() {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new CancellationException();
        }

        public synchronized void register(Runnable interrupt) {
            check();
            this.interrupt = interrupt;
        }

        public synchronized void clear() { interrupt = null; }
    }
}
