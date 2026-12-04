package com.oop.backend.domain;

import java.util.List;

public final class Model {
    private Model() {}

    public enum NodeKind { DEPOT, COMMUNITY, LAUNCH_POINT }
    public enum ModeKind { ROAD, WATER, AIR }
    public enum LinkSource { OSM, CSV, MANUAL }
    public enum SolverKind { MILP, GREEDY }
    public enum RunStatus { QUEUED, RUNNING, OPTIMAL, FEASIBLE, INFEASIBLE, FAILED }

    public record Node(Long id, Integer nodeNo, NodeKind kind, String name,
                       Double latitude, Double longitude, Double capacityM3) {
        public boolean located() { return latitude != null && longitude != null; }
    }

    public record TransportMode(Long id, String code, String name, ModeKind kind, Double capacityKg,
                                FuzzyTriangular speedKmh, Double minWaterLevelM, Double maxWaterLevelM,
                                Double totalTimeLimitMin) {
        public boolean canServe(double waterLevel) {
            return (minWaterLevelM == null || waterLevel > minWaterLevelM)
                    && (maxWaterLevelM == null || waterLevel <= maxWaterLevelM);
        }

        public double travelMinutes(double distanceKm, double responseCoefficient) {
            var time = new FuzzyTriangular(60 * distanceKm / speedKmh.high(),
                    60 * distanceKm / speedKmh.mid(), 60 * distanceKm / speedKmh.low());
            return responseCoefficient * time.expectedValue();
        }
    }

    public record ReliefKit(Long id, String name, FuzzyTriangular weightKg, FuzzyTriangular volumeM3) {}

    public record Scenario(Long id, String name, String description, Integer sortOrder,
                           Double p1StageMinM, Double p1StageMaxM, Double responseTimeCoeff,
                           FuzzyTriangular evacuationProportion) {
        public int demandOf(int households, double alpha) {
            return evacuationProportion.remainingHouseholds(households, alpha);
        }
    }

    public record CommunityInput(Long nodeId, Integer households, Double waterLevelM) {}
    public record CommunityData(Node node, int households, double waterLevelM) {}
    public record ScenarioCommunity(long nodeId, int nodeNo, String name, int households,
                                    double waterLevelM, List<String> accessibleModes) {}
    public record Demand(long nodeId, int nodeNo, String name, int households, int kits) {}
    public record RoadLink(Long id, Long fromNodeId, Long toNodeId, Long modeId, Long scenarioId,
                           Double distanceKm, Boolean accessible, LinkSource source, String geometry) {}
}
