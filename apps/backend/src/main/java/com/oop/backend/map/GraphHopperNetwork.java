package com.oop.backend.map;

import com.graphhopper.GHRequest;
import com.graphhopper.GraphHopper;
import com.graphhopper.config.CHProfile;
import com.graphhopper.config.Profile;
import com.graphhopper.json.Statement;
import com.graphhopper.reader.ReaderWay;
import com.graphhopper.routing.ev.*;
import com.graphhopper.routing.util.parsers.CarAccessParser;
import com.graphhopper.routing.util.parsers.OSMRoadAccessParser;
import com.graphhopper.routing.util.TransportationMode;
import com.graphhopper.util.CustomModel;
import com.graphhopper.util.PMap;
import com.graphhopper.util.PointList;
import com.oop.backend.api.ApiError;
import com.oop.backend.domain.Model.Node;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

@Component
class GraphHopperNetwork {
    private static final String BOAT_ACCESS = VehicleAccess.key("boat");
    private final String extractPath;
    private final Path graphDirectory;
    private GraphHopper graph;

    GraphHopperNetwork(@Value("${app.osm.pbf-path:}") String extractPath,
                       @Value("${app.osm.graph-dir:target/osm-graph}") String graphDirectory) {
        this.extractPath = extractPath;
        this.graphDirectory = Path.of(graphDirectory);
    }

    synchronized void prepare() {
        if (graph != null) return;
        if (extractPath.isBlank() || !Files.isReadable(Path.of(extractPath)) || !Files.isRegularFile(Path.of(extractPath))) {
            throw ApiError.mapUnavailable("Set OSM_PBF_PATH to a readable OpenStreetMap extract");
        }
        var extract = Path.of(extractPath).toAbsolutePath().normalize();
        var candidate = new GraphHopper();
        try {
            String version = extract + ":" + Files.size(extract) + ":" + Files.getLastModifiedTime(extract);
            var cache = graphDirectory.resolve(UUID.nameUUIDFromBytes(version.getBytes(StandardCharsets.UTF_8)).toString());
            candidate.setOSMFile(extract.toString())
                    .setGraphHopperLocation(cache.toString())
                    .setEncodedValuesString("car_access," + BOAT_ACCESS)
                    .setProfiles(profile("road", "car_access"), profile("water", BOAT_ACCESS));
            candidate.setImportRegistry(new DefaultImportRegistry() {
                @Override
                public ImportUnit createImportUnit(String key) {
                    if (!BOAT_ACCESS.equals(key)) return super.createImportUnit(key);
                    return ImportUnit.create(key, ignored -> VehicleAccess.create("boat"),
                            BoatAccessParser::new, Roundabout.KEY);
                }
            });
            candidate.getReaderConfig().setIgnoredHighways(java.util.List.of("footway", "construction", "cycleway",
                    "path", "steps", "bridleway", "corridor", "platform", "proposed"));
            candidate.getCHPreparationHandler().setCHProfiles(new CHProfile("road"), new CHProfile("water"));
            candidate.importOrLoad();
            graph = candidate;
        } catch (IOException | RuntimeException ex) {
            candidate.close();
            LoggerFactory.getLogger(getClass()).error("Unable to prepare the OSM graph", ex);
            throw ApiError.mapUnavailable("The configured OpenStreetMap graph could not be loaded");
        }
    }

    private static Profile profile(String name, String access) {
        var model = new CustomModel().setDistanceInfluence(0.0)
                .addToPriority(Statement.If("!" + access, Statement.Op.MULTIPLY, "0"))
                .addToSpeed(Statement.If("true", Statement.Op.LIMIT, "50"));
        return new Profile(name).setCustomModel(model);
    }

    Optional<DistanceProvider.Leg> leg(String profile, Node from, Node to) {
        prepare();
        var request = new GHRequest(from.latitude(), from.longitude(), to.latitude(), to.longitude())
                .setProfile(profile).putHint("instructions", false);
        var response = graph.route(request);
        if (response.hasErrors()) {
            if (response.getErrors().stream().allMatch(error -> error instanceof com.graphhopper.util.exceptions.ConnectionNotFoundException
                    || error instanceof com.graphhopper.util.exceptions.PointNotFoundException
                    || error instanceof com.graphhopper.util.exceptions.PointOutOfBoundsException)) return Optional.empty();
            LoggerFactory.getLogger(getClass()).warn("GraphHopper route failed: {}", response.getErrors());
            throw ApiError.mapUnavailable("The OpenStreetMap graph could not calculate the route");
        }
        var path = response.getBest();
        return Optional.of(new DistanceProvider.Leg(path.getDistance() / 1_000, encode(path.getPoints())));
    }

    private static String encode(PointList points) {
        var polyline = new StringBuilder();
        long prevLat = 0;
        long prevLon = 0;
        for (int i = 0; i < points.size(); i++) {
            long lat = Math.round(points.getLat(i) * 1e5);
            long lon = Math.round(points.getLon(i) * 1e5);
            component(polyline, lat - prevLat);
            component(polyline, lon - prevLon);
            prevLat = lat;
            prevLon = lon;
        }
        return polyline.toString();
    }

    private static void component(StringBuilder polyline, long delta) {
        long value = delta < 0 ? ~(delta << 1) : delta << 1;
        while (value >= 32) {
            polyline.append((char) (((value & 31) | 32) + 63));
            value >>= 5;
        }
        polyline.append((char) (value + 63));
    }

    @PreDestroy
    synchronized void close() {
        if (graph != null) graph.close();
    }

    private static final class BoatAccessParser extends CarAccessParser {
        BoatAccessParser(EncodedValueLookup lookup, PMap properties) {
            super(lookup.getBooleanEncodedValue(BOAT_ACCESS), lookup.getBooleanEncodedValue(Roundabout.KEY),
                    properties, OSMRoadAccessParser.toOSMRestrictions(TransportationMode.CAR));
        }

        @Override
        public void handleWayTags(int edge, EdgeIntAccess access, ReaderWay way) {
            super.handleWayTags(edge, access, way);
            if (accessEnc.getBool(false, edge, access) || accessEnc.getBool(true, edge, access)) {
                accessEnc.setBool(false, edge, access, true);
                accessEnc.setBool(true, edge, access, true);
            }
        }
    }
}
