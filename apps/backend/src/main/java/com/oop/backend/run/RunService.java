package com.oop.backend.run;

import com.oop.backend.api.ApiError;
import com.oop.backend.data.DomainStore;
import com.oop.backend.data.SampleDataService.RunsDeleted;
import com.oop.backend.domain.Model.*;
import com.oop.backend.solver.*;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.*;
import java.util.concurrent.*;

import static com.oop.backend.api.Checks.*;

@Service
public class RunService {
    private record Work(long id, SolverKind solver, int seconds, RoutingProblem problem) {}

    private final DomainStore domain;
    private final RunStore runs;
    private final CrispModelBuilder builder;
    private final MilpRoutingSolver milp;
    private final GreedyRoutingSolver greedy;
    private final ApplicationEventPublisher events;
    // Several workers, so a long MILP (e.g. Scenario 4–5 up to its time limit) does not hold up short runs.
    // Each SCIP solve is single-threaded; half the cores, capped at 4, keeps the web server responsive.
    private static final int WORKERS = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4);
    private final ExecutorService queue = Executors.newFixedThreadPool(WORKERS,
            Thread.ofPlatform().name("flood-routing-", 1).factory());
    private final Map<Long, RoutingSolver.Cancellation> cancellations = new ConcurrentHashMap<>();

    public RunService(DomainStore domain, RunStore runs, CrispModelBuilder builder, MilpRoutingSolver milp,
                      GreedyRoutingSolver greedy, ApplicationEventPublisher events) {
        this.domain = domain;
        this.runs = runs;
        this.builder = builder;
        this.milp = milp;
        this.greedy = greedy;
        this.events = events;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recover() { runs.failInterrupted(); }

    @Transactional
    public RunModels.Summary submit(RunModels.SolveRequest request) {
        long scenarioId = required("scenarioId", request.scenarioId());
        double alpha = range("alpha", request.alpha(), 0, 1);
        var solver = required("solver", request.solver());
        int maxTrips = request.maxTrips() == null ? 50 : request.maxTrips();
        if (maxTrips < 1) throw ApiError.invalid("maxTrips", "must be positive");
        int seconds = request.timeLimitS() == null ? 300 : request.timeLimitS();
        if (seconds < 1) throw ApiError.invalid("timeLimitS", "must be positive");

        domain.lockWrites();
        var scenario = domain.scenario(scenarioId);
        var availableModes = domain.modes();
        var requestedModes = request.modes();
        if (requestedModes == null && domain.count("""
                select count(*) from scenario_node s join node n on s.node_id=n.id
                where s.scenario_id=? and n.kind='LAUNCH_POINT' and n.latitude is not null and n.longitude is not null
                """, scenarioId) > 0) {
            requestedModes = availableModes.stream().map(TransportMode::code).toList();
        }
        var modes = selectModes(availableModes, requestedModes);
        var problem = builder.build(scenario, alpha, modes, maxTrips);
        var summary = runs.enqueue(scenarioId, solver, alpha, modes, problem,
                solver == SolverKind.MILP ? seconds : null);
        events.publishEvent(new Work(summary.id(), solver, seconds, problem));
        return summary;
    }

    static List<TransportMode> selectModes(List<TransportMode> available, List<String> requested) {
        if (requested == null) return available.stream().filter(mode -> mode.kind() != ModeKind.AIR).toList();
        if (requested.isEmpty()) throw ApiError.invalid("modes", "must contain at least one mode");
        var byCode = new HashMap<String, TransportMode>();
        available.forEach(mode -> byCode.put(mode.code(), mode));
        var result = new LinkedHashSet<TransportMode>();
        for (var code : requested) {
            var mode = byCode.get(code);
            if (mode == null) throw ApiError.invalid("modes", "Unknown mode " + code);
            result.add(mode);
        }
        return List.copyOf(result);
    }

    @TransactionalEventListener
    public void schedule(Work work) {
        var cancellation = new RoutingSolver.Cancellation();
        cancellations.put(work.id(), cancellation);
        queue.execute(() -> execute(work, cancellation));
    }

    private void execute(Work work, RoutingSolver.Cancellation cancellation) {
        long start = System.nanoTime();
        try {
            cancellation.check();
            if (!runs.start(work.id())) return;
            start = System.nanoTime();
            RoutingSolver solver = work.solver() == SolverKind.MILP ? milp : greedy;
            var result = solver.solve(work.problem(), work.seconds(), cancellation);
            cancellation.check();
            runs.finish(work.id(), result, elapsed(start));
        } catch (CancellationException ignored) {
            // Deletion removes the run. Shutdown recovery handles interrupted rows.
        } catch (RuntimeException | LinkageError error) {
            LoggerFactory.getLogger(getClass()).error("Routing run {} failed", work.id(), error);
            runs.finish(work.id(), RoutingSolver.Result.failure(RunStatus.FAILED, "The routing solver failed"),
                    elapsed(start));
        } finally {
            cancellations.remove(work.id());
        }
    }

    @Transactional
    public void delete(long id) {
        domain.lockWrites();
        domain.delete("Run", "delete from solver_run where id=?", id);
        events.publishEvent(new RunsDeleted(List.of(id)));
    }

    @TransactionalEventListener
    public void cancel(RunsDeleted deleted) {
        for (long id : deleted.ids()) {
            var cancellation = cancellations.get(id);
            if (cancellation != null) cancellation.cancel();
        }
    }

    @PreDestroy
    public void shutdown() {
        cancellations.values().forEach(RoutingSolver.Cancellation::cancel);
        queue.shutdownNow();
    }

    private static double elapsed(long start) { return (System.nanoTime() - start) / 1e9; }
}
