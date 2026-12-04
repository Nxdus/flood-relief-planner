package com.oop.backend.run;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.oop.backend.domain.Model.RunStatus;
import com.oop.backend.domain.Model.SolverKind;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class RunModels {
    private RunModels() {}

    public record SolveRequest(Long scenarioId, Double alpha, SolverKind solver, Integer timeLimitS,
                               List<String> modes, Integer maxTrips) {}

    public record Summary(long id, long scenarioId, SolverKind solver, double alpha, Integer timeLimitS,
                          List<String> modes, int maxTrips, RunStatus status, String message,
                          Double objectiveMin, Double bestBoundMin, Double runtimeS, Instant createdAt,
                          Integer totalTrips) {}

    public record Detail(@JsonUnwrapped Summary summary, List<Trip> trips, Map<String, Double> durationByMode) {}
    public record Trip(long id, int tripNo, long originId, int originNodeNo, String mode,
                       int loadUnits, double durationMin, List<Stop> stops) {}
    public record Stop(int seq, long nodeId, int nodeNo, String name, int deliveredUnits) {}
}
