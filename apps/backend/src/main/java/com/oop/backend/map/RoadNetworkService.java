package com.oop.backend.map;

import com.oop.backend.api.ApiError;
import com.oop.backend.data.DomainStore;
import com.oop.backend.domain.Model.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class RoadNetworkService {
    public record ComputeRequest(List<String> modes, Boolean overwrite) {}
    public record MissingCoordinates(long nodeId, int nodeNo) {}
    public record Unreachable(int fromNodeNo, int toNodeNo, String mode) {}
    public record ComputeResult(int created, int updated, int skipped, List<MissingCoordinates> missingCoordinates,
                                List<Unreachable> unreachable) {}
    private record Pair(long from, long to) {}
    private record LegKey(ModeKind kind, long from, long to) {}

    private final DomainStore store;
    private final GraphHopperNetwork network;
    private final Map<ModeKind, DistanceProvider> providers;

    RoadNetworkService(DomainStore store, GraphHopperNetwork network, List<DistanceProvider> providers) {
        this.store = store;
        this.network = network;
        this.providers = providers.stream().collect(Collectors.toUnmodifiableMap(DistanceProvider::kind, p -> p));
    }

    /** True when the configured OSM extract can be loaded. Never throws, so callers can skip routing. */
    public boolean mapAvailable() {
        try {
            network.prepare();
            return true;
        } catch (ApiError error) {
            return false;
        }
    }

    @Transactional
    public ComputeResult compute(ComputeRequest request) {
        return compute(request, null);
    }

    @Transactional
    public ComputeResult compute(ComputeRequest request, Long scenarioId) {
        store.lockWrites();
        var modes = modes(request.modes());
        if (!modes.isEmpty()) network.prepare();
        var nodes = store.scenarioNodes(scenarioId);
        var located = nodes.stream().filter(Node::located).toList();
        var missing = nodes.stream().filter(node -> !node.located())
                .map(node -> new MissingCoordinates(node.id(), node.nodeNo())).toList();
        var unreachable = new ArrayList<Unreachable>();
        var legs = new HashMap<LegKey, Optional<DistanceProvider.Leg>>();
        int created = 0;
        int updated = 0;
        int skipped = 0;

        for (var mode : modes) {
            var existing = store.links(mode.id(), scenarioId).stream()
                    .filter(link -> Objects.equals(link.scenarioId(), scenarioId))
                    .collect(Collectors.toMap(link -> new Pair(link.fromNodeId(), link.toNodeId()), link -> link));
            for (var from : located) {
                for (var to : located) {
                    if (from.id().equals(to.id())) continue;
                    var old = existing.get(new Pair(from.id(), to.id()));
                    if (old != null && old.source() != LinkSource.OSM && !Boolean.TRUE.equals(request.overwrite())) {
                        skipped++;
                        continue;
                    }
                    var key = new LegKey(mode.kind(), from.id(), to.id());
                    var leg = legs.computeIfAbsent(key, ignored -> providers.get(mode.kind()).leg(from, to));
                    if (leg.isEmpty()) {
                        unreachable.add(new Unreachable(from.nodeNo(), to.nodeNo(), mode.code()));
                    }
                    if (old == null && leg.isPresent()) {
                        var path = leg.get();
                        store.jdbc().update("""
                                insert into road_link(from_node_id,to_node_id,mode_id,scenario_id,distance_km,accessible,source,geometry)
                                values (?,?,?,?,?,true,'OSM',?)
                                """, from.id(), to.id(), mode.id(), scenarioId, path.distanceKm(), path.geometry());
                        created++;
                    } else if (old != null) {
                        var path = leg.orElse(new DistanceProvider.Leg(0, null));
                        store.jdbc().update("""
                                update road_link set distance_km=?,accessible=?,source='OSM',geometry=?,stale=false
                                where id=?
                                """, path.distanceKm(), leg.isPresent(), path.geometry(), old.id());
                        updated++;
                    }
                }
            }
        }
        return new ComputeResult(created, updated, skipped, missing, List.copyOf(unreachable));
    }

    private List<TransportMode> modes(List<String> requested) {
        var available = store.modes();
        if (requested == null) return available.stream().filter(mode -> mode.kind() != ModeKind.AIR).toList();
        var byCode = available.stream().collect(Collectors.toMap(TransportMode::code, mode -> mode));
        return requested.stream().distinct().map(code -> {
            var mode = byCode.get(code);
            if (mode == null || mode.kind() == ModeKind.AIR) {
                throw ApiError.invalid("modes", "Expected a ROAD or WATER mode, got " + code);
            }
            return mode;
        }).toList();
    }
}
