package com.oop.backend.run;

import com.oop.backend.data.DomainStore;
import com.oop.backend.domain.Model.*;
import com.oop.backend.map.RouteGeoJson;
import com.oop.backend.solver.RoutingProblem;
import com.oop.backend.solver.RoutingSolver.Result;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.*;

import static com.oop.backend.run.RunModels.*;

@Repository
public class RunStore {
    private static final String SUMMARY = """
            select r.*, case when r.status in ('OPTIMAL','FEASIBLE')
                then (select count(*)::integer from trip t where t.run_id=r.id) end as total_trips
            from solver_run r
            """;
    private static final RowMapper<Summary> SUMMARY_ROW = (r, i) -> new Summary(r.getLong("id"),
            r.getLong("scenario_id"), SolverKind.valueOf(r.getString("solver")), r.getDouble("alpha"),
            r.getObject("time_limit_s", Integer.class), List.of((String[]) r.getArray("modes").getArray()),
            r.getInt("max_trips"), RunStatus.valueOf(r.getString("status")), r.getString("message"),
            r.getObject("objective_min", Double.class), r.getObject("best_bound_min", Double.class),
            r.getObject("runtime_s", Double.class), r.getObject("created_at", OffsetDateTime.class).toInstant(),
            r.getObject("total_trips", Integer.class));
    private static final TypeReference<Map<String, Double>> DURATIONS = new TypeReference<>() {};

    private final DomainStore store;
    private final JsonMapper json;

    public RunStore(DomainStore store, JsonMapper json) {
        this.store = store;
        this.json = json;
    }

    public Summary enqueue(long scenarioId, SolverKind solver, double alpha, List<TransportMode> modes,
                           RoutingProblem problem, Integer timeLimitS) {
        long id = store.jdbc().queryForObject("""
                insert into solver_run(scenario_id,solver,alpha,modes,max_trips,time_limit_s,status)
                values (?,?,?,?,?,?,'QUEUED') returning id
                """, Long.class, scenarioId, solver.name(), alpha,
                new org.springframework.jdbc.support.SqlArrayValue("text",
                        modes.stream().map(TransportMode::code).toArray()),
                problem.maxTrips(), timeLimitS);
        for (var mode : modes) {
            store.jdbc().update("insert into solver_run_mode(run_id,mode_id) values (?,?)", id, mode.id());
        }
        var nodes = new HashSet<Long>();
        problem.zones().forEach(zone -> nodes.add(zone.node().id()));
        problem.modes().forEach(mode -> mode.origins().forEach(origin -> nodes.add(origin.id())));
        for (long node : nodes) {
            store.jdbc().update("insert into active_run_node(run_id,node_id) values (?,?)", id, node);
        }
        return summary(id);
    }

    public Summary summary(long id) {
        return store.require("Run " + id, SUMMARY + " where r.id=?", SUMMARY_ROW, id);
    }

    public List<Summary> list(Long scenarioId) {
        return store.jdbc().query(SUMMARY + """
                where cast(? as bigint) is null or r.scenario_id=? order by r.created_at desc,r.id desc
                """, SUMMARY_ROW, scenarioId, scenarioId);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Detail detail(long id) {
        var summary = summary(id);
        var stops = new LinkedHashMap<Long, List<Stop>>();
        store.jdbc().query("""
                select s.trip_id,s.seq,s.node_id,coalesce(s.node_no,n.node_no) as node_no,
                    coalesce(s.node_name,n.name) as name,s.delivered_units
                from trip_stop s join node n on n.id=s.node_id join trip t on t.id=s.trip_id
                where t.run_id=? order by s.trip_id,s.seq
                """, (org.springframework.jdbc.core.RowCallbackHandler) row ->
                stops.computeIfAbsent(row.getLong("trip_id"), key -> new ArrayList<>()).add(
                        new Stop(row.getInt("seq"), row.getLong("node_id"), row.getInt("node_no"),
                                row.getString("name"), row.getInt("delivered_units"))), id);
        var trips = store.jdbc().query("""
                select t.*,coalesce(t.mode_code,m.code) as code,coalesce(t.origin_node_no,n.node_no) as node_no
                from trip t join node n on n.id=t.origin_id join transport_mode m on t.mode_id=m.id
                where run_id=? order by t.id
                """, (r, i) -> new Trip(r.getLong("id"), r.getInt("trip_no"), r.getLong("origin_id"),
                r.getInt("node_no"), r.getString("code"), r.getInt("load_units"), r.getDouble("duration_min"),
                stops.getOrDefault(r.getLong("id"), List.of())), id);
        String saved = store.jdbc().queryForObject("select duration_by_mode from solver_run where id=?",
                String.class, id);
        return new Detail(summary, trips, saved == null ? Map.of() : json.readValue(saved, DURATIONS));
    }

    public JsonNode geojson(long id) {
        String saved = store.require("Run " + id, "select coalesce(route_geojson,?) from solver_run where id=?",
                (row, index) -> row.getString(1), json.writeValueAsString(RouteGeoJson.of(List.of())), id);
        return json.readTree(saved);
    }

    @Transactional
    public void failInterrupted() {
        store.jdbc().update("""
                update solver_run set status='FAILED',message='The backend restarted before this run finished'
                where status in ('QUEUED','RUNNING')
                """);
        store.jdbc().update("delete from active_run_node");
    }

    public boolean start(long id) {
        return store.jdbc().update("update solver_run set status='RUNNING' where id=? and status='QUEUED'", id) == 1;
    }

    @Transactional
    public void finish(long id, Result result, double runtime) {
        boolean solved = result.status() == RunStatus.OPTIMAL || result.status() == RunStatus.FEASIBLE;
        Double objective = solved ? result.routes().stream().mapToDouble(route -> route.duration()).sum() : null;
        int updated = store.jdbc().update("""
                update solver_run set status=?,message=?,objective_min=?,best_bound_min=?,runtime_s=?
                where id=? and status='RUNNING'
                """, result.status().name(), result.message(), objective, result.bestBound(), runtime, id);
        if (updated == 0) return;
        store.jdbc().update("delete from active_run_node where run_id=?", id);
        if (!solved) return;
        var counters = new HashMap<TripKey, Integer>();
        var durations = new TreeMap<String, Double>();
        var features = new ArrayList<RouteGeoJson.TripInfo>();
        for (var route : result.routes()) {
            var mode = route.mode().transport();
            int number = counters.merge(new TripKey(route.origin().id(), mode.id()), 1, Integer::sum);
            long tripId = store.jdbc().queryForObject("""
                    insert into trip(run_id,origin_id,mode_id,trip_no,load_units,duration_min,mode_code,origin_node_no)
                    values (?,?,?,?,?,?,?,?) returning id
                    """, Long.class, id, route.origin().id(), mode.id(), number, route.load(), route.duration(),
                    mode.code(), route.origin().nodeNo());
            int sequence = 0;
            for (var stop : route.stops()) {
                store.jdbc().update("""
                        insert into trip_stop(trip_id,seq,node_id,delivered_units,node_no,node_name)
                        values (?,?,?,?,?,?)
                        """, tripId, ++sequence, stop.node().id(), stop.units(), stop.node().nodeNo(),
                        stop.node().name());
            }
            durations.merge(mode.code(), route.duration(), Double::sum);
            features.add(new RouteGeoJson.TripInfo(tripId, number, route));
        }
        store.jdbc().update("update solver_run set route_geojson=?,duration_by_mode=? where id=?",
                json.writeValueAsString(RouteGeoJson.of(features)), json.writeValueAsString(durations), id);
    }

    private record TripKey(long originId, long modeId) {}
}
