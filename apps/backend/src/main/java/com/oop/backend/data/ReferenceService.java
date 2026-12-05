package com.oop.backend.data;

import com.oop.backend.api.ApiError;
import com.oop.backend.data.SampleDataService.RunsDeleted;
import com.oop.backend.domain.Model.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import static com.oop.backend.api.Checks.*;

@Service
@Transactional
public class ReferenceService {
    private final DomainStore store;
    private final ApplicationEventPublisher events;

    public ReferenceService(DomainStore store, ApplicationEventPublisher events) {
        this.store = store;
        this.events = events;
    }

    public Node saveNode(Long id, Node input) {
        store.lockWrites();
        NodeKind kind = required("kind", input.kind());
        int number = required("nodeNo", input.nodeNo());
        String name = name("name", input.name(), 160);
        coordinates(input.latitude(), input.longitude());
        if (kind == NodeKind.DEPOT) positive("capacityM3", input.capacityM3());
        else if (input.capacityM3() != null) throw ApiError.invalid("capacityM3", "is allowed only for depots");

        if (id == null) {
            return store.jdbc().queryForObject("""
                    insert into node(node_no,kind,name,latitude,longitude,capacity_m3)
                    values (?,?,?,?,?,?) returning *
                    """, DomainStore.NODE, number, kind.name(), name, input.latitude(), input.longitude(),
                    input.capacityM3());
        }
        Node old = store.node(id);
        if (old.kind() != kind && store.count("""
                select (select count(*) from scenario_community where node_id=?)
                     + (select count(*) from trip where origin_id=?)
                     + (select count(*) from trip_stop where node_id=?)
                     + (select count(*) from active_run_node where node_id=?)
                """, id, id, id, id) > 0) {
            throw ApiError.conflict("A scenario or trip uses this node's current kind");
        }
        invalidateMovedLinks(old, input.latitude(), input.longitude());
        return store.jdbc().queryForObject("""
                update node set node_no=?,kind=?,name=?,latitude=?,longitude=?,capacity_m3=? where id=? returning *
                """, DomainStore.NODE, number, kind.name(), name, input.latitude(), input.longitude(),
                input.capacityM3(), id);
    }

    public Node moveNode(long id, Double latitude, Double longitude) {
        store.lockWrites();
        required("latitude", latitude);
        required("longitude", longitude);
        coordinates(latitude, longitude);
        invalidateMovedLinks(store.node(id), latitude, longitude);
        return store.jdbc().queryForObject("update node set latitude=?, longitude=? where id=? returning *",
                DomainStore.NODE, latitude, longitude, id);
    }

    private void invalidateMovedLinks(Node old, Double latitude, Double longitude) {
        if (!Objects.equals(old.latitude(), latitude) || !Objects.equals(old.longitude(), longitude)) {
            store.jdbc().update("""
                    update road_link set stale=true
                    where source='OSM' and (from_node_id=? or to_node_id=?)
                    """, old.id(), old.id());
        }
    }

    public void deleteNode(long id) {
        store.lockWrites();
        if (store.count("select count(*) from scenario_node where node_id=?", id) > 0) {
            throw ApiError.conflict("A Planner scenario uses this node");
        }
        store.delete("Node", "delete from node where id=?", id);
    }

    public TransportMode saveMode(Long id, TransportMode input) {
        store.lockWrites();
        String code = name("code", input.code(), 32);
        if (!code.matches("[A-Z][A-Z0-9_]*")) throw ApiError.invalid("code", "must match [A-Z][A-Z0-9_]*");
        String name = name("name", input.name(), 80);
        var kind = required("kind", input.kind());
        var speed = required("speedKmh", input.speedKmh());
        positive("capacityKg", input.capacityKg());
        positive("speedKmh.low", speed.low());
        bounds("waterLevelM", input.minWaterLevelM(), input.maxWaterLevelM(), true);
        if (input.totalTimeLimitMin() != null) positive("totalTimeLimitMin", input.totalTimeLimitMin());
        Object[] values = {code, name, kind.name(), input.capacityKg(), speed.low(), speed.mid(), speed.high(),
                input.minWaterLevelM(), input.maxWaterLevelM(), input.totalTimeLimitMin()};
        if (id == null) {
            return store.jdbc().queryForObject("""
                    insert into transport_mode(code,name,kind,capacity_kg,speed_kmh_low,speed_kmh_mid,
                        speed_kmh_high,min_water_level_m,max_water_level_m,total_time_limit_min)
                    values (?,?,?,?,?,?,?,?,?,?) returning *
                    """, DomainStore.MODE, values);
        }
        var old = store.mode(id);
        if (old.kind() != kind && store.count("""
                select (select count(*) from road_link where mode_id=?)
                     + (select count(*) from trip where mode_id=?)
                """, id, id) > 0) {
            throw ApiError.conflict("A road link or trip uses this mode's current kind");
        }
        return store.jdbc().queryForObject("""
                update transport_mode set code=?,name=?,kind=?,capacity_kg=?,speed_kmh_low=?,speed_kmh_mid=?,
                    speed_kmh_high=?,min_water_level_m=?,max_water_level_m=?,total_time_limit_min=?
                where id=? returning *
                """, DomainStore.MODE, appendId(values, id));
    }

    public void deleteMode(long id) {
        store.lockWrites();
        store.delete("Mode", "delete from transport_mode where id=?", id);
    }

    public ReliefKit saveKit(ReliefKit input) {
        store.lockWrites();
        String name = name("name", input.name(), 80);
        var weight = required("weightKg", input.weightKg());
        var volume = required("volumeM3", input.volumeM3());
        positive("weightKg.low", weight.low());
        positive("volumeM3.low", volume.low());
        return store.jdbc().queryForObject("""
                insert into relief_kit(name,weight_kg_low,weight_kg_mid,weight_kg_high,volume_m3_low,
                    volume_m3_mid,volume_m3_high) values (?,?,?,?,?,?,?)
                on conflict (singleton) do update set name=excluded.name,weight_kg_low=excluded.weight_kg_low,
                    weight_kg_mid=excluded.weight_kg_mid,weight_kg_high=excluded.weight_kg_high,
                    volume_m3_low=excluded.volume_m3_low,volume_m3_mid=excluded.volume_m3_mid,
                    volume_m3_high=excluded.volume_m3_high returning *
                """, DomainStore.KIT, name, weight.low(), weight.mid(), weight.high(), volume.low(),
                volume.mid(), volume.high());
    }

    public Scenario saveScenario(Long id, Scenario input) {
        store.lockWrites();
        String name = name("name", input.name(), 120);
        if (input.description() != null && input.description().length() > 500) {
            throw ApiError.invalid("description", "must be at most 500 characters");
        }
        bounds("p1StageM", input.p1StageMinM(), input.p1StageMaxM(), false);
        positive("responseTimeCoeff", input.responseTimeCoeff());
        var evacuation = required("evacuationProportion", input.evacuationProportion());
        range("evacuationProportion.low", evacuation.low(), 0, 1);
        range("evacuationProportion.high", evacuation.high(), 0, 1);
        Object[] values = {name, input.description(), input.sortOrder() == null ? 0 : input.sortOrder(),
                input.p1StageMinM(), input.p1StageMaxM(), input.responseTimeCoeff(),
                evacuation.low(), evacuation.mid(), evacuation.high()};
        if (id == null) {
            return store.jdbc().queryForObject("""
                    insert into scenario(name,description,sort_order,p1_stage_min_m,p1_stage_max_m,
                        response_time_coeff,evac_low,evac_mid,evac_high) values (?,?,?,?,?,?,?,?,?) returning *
                    """, DomainStore.SCENARIO, values);
        }
        store.scenario(id);
        return store.jdbc().queryForObject("""
                update scenario set name=?,description=?,sort_order=?,p1_stage_min_m=?,p1_stage_max_m=?,
                    response_time_coeff=?,evac_low=?,evac_mid=?,evac_high=? where id=? returning *
                """, DomainStore.SCENARIO, appendId(values, id));
    }

    public Scenario copyScenario(long id, String name) {
        store.lockWrites();
        var original = store.scenario(id);
        var copy = saveScenario(null, new Scenario(null, name, original.description(), original.sortOrder(),
                original.p1StageMinM(), original.p1StageMaxM(), original.responseTimeCoeff(),
                original.evacuationProportion()));
        store.jdbc().update("""
                insert into scenario_node select ?,node_id from scenario_node where scenario_id=?
                """, copy.id(), id);
        store.jdbc().update("""
                insert into scenario_community select ?,node_id,households,water_level_m
                from scenario_community where scenario_id=?
                """, copy.id(), id);
        store.jdbc().update("""
                insert into road_link(from_node_id,to_node_id,mode_id,scenario_id,distance_km,accessible,
                    source,geometry,stale)
                select from_node_id,to_node_id,mode_id,?,distance_km,accessible,source,geometry,stale
                    from road_link where scenario_id=?
                """, copy.id(), id);
        return copy;
    }

    public void deleteScenario(long id) {
        store.lockWrites();
        var privateNodes = store.jdbc().queryForList("""
                select node_id from scenario_node where scenario_id=?
                and node_id not in (select node_id from scenario_node where scenario_id<>?)
                """, Long.class, id, id);
        store.delete("Scenario", "delete from scenario where id=?", id);
        for (long nodeId : privateNodes) deleteNode(nodeId);
    }

    /** Removes a scenario's runs; queued or running solves are cancelled after commit. */
    public void deleteRuns(long scenarioId) {
        var runIds = store.jdbc().queryForList("delete from solver_run where scenario_id=? returning id",
                Long.class, scenarioId);
        if (!runIds.isEmpty()) events.publishEvent(new RunsDeleted(runIds));
    }

    @Transactional(readOnly = true)
    public List<ScenarioCommunity> communities(long id) {
        store.scenario(id);
        var modes = store.modes();
        return store.communities(id).stream().map(c -> new ScenarioCommunity(c.node().id(), c.node().nodeNo(),
                c.node().name(), c.households(), c.waterLevelM(), modes.stream()
                .filter(mode -> mode.canServe(c.waterLevelM())).map(TransportMode::code).toList())).toList();
    }

    @Transactional(readOnly = true)
    public List<Demand> demand(long id, double alpha) {
        range("alpha", alpha, 0, 1);
        var scenario = store.scenario(id);
        return store.communities(id).stream().map(c -> new Demand(c.node().id(), c.node().nodeNo(),
                c.node().name(), c.households(), scenario.demandOf(c.households(), alpha))).toList();
    }

    public List<ScenarioCommunity> replaceCommunities(long id, List<CommunityInput> communities) {
        store.lockWrites();
        store.scenario(id);
        store.jdbc().update("delete from scenario_community where scenario_id=?", id);
        var seen = new HashSet<Long>();
        for (var input : communities) {
            required("communities", input);
            if (!seen.add(input.nodeId())) throw ApiError.invalid("nodeId", "duplicate community");
            upsertCommunity(id, input);
        }
        return communities(id);
    }

    public void upsertCommunity(long scenarioId, CommunityInput input) {
        var node = store.node(required("nodeId", input.nodeId()));
        if (node.kind() != NodeKind.COMMUNITY) throw ApiError.invalid("nodeId", "must refer to a community");
        int households = required("households", input.households());
        if (households < 0) throw ApiError.invalid("households", "must be nonnegative");
        range("waterLevelM", input.waterLevelM(), 0, Double.MAX_VALUE);
        store.jdbc().update("""
                insert into scenario_community(scenario_id,node_id,households,water_level_m) values (?,?,?,?)
                on conflict(scenario_id,node_id) do update set households=excluded.households,
                    water_level_m=excluded.water_level_m
                """, scenarioId, node.id(), households, input.waterLevelM());
    }

    public RoadLink saveLink(Long id, RoadLink input) {
        store.lockWrites();
        long from = store.node(required("fromNodeId", input.fromNodeId())).id();
        long to = store.node(required("toNodeId", input.toNodeId())).id();
        if (from == to) throw ApiError.invalid("toNodeId", "must differ from fromNodeId");
        long mode = store.mode(required("modeId", input.modeId())).id();
        if (input.scenarioId() != null) store.scenario(input.scenarioId());
        range("distanceKm", input.distanceKm(), 0, Double.MAX_VALUE);
        Object[] values = {from, to, mode, input.scenarioId(), input.distanceKm(),
                input.accessible() == null || input.accessible(),
                (input.source() == null ? LinkSource.MANUAL : input.source()).name(), input.geometry()};
        if (id == null) {
            return store.jdbc().queryForObject("""
                    insert into road_link(from_node_id,to_node_id,mode_id,scenario_id,distance_km,
                        accessible,source,geometry) values (?,?,?,?,?,?,?,?) returning *
                    """, DomainStore.LINK, values);
        }
        store.link(id);
        return store.jdbc().queryForObject("""
                update road_link set from_node_id=?,to_node_id=?,mode_id=?,scenario_id=?,distance_km=?,
                    accessible=?,source=?,geometry=?,stale=false where id=? returning *
                """, DomainStore.LINK, appendId(values, id));
    }

    public void deleteLink(long id) {
        store.lockWrites();
        store.delete("Road link", "delete from road_link where id=?", id);
    }

    private static Object[] appendId(Object[] values, long id) {
        var result = java.util.Arrays.copyOf(values, values.length + 1);
        result[values.length] = id;
        return result;
    }

    private static void bounds(String field, Double min, Double max, boolean strict) {
        if (min != null && !Double.isFinite(min) || max != null && !Double.isFinite(max)
                || min != null && max != null && (strict ? min >= max : min > max)) {
            throw ApiError.invalid(field, "invalid lower and upper limits");
        }
    }
}
