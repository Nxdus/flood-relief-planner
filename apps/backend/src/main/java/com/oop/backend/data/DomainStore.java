package com.oop.backend.data;

import com.oop.backend.api.ApiError;
import com.oop.backend.data.node.NodeEntity;
import com.oop.backend.data.node.NodeRepository;
import com.oop.backend.domain.FuzzyTriangular;
import com.oop.backend.domain.Model.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

@Repository
public class DomainStore {
    public static final RowMapper<Node> NODE = (r, i) -> new Node(r.getLong("id"), r.getInt("node_no"),
            NodeKind.valueOf(r.getString("kind")), r.getString("name"), number(r, "latitude"),
            number(r, "longitude"), number(r, "capacity_m3"));
    public static final RowMapper<TransportMode> MODE = (r, i) -> new TransportMode(r.getLong("id"),
            r.getString("code"), r.getString("name"), ModeKind.valueOf(r.getString("kind")),
            r.getDouble("capacity_kg"), fuzzy(r, "speed_kmh"), number(r, "min_water_level_m"),
            number(r, "max_water_level_m"), number(r, "total_time_limit_min"));
    public static final RowMapper<Scenario> SCENARIO = (r, i) -> new Scenario(r.getLong("id"),
            r.getString("name"), r.getString("description"), r.getInt("sort_order"),
            number(r, "p1_stage_min_m"), number(r, "p1_stage_max_m"), r.getDouble("response_time_coeff"),
            fuzzy(r, "evac"));
    public static final RowMapper<ReliefKit> KIT = (r, i) -> new ReliefKit(r.getLong("id"),
            r.getString("name"), fuzzy(r, "weight_kg"), fuzzy(r, "volume_m3"));
    public static final RowMapper<RoadLink> LINK = (r, i) -> new RoadLink(r.getLong("id"),
            r.getLong("from_node_id"), r.getLong("to_node_id"), r.getLong("mode_id"),
            r.getObject("scenario_id", Long.class), r.getDouble("distance_km"),
            r.getBoolean("accessible") && !r.getBoolean("stale"),
            LinkSource.valueOf(r.getString("source")), r.getString("geometry"));

    private final JdbcTemplate jdbc;
    private final NodeRepository nodes;

    public DomainStore(JdbcTemplate jdbc, NodeRepository nodes) {
        this.jdbc = jdbc;
        this.nodes = nodes;
    }

    public JdbcTemplate jdbc() { return jdbc; }

    // Serializes domain mutations and run snapshots, including imports and sample replacement.
    public void lockWrites() {
        jdbc.execute("select pg_advisory_xact_lock(218731908)");
    }

    public <T> T require(String resource, String sql, RowMapper<T> mapper, Object... args) {
        return jdbc.query(sql, mapper, args).stream().findFirst().orElseThrow(() -> ApiError.missing(resource));
    }

    public List<Node> nodes(NodeKind kind) {
        return nodes.findAllByOrderByNodeNoAsc().stream().map(NodeEntity::toDomain)
                .filter(node -> kind == null || node.kind() == kind).toList();
    }

    public List<Node> scenarioNodes(Long scenarioId) {
        return jdbc.query("""
                select n.* from node n where
                    exists (select 1 from scenario_node s where s.node_id=n.id and s.scenario_id=?)
                    or (not exists (select 1 from scenario_node s where s.scenario_id=?)
                        and not exists (select 1 from scenario_node s where s.node_id=n.id))
                order by n.node_no
                """, NODE, scenarioId, scenarioId);
    }

    public Node node(long id) {
        return nodes.findById(id).map(NodeEntity::toDomain).orElseThrow(() -> ApiError.missing("Node " + id));
    }

    public List<TransportMode> modes() {
        return jdbc.query("select * from transport_mode order by id", MODE);
    }

    public TransportMode mode(long id) {
        return require("Mode " + id, "select * from transport_mode where id=?", MODE, id);
    }

    public List<Scenario> scenarios() {
        return jdbc.query("select * from scenario order by sort_order, name", SCENARIO);
    }

    public Scenario scenario(long id) {
        return require("Scenario " + id, "select * from scenario where id=?", SCENARIO, id);
    }

    public ReliefKit kit() { return require("Relief kit", "select * from relief_kit", KIT); }

    public List<CommunityData> communities(long scenarioId) {
        return jdbc.query("""
                select n.*, c.households, c.water_level_m from scenario_community c
                join node n on c.node_id=n.id where c.scenario_id=? order by n.node_no
                """, (r, i) -> new CommunityData(NODE.mapRow(r, i), r.getInt("households"),
                r.getDouble("water_level_m")), scenarioId);
    }

    public RoadLink link(long id) { return require("Road link " + id, "select * from road_link where id=?", LINK, id); }

    public List<RoadLink> links(Long modeId, Long scenarioId) {
        return jdbc.query("""
                select * from road_link where (cast(? as bigint) is null or mode_id=?)
                and (cast(? as bigint) is null or scenario_id=?) order by id
                """, LINK, modeId, modeId, scenarioId, scenarioId);
    }

    public List<RoadLink> effectiveCandidates(long scenarioId) {
        return jdbc.query("""
                select * from road_link where scenario_id is null or scenario_id=?
                order by scenario_id nulls first, id
                """, LINK, scenarioId);
    }

    public long count(String sql, Object... args) { return jdbc.queryForObject(sql, Long.class, args); }

    public void delete(String resource, String sql, long id) {
        if (jdbc.update(sql, id) == 0) throw ApiError.missing(resource + " " + id);
    }

    private static Double number(ResultSet result, String column) throws SQLException {
        return result.getObject(column, Double.class);
    }

    private static FuzzyTriangular fuzzy(ResultSet result, String prefix) throws SQLException {
        return new FuzzyTriangular(result.getDouble(prefix + "_low"), result.getDouble(prefix + "_mid"),
                result.getDouble(prefix + "_high"));
    }
}
