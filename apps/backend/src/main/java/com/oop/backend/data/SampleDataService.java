package com.oop.backend.data;

import com.oop.backend.api.ApiError;
import com.oop.backend.map.RoadNetworkService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class SampleDataService {
    public record Dataset(String id, String name, String description) {}
    public record Counts(long nodes, long modes, long scenarios, long scenarioCommunities, long roadLinks) {}
    public record RunsDeleted(List<Long> ids) {}

    private static final Dataset CHIANG_MAI = new Dataset("chiang-mai-2024",
            "Chiang Mai 2024 (EASR 2026 case study)",
            "Depots, transport modes, relief kit, drone launch point and five scenarios from the paper. Community data is "
                    + "complete for scenarios 1–3 and partial for scenarios 4–5. Road and water links are computed from OSM when a map is configured.");
    private static final List<Dataset> DATASETS = List.of(CHIANG_MAI);

    private final DomainStore store;
    private final ApplicationEventPublisher events;
    private final RoadNetworkService roads;

    public SampleDataService(DomainStore store, ApplicationEventPublisher events, RoadNetworkService roads) {
        this.store = store;
        this.events = events;
        this.roads = roads;
    }

    public List<Dataset> list() { return DATASETS; }

    @Transactional
    public Counts load(String id, boolean replace) {
        var dataset = DATASETS.stream().filter(entry -> entry.id().equals(id)).findFirst()
                .orElseThrow(() -> ApiError.missing("Sample dataset " + id));
        store.lockWrites();
        var jdbc = store.jdbc();
        if (replace) {
            var runIds = jdbc.queryForList("delete from solver_run returning id", Long.class);
            jdbc.update("delete from road_link");
            jdbc.update("delete from scenario");
            jdbc.update("delete from node");
            jdbc.update("delete from transport_mode");
            jdbc.update("delete from relief_kit");
            events.publishEvent(new RunsDeleted(runIds));
        } else if (store.count("""
                select (select count(*) from node) + (select count(*) from transport_mode)
                     + (select count(*) from relief_kit) + (select count(*) from scenario)
                """) > 0) {
            throw ApiError.conflict("The database already contains planning data");
        }
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("sample-data/" + dataset.id() + ".sql"));
            return null;
        });
        // Routes follow OSM roads and waterways only when an extract is configured; otherwise links stay empty.
        if (roads.mapAvailable()) roads.compute(new RoadNetworkService.ComputeRequest(null, false));
        return new Counts(store.count("select count(*) from node"), store.count("select count(*) from transport_mode"),
                store.count("select count(*) from scenario"), store.count("select count(*) from scenario_community"),
                store.count("select count(*) from road_link"));
    }
}
