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
import java.util.HashMap;
import java.util.List;

import static com.oop.backend.api.Checks.*;

@Service
public class PlannerRunService {
    public record Point(NodeKind kind, String name, Double latitude, Double longitude,
                        Double capacityM3, Integer households, Double waterLevelM) {}
    public record Request(String name, Double alpha, Double evacuationPercent, List<Point> points) {}
    public record Draft(long scenarioId, String name, double evacuationPercent, List<Point> points) {}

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
        return saveAndRun(null, request);
    }

    /** Replaces a Planner scenario's points and settings, drops its old runs, and runs MILP again. */
    @Transactional
    public RunModels.Summary updateAndRun(long scenarioId, Request request) {
        return saveAndRun(scenarioId, request);
    }

    /** Deletes a Planner scenario with its points and runs. */
    @Transactional
    public void delete(long scenarioId) {
        store.lockWrites();
        plannerNodes(scenarioId);
        reference.deleteRuns(scenarioId);
        reference.deleteScenario(scenarioId);
    }

    @Transactional(readOnly = true)
    public Draft draft(long scenarioId) {
        var scenario = store.scenario(scenarioId);
        var nodes = plannerNodes(scenarioId);
        var communities = new HashMap<Long, CommunityData>();
        store.communities(scenarioId).forEach(community -> communities.put(community.node().id(), community));
        var points = nodes.stream().map(node -> {
            var community = communities.get(node.id());
            return new Point(node.kind(), node.name(), node.latitude(), node.longitude(), node.capacityM3(),
                    community == null ? null : community.households(),
                    community == null ? null : community.waterLevelM());
        }).toList();
        return new Draft(scenarioId, scenario.name(), scenario.evacuationProportion().mid() * 100, points);
    }

    private RunModels.Summary saveAndRun(Long scenarioId, Request request) {
        var points = required("points", request.points());
        if (points.size() > 50 || points.stream().anyMatch(point -> point == null)
                || points.stream().noneMatch(point -> point.kind() == NodeKind.DEPOT)
                || points.stream().noneMatch(point -> point.kind() == NodeKind.COMMUNITY)) {
            throw ApiError.invalid("points", "Add a depot and a district, with at most 50 points in total");
        }
        double alpha = range("alpha", request.alpha(), 0, 1);
        double evacuation = range("evacuationPercent", request.evacuationPercent(), 0, 100) / 100;
        store.lockWrites();
        var evacuationRate = new FuzzyTriangular(evacuation, evacuation, evacuation);
        Scenario scenario;
        if (scenarioId == null) {
            scenario = reference.saveScenario(null, new Scenario(null, request.name(), null, 0, null,
                    null, 1.0, evacuationRate));
        } else {
            var old = store.scenario(scenarioId);
            var oldNodes = plannerNodes(scenarioId).stream().map(Node::id).toList();
            reference.deleteRuns(scenarioId);
            var jdbc = store.jdbc();
            jdbc.update("delete from road_link where scenario_id=?", scenarioId);
            jdbc.update("delete from scenario_community where scenario_id=?", scenarioId);
            jdbc.update("delete from scenario_node where scenario_id=?", scenarioId);
            for (long nodeId : oldNodes) {
                if (store.count("select count(*) from scenario_node where node_id=?", nodeId) == 0) {
                    reference.deleteNode(nodeId);
                }
            }
            scenario = reference.saveScenario(scenarioId, new Scenario(scenarioId, request.name(),
                    old.description(), old.sortOrder(), old.p1StageMinM(), old.p1StageMaxM(),
                    old.responseTimeCoeff(), evacuationRate));
        }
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

    /** Nodes linked to a scenario made in the Planner; sample scenarios have none and cannot be edited here. */
    private List<Node> plannerNodes(long scenarioId) {
        store.scenario(scenarioId);
        var nodes = store.jdbc().query("""
                select n.* from node n join scenario_node s on s.node_id=n.id
                where s.scenario_id=? order by n.node_no
                """, DomainStore.NODE, scenarioId);
        if (nodes.isEmpty()) throw ApiError.missing("Planner scenario " + scenarioId);
        return nodes;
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
