package com.oop.backend.run;

import com.oop.backend.api.ApiError;
import com.oop.backend.data.DomainStore;
import com.oop.backend.data.ReferenceService;
import com.oop.backend.domain.FuzzyTriangular;
import com.oop.backend.domain.Model.*;
import com.oop.backend.map.RoadNetworkService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

import static com.oop.backend.api.Checks.*;

@Service
public class PlannerRunService {
    public record Point(NodeKind kind, String name, Double latitude, Double longitude,
                        Double capacityM3, Integer households, Double waterLevelM) {}
    public record Request(String name, Double alpha, Double evacuationPercent, List<Point> points) {}

    private final DomainStore store;
    private final ReferenceService reference;
    private final RoadNetworkService roads;
    private final RunService runs;

    PlannerRunService(DomainStore store, ReferenceService reference, RoadNetworkService roads, RunService runs) {
        this.store = store;
        this.reference = reference;
        this.roads = roads;
        this.runs = runs;
    }

    @Transactional
    public RunModels.Summary createAndRun(Request request) {
        var points = required("points", request.points());
        if (points.size() > 50 || points.stream().anyMatch(point -> point == null)
                || points.stream().noneMatch(point -> point.kind() == NodeKind.DEPOT)
                || points.stream().noneMatch(point -> point.kind() == NodeKind.COMMUNITY)) {
            throw ApiError.invalid("points", "Add a depot and a district, with at most 50 points in total");
        }
        double alpha = range("alpha", request.alpha(), 0, 1);
        double evacuation = range("evacuationPercent", request.evacuationPercent(), 0, 100) / 100;
        store.lockWrites();
        var scenario = reference.saveScenario(null, new Scenario(null, request.name(), null, 0, null,
                null, 1.0, new FuzzyTriangular(evacuation, evacuation, evacuation)));
        int number = Math.toIntExact(store.count("select coalesce(max(node_no), 0) from node"));
        var communities = new ArrayList<CommunityInput>();
        for (var point : points) {
            var node = reference.saveNode(null, new Node(null, Math.incrementExact(number), point.kind(),
                    point.name(), required("latitude", point.latitude()), required("longitude", point.longitude()),
                    point.capacityM3()));
            number = node.nodeNo();
            store.jdbc().update("insert into scenario_node(scenario_id,node_id) values (?,?)", scenario.id(), node.id());
            if (node.kind() == NodeKind.COMMUNITY) {
                communities.add(new CommunityInput(node.id(), point.households(), point.waterLevelM()));
            }
        }
        ensurePlanningDefaults();
        reference.replaceCommunities(scenario.id(), communities);
        roads.compute(new RoadNetworkService.ComputeRequest(null, false), scenario.id());
        return runs.submit(new RunModels.SolveRequest(scenario.id(), alpha, SolverKind.MILP, null, null, null));
    }

    private void ensurePlanningDefaults() {
        // Use the Chiang Mai sample's kit and vehicle parameters on an empty reference catalog.
        if (store.modes().isEmpty()) {
            var speed = new FuzzyTriangular(35.0, 40.0, 45.0);
            reference.saveMode(null, new TransportMode(null, "TRUCK", "Truck (10-wheel)", ModeKind.ROAD,
                    12000.0, speed, null, 0.6, null));
            reference.saveMode(null, new TransportMode(null, "BOAT", "Boat", ModeKind.WATER,
                    1000.0, new FuzzyTriangular(25.0, 30.0, 35.0), 0.6, null, null));
            reference.saveMode(null, new TransportMode(null, "DRONE", "Drone", ModeKind.AIR,
                    25.0, speed, null, null, 300.0));
        }
        if (store.count("select count(*) from relief_kit") == 0) {
            reference.saveKit(new ReliefKit(null, "Emergency relief kit",
                    new FuzzyTriangular(7.25, 14.83, 21.25), new FuzzyTriangular(0.03, 0.05, 0.09)));
        }
    }
}
