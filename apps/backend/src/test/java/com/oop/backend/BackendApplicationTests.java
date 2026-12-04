package com.oop.backend;

import com.oop.backend.map.FloodTileFixtures;
import com.oop.backend.map.FloodTileStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.util.FileSystemUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BackendApplicationTests.IsolatedSchema.class)
class BackendApplicationTests {
    private static final String SCHEMA = "backend_test_" + UUID.randomUUID().toString().replace("-", "");
    private final HttpClient client = HttpClient.newHttpClient();
    @Autowired JsonMapper json;
    @LocalServerPort int port;

    static class IsolatedSchema implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        private static Path fixtureDirectory;

        @Override
        public void initialize(ConfigurableApplicationContext context) {
            String url = context.getEnvironment().getRequiredProperty("spring.datasource.url");
            String testUrl = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;
            try {
                fixtureDirectory = Files.createTempDirectory("flood-api-osm-");
                // A valley rising 0.2 m per cell either side of a canal at 98.985° E, under the demo districts.
                int canal = (int) Math.round(0.985 * FloodTileStore.TILE_CELLS);
                FloodTileFixtures.write(fixtureDirectory.resolve("flood-tiles"), 18, 98,
                        (row, column) -> 3000 + 2 * Math.abs(column - canal), (row, column) -> column == canal ? 1 : 0);
            } catch (IOException error) {
                throw new java.io.UncheckedIOException(error);
            }
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                    "spring.datasource.url=" + testUrl, "spring.flyway.schemas=" + SCHEMA,
                    "app.osm.pbf-path=" + fixtureDirectory.resolve("streets.osm").toString().replace('\\', '/'),
                    "app.osm.graph-dir=" + fixtureDirectory.resolve("graph").toString().replace('\\', '/'),
                    "app.flood.tiles-dir=" + fixtureDirectory.resolve("flood-tiles").toString().replace('\\', '/'));
        }
    }

    @AfterAll
    static void removeTestSchema(@Autowired JdbcTemplate jdbc) throws IOException {
        jdbc.execute("drop schema if exists " + SCHEMA + " cascade");
        FileSystemUtils.deleteRecursively(IsolatedSchema.fixtureDirectory);
    }

    @BeforeEach
    void clearTestData(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("truncate table " + SCHEMA + ".node, " + SCHEMA + ".transport_mode, "
                + SCHEMA + ".scenario, " + SCHEMA + ".relief_kit cascade");
    }

    @Test
    void loadsPaperDemandAndRunsBothSolversThroughTheApi() throws Exception {
        assertEquals("UP", request("GET", "/actuator/health", null, 200).get("status").asString());
        assertEquals(0, api("GET", "/nodes", null, 200).size());
        var loaded = api("POST", "/sample-data/chiang-mai-2024", "{}", 200);
        assertEquals(12, loaded.get("nodes").asInt());
        assertEquals(35, loaded.get("scenarioCommunities").asInt());
        api("POST", "/sample-data/chiang-mai-2024", "{}", 409);
        var scenarios = api("GET", "/scenarios", null, 200);
        int[] expected = {151, 1012, 1361};
        for (int i = 0; i < expected.length; i++) {
            int kits = 0;
            for (var community : api("GET", "/scenarios/" + scenarios.get(i).get("id").asLong()
                    + "/demand?alpha=0.5", null, 200)) kits += community.get("kits").asInt();
            assertEquals(expected[i], kits);
        }
        long scenario = scenarios.get(0).get("id").asLong();
        var byNumber = new HashMap<Integer, Long>();
        api("GET", "/nodes", null, 200).forEach(node -> {
            assertTrue(node.get("latitude").isNumber(), node.toString());
            assertTrue(node.get("longitude").isNumber(), node.toString());
            byNumber.put(node.get("nodeNo").asInt(), node.get("id").asLong());
        });
        assertEquals("MAP_UNAVAILABLE", api("POST", "/road-links/compute", "{}", 503).get("error").asString());
        var request = "{\"scenarioId\":%d,\"alpha\":0.5,\"solver\":\"%s\",\"maxTrips\":4}";
        var unreachable = api("POST", "/runs", request.formatted(scenario, "MILP"), 422);
        assertTrue(unreachable.get("message").asString().contains("Community 2"));

        for (int number : new int[]{0, 2, 3}) {
            api("PATCH", "/nodes/" + byNumber.get(number) + "/location",
                    "{\"latitude\":18.8,\"longitude\":" + (98.9 + number * 0.01) + "}", 200);
        }
        var links = upload("/road-links/import", """
                fromNodeNo,toNodeNo,mode,scenarioName,distanceKm,accessible
                0,2,TRUCK,,2,true
                2,0,TRUCK,,2,true
                0,3,TRUCK,,2,true
                3,0,TRUCK,,2,true
                2,3,TRUCK,,1,true
                3,2,TRUCK,,1,true
                0,99,TRUCK,,1,true
                """);
        assertEquals(6, links.get("created").asInt());
        assertEquals(8, links.get("errors").get(0).get("line").asInt());
        var copy = api("POST", "/scenarios/" + scenario + "/copy", "{\"name\":\"Test flood\"}", 201);
        long copyId = copy.get("id").asLong();
        assertEquals(2, api("GET", "/scenarios/" + copyId + "/communities", null, 200).size());
        var communities = upload("/scenario-communities/import", """
                scenarioName,nodeNo,name,latitude,longitude,households,waterLevelM
                Test flood,30,"A, B",18.81,98.95,4,0.25
                Test flood,31,Invalid,18.81,98.95,-5,0.25
                """);
        assertEquals(1, communities.get("created").asInt());
        assertEquals(3, communities.get("errors").get(0).get("line").asInt());
        assertEquals(3, api("GET", "/scenarios/" + copyId + "/communities", null, 200).size());

        api("PUT", "/scenarios/" + copyId + "/communities",
                "[{\"nodeId\":%d,\"households\":2,\"waterLevelM\":0.25}]".formatted(byNumber.get(2)), 200);
        var truck = api("GET", "/modes", null, 200).get(0);
        var closure = """
                {"fromNodeId":%d,"toNodeId":%d,"modeId":%d,"scenarioId":%d,"distanceKm":2,"accessible":false}
                """.formatted(byNumber.get(0), byNumber.get(2), truck.get("id").asLong(), copyId);
        api("POST", "/road-links", closure, 201);
        api("POST", "/runs", request.formatted(copyId, "MILP"), 422);
        var airRequest = """
                {"scenarioId":%d,"alpha":0.5,"solver":"MILP","maxTrips":3,"modes":["DRONE"]}
                """.formatted(copyId);
        assertTrue(api("POST", "/runs", airRequest, 422).get("message").asString().contains("launch point"));
        var launch = api("POST", "/nodes", """
                {"nodeNo":40,"kind":"LAUNCH_POINT","name":"Launch point","latitude":18.8,"longitude":98.921}
                """, 201);
        var airborne = solve(airRequest, "OPTIMAL");
        assertEquals(2, airborne.get("trips").size());
        assertEquals(launch.get("id").asLong(), airborne.get("trips").get(0).get("originId").asLong());

        var greedy = solve(request.formatted(scenario, "GREEDY"), "FEASIBLE");
        var exact = solve(request.formatted(scenario, "MILP"), "OPTIMAL");
        assertEquals(151, exact.get("trips").get(0).get("loadUnits").asInt());
        assertTrue(exact.get("objectiveMin").asDouble() <= greedy.get("objectiveMin").asDouble());
        assertEquals(exact.get("objectiveMin").asDouble(), exact.get("durationByMode").get("TRUCK").asDouble());
        String runPath = "/runs/" + exact.get("id").asLong();
        var geo = api("GET", runPath + "/geojson", null, 200);
        assertEquals("LineString", geo.get("features").get(0).get("geometry").get("type").asString());
        api("PATCH", "/nodes/" + byNumber.get(2) + "/location", "{\"latitude\":19,\"longitude\":99}", 200);
        assertEquals(geo, api("GET", runPath + "/geojson", null, 200));
        api("DELETE", "/scenarios/" + scenario, null, 409);
        api("DELETE", runPath, null, 204);
        api("GET", runPath, null, 404);

        verifyDemoDataset();
        verifyResponseFormats();
        verifyMapComputation();
    }

    @Test
    void recalculatesFloodExtentWhenCommunityDepthsChange() throws Exception {
        api("POST", "/sample-data/api-demo", "{}", 200);
        long demoId = api("GET", "/scenarios", null, 200).get(0).get("id").asLong();
        long customId = api("POST", "/scenarios/" + demoId + "/copy",
                "{\"name\":\"Custom water level test\"}", 201).get("id").asLong();
        String path = "/scenarios/" + customId;
        var before = api("GET", path + "/flood-extent", null, 200);
        assertEquals("ESTIMATED", before.get("status").asString());
        var raisedDepths = api("GET", path + "/communities", null, 200).valueStream()
                .map(district -> java.util.Map.of(
                        "nodeId", district.get("nodeId").asLong(),
                        "households", district.get("households").asInt(),
                        "waterLevelM", district.get("waterLevelM").asDouble() + 0.5))
                .toList();
        api("PUT", path + "/communities", json.writeValueAsString(raisedDepths), 200);
        var after = api("GET", path + "/flood-extent", null, 200);
        assertEquals(before.get("waterSurfaceM").asDouble() + 0.5, after.get("waterSurfaceM").asDouble(), 1e-9);
        assertNotEquals(before.get("features"), after.get("features"));
    }

    private void verifyDemoDataset() throws Exception {
        var datasets = api("GET", "/sample-data", null, 200);
        assertTrue(datasets.valueStream().anyMatch(dataset -> dataset.get("id").asString().equals("api-demo")));
        api("POST", "/sample-data/api-demo", "{}", 409);
        var counts = api("POST", "/sample-data/api-demo", "{\"replace\":true}", 200);
        assertEquals(5, counts.get("nodes").asInt());
        assertEquals(9, api("GET", "/road-links", null, 200).size());

        var scenarios = api("GET", "/scenarios", null, 200);
        long mixed = scenarios.get(0).get("id").asLong();
        long blocked = scenarios.get(1).get("id").asLong();
        String request = "{\"scenarioId\":%d,\"alpha\":0.5,\"solver\":\"%s\",\"maxTrips\":12}";
        var greedy = solve(request.formatted(mixed, "GREEDY"), "FEASIBLE");
        var optimal = solve(request.formatted(mixed, "MILP"), "OPTIMAL");
        for (var run : java.util.List.of(greedy, optimal)) {
            var trips = run.get("trips");
            assertEquals(4, trips.size());
            assertEquals(23, trips.valueStream().mapToInt(trip -> trip.get("loadUnits").asInt()).sum());
            assertEquals(3, trips.valueStream().filter(trip -> trip.get("mode").asString().equals("BOAT")).count());
            var features = api("GET", "/runs/" + run.get("id").asLong() + "/geojson", null, 200).get("features");
            assertEquals(4, features.valueStream().filter(feature -> feature.get("geometry").get("type")
                    .asString().equals("LineString")).count());
        }
        assertTrue(api("POST", "/runs", request.formatted(blocked, "MILP"), 422).get("message").asString()
                .contains("Canal district"));
        api("POST", "/runs", request.formatted(blocked, "GREEDY"), 422);
        var droneRequest = """
                {"scenarioId":%d,"alpha":0.5,"solver":"MILP","maxTrips":12,"modes":["DRONE"]}
                """.formatted(blocked);
        var drone = solve(droneRequest, "OPTIMAL");
        assertEquals(11, drone.get("totalTrips").asInt());
        assertTrue(drone.get("trips").valueStream().allMatch(trip -> trip.get("mode").asString().equals("DRONE")));
        assertEquals(11, solve(droneRequest.replace("MILP", "GREEDY"), "FEASIBLE").get("totalTrips").asInt());
        System.out.println("SCENARIO_RESULT Demo mixed flood | 23 kits | GREEDY FEASIBLE 4 | MILP OPTIMAL 4");
        System.out.println("SCENARIO_RESULT Demo blocked crossing | 11 kits | default modes HTTP 422 | drone 11 trips with both solvers");
    }

    @Test
    void createsUpdatesFiltersAndDeletesReferenceData() throws Exception {
        api("GET", "/relief-kit", null, 404);
        api("POST", "/sample-data/unknown", "{}", 404);
        String kit = """
                {"name":"Test kit","weightKg":{"low":4,"mid":5,"high":6},"volumeM3":{"low":0.04,"mid":0.05,"high":0.06}}
                """;
        long kitId = api("PUT", "/relief-kit", kit, 200).get("id").asLong();
        assertEquals(kitId, api("PUT", "/relief-kit", kit.replace("Test kit", "Updated kit"), 200)
                .get("id").asLong());
        assertEquals("Updated kit", api("GET", "/relief-kit", null, 200).get("name").asString());

        String depotBody = "{\"nodeNo\":1,\"kind\":\"DEPOT\",\"name\":\"Depot\",\"capacityM3\":100}";
        long depot = api("POST", "/nodes", depotBody, 201).get("id").asLong();
        api("POST", "/nodes", depotBody, 409);
        String zoneBody = "{\"nodeNo\":2,\"kind\":\"COMMUNITY\",\"name\":\"Zone\"}";
        String zone = "/nodes/" + api("POST", "/nodes", zoneBody, 201).get("id").asLong();
        long zoneId = api("GET", "/nodes?kind=COMMUNITY", null, 200).get(0).get("id").asLong();
        assertEquals("Updated zone", api("PUT", zone, zoneBody.replace("Zone", "Updated zone"), 200)
                .get("name").asString());
        api("PATCH", zone + "/location", "{\"latitude\":100,\"longitude\":99}", 400);

        String modeBody = """
                {"code":"VAN","kind":"ROAD","name":"Van","capacityKg":60,"speedKmh":{"low":30,"mid":40,"high":50}}
                """;
        long mode = api("POST", "/modes", modeBody, 201).get("id").asLong();
        api("POST", "/modes", modeBody, 409);
        assertEquals(65, api("PUT", "/modes/" + mode, modeBody.replace("60", "65"), 200)
                .get("capacityKg").asInt());

        String scenarioBody = """
                {"name":"CRUD scenario","sortOrder":2,"responseTimeCoeff":1,
                 "evacuationProportion":{"low":0.05,"mid":0.1,"high":0.15}}
                """;
        long scenario = api("POST", "/scenarios", scenarioBody, 201).get("id").asLong();
        api("POST", "/scenarios", scenarioBody, 409);
        String scenarioPath = "/scenarios/" + scenario;
        assertEquals(9, api("PUT", scenarioPath, scenarioBody.replace("\"sortOrder\":2", "\"sortOrder\":9"), 200)
                .get("sortOrder").asInt());
        api("GET", scenarioPath + "/demand?alpha=1.1", null, 400);
        api("PUT", scenarioPath + "/communities", """
                [{"nodeId":%d,"households":10,"waterLevelM":0.1}]
                """.formatted(zoneId), 200);

        String linkBody = """
                {"fromNodeId":%d,"toNodeId":%d,"modeId":%d,"scenarioId":%d,"distanceKm":2,"accessible":true}
                """.formatted(depot, zoneId, mode, scenario);
        long link = api("POST", "/road-links", linkBody, 201).get("id").asLong();
        api("POST", "/road-links", linkBody, 409);
        assertEquals(3, api("PUT", "/road-links/" + link, linkBody.replace("\"distanceKm\":2", "\"distanceKm\":3"), 200)
                .get("distanceKm").asInt());
        assertEquals(1, api("GET", "/road-links?modeId=" + mode + "&scenarioId=" + scenario, null, 200).size());
        api("DELETE", zone, null, 409);
        api("DELETE", "/modes/" + mode, null, 409);
        long copied = api("POST", scenarioPath + "/copy", "{\"name\":\"Copy\"}", 201).get("id").asLong();
        assertEquals(1, api("GET", "/scenarios/" + copied + "/communities", null, 200).size());
        assertEquals(1, api("GET", "/road-links?scenarioId=" + copied, null, 200).size());
        api("DELETE", "/scenarios/" + copied, null, 204);
        assertEquals(0, api("GET", "/road-links?scenarioId=" + copied, null, 200).size());
        api("DELETE", "/road-links/" + link, null, 204);
        api("DELETE", "/road-links/" + link, null, 404);
        api("DELETE", scenarioPath, null, 204);
        api("DELETE", zone, null, 204);
        api("DELETE", "/modes/" + mode, null, 204);
    }

    @Test
    void checksAllChiangMaiScenariosAndSolvesCompleteOnesWithTestLinks() throws Exception {
        api("POST", "/sample-data/chiang-mai-2024", "{}", 200);
        var scenarios = api("GET", "/scenarios", null, 200);
        int[] expected = {151, 1012, 1361, 1726, 2339};
        int[] communityCounts = {2, 5, 9, 9, 10};
        String request = "{\"scenarioId\":%d,\"solver\":\"%s\",\"alpha\":0.5,\"maxTrips\":10,\"timeLimitS\":10}";
        String[] solvers = {"GREEDY", "MILP"};
        for (int index = 0; index < expected.length; index++) {
            long id = scenarios.get(index).get("id").asLong();
            var demand = api("GET", "/scenarios/" + id + "/demand", null, 200);
            assertEquals(communityCounts[index], demand.size());
            assertEquals(expected[index], demand.valueStream().mapToInt(row -> row.get("kits").asInt()).sum());
            for (String solver : solvers) {
                api("POST", "/runs", request.formatted(id, solver), 422);
            }
        }

        long scenarioFive = scenarios.get(4).get("id").asLong();
        var community26 = api("GET", "/scenarios/" + scenarioFive + "/communities", null, 200).valueStream()
                .filter(row -> row.get("nodeNo").asInt() == 26).findFirst().orElseThrow();
        assertEquals(46, community26.get("households").asInt());
        assertEquals(0.88, community26.get("waterLevelM").asDouble());

        var csv = new StringBuilder("fromNodeNo,toNodeNo,mode,scenarioName,distanceKm,accessible\n");
        for (int node = 2; node <= 10; node++) {
            csv.append("0,").append(node).append(",TRUCK,,1,true\n");
            csv.append(node).append(",0,TRUCK,,1,true\n");
        }
        assertEquals(18, upload("/road-links/import", csv.toString()).get("created").asInt());
        for (int index = 0; index < 3; index++) {
            long id = scenarios.get(index).get("id").asLong();
            var communities = api("GET", "/scenarios/" + id + "/communities", null, 200);
            for (String solver : solvers) {
                var result = solve(request.formatted(id, solver), solver.equals("MILP") ? "OPTIMAL" : "FEASIBLE");
                assertEquals(communities.size(), result.get("totalTrips").asInt());
                assertEquals(expected[index], result.get("trips").valueStream().mapToInt(trip -> trip.get("loadUnits").asInt()).sum());
                System.out.printf("SCENARIO_RESULT Chiang Mai %d | %s %s | %d kits | %d trips%n",
                        index + 1, solver, result.get("status").asString(), expected[index], result.get("totalTrips").asInt());
            }
            var runs = api("GET", "/runs?scenarioId=" + id, null, 200);
            assertEquals(2, runs.size());
            assertEquals("MILP", runs.get(0).get("solver").asString());
        }
        assertEquals(6, api("GET", "/runs", null, 200).size());
    }

    private void verifyResponseFormats() throws Exception {
        long scenario = api("GET", "/scenarios", null, 200).get(0).get("id").asLong();
        long run = api("GET", "/runs?scenarioId=" + scenario, null, 200).get(0).get("id").asLong();
        for (String path : java.util.List.of("/api/nodes", "/api/modes", "/api/relief-kit", "/api/scenarios",
                "/api/scenarios/" + scenario + "/communities", "/api/scenarios/" + scenario + "/demand",
                "/api/road-links", "/api/runs", "/api/runs/" + run, "/api/runs/" + run + "/geojson",
                "/api/sample-data", "/api/runs/999999999", "/actuator/health")) {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(10)).header("Accept", "application/xml").GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(406, response.statusCode(), path + " should reject XML");
        }

        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/runs/" + run))
                .timeout(Duration.ofSeconds(10)).header("Accept", "application/xml, application/json;q=0.8").GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("content-type").orElse("").startsWith("application/json"));
    }

    private void verifyMapComputation() throws Exception {
        try (var source = getClass().getResourceAsStream("/osm/one-way-loop.osm")) {
            assertNotNull(source);
            Files.copy(source, IsolatedSchema.fixtureDirectory.resolve("streets.osm"));
        }
        long boat = api("GET", "/modes", null, 200).valueStream()
                .filter(mode -> mode.get("code").asString().equals("BOAT")).findFirst().orElseThrow().get("id").asLong();
        for (var node : api("GET", "/nodes", null, 200)) {
            int nodeNo = node.get("nodeNo").asInt();
            String path = "/nodes/" + node.get("id").asLong();
            if (nodeNo < 2) {
                api("PATCH", path + "/location", """
                        {"latitude":18.8,"longitude":%s}
                        """.formatted(nodeNo == 0 ? "98.98" : "98.99"), 200);
            } else {
                String body = "{\"nodeNo\":%d,\"kind\":%s,\"name\":%s}".formatted(nodeNo,
                        node.get("kind"), node.get("name"));
                api("PUT", path, body, 200);
            }
        }
        var computed = api("POST", "/road-links/compute", "{\"modes\":[\"BOAT\"]}", 200);
        assertEquals(2, computed.get("created").asInt());
        assertEquals(3, computed.get("missingCoordinates").size());
        assertEquals(0, computed.get("unreachable").size());
        var links = api("GET", "/road-links?modeId=" + boat, null, 200);
        assertEquals(2, links.valueStream().filter(link -> link.get("source").asString().equals("OSM")
                && link.get("accessible").asBoolean() && !link.get("geometry").asString().isBlank()).count());
        assertEquals(1, links.valueStream().filter(link -> !link.get("scenarioId").isNull()
                && !link.get("accessible").asBoolean()).count());
        var depot = api("GET", "/nodes?kind=DEPOT", null, 200).get(0).get("id").asLong();
        api("PATCH", "/nodes/" + depot + "/location", "{\"latitude\":18.8,\"longitude\":98.981}", 200);
        assertEquals(2, api("GET", "/road-links?modeId=" + boat, null, 200).valueStream()
                .filter(link -> link.get("source").asString().equals("OSM") && !link.get("accessible").asBoolean()).count());
        assertEquals(2, api("POST", "/road-links/compute", "{\"modes\":[\"BOAT\"]}", 200).get("updated").asInt());
        verifyPlannerRun();
    }

    private void verifyPlannerRun() throws Exception {
        long existingScenario = api("GET", "/scenarios", null, 200).get(0).get("id").asLong();
        int existingNodes = api("GET", "/scenarios/" + existingScenario + "/nodes", null, 200).size();
        String draft = """
                {"name":"Planner test","alpha":0.5,"evacuationPercent":0,"points":[
                    {"kind":"DEPOT","name":"Planner depot","latitude":18.8,"longitude":98.98,"capacityM3":%s},
                    {"kind":"COMMUNITY","name":"Planner district","latitude":18.8,"longitude":98.99,
                     "households":2,"waterLevelM":0.3}
                ]}
                """;
        int scenarioCount = api("GET", "/scenarios", null, 200).size();
        api("POST", "/runs/planner", draft.formatted("0.001"), 422);
        assertEquals(scenarioCount, api("GET", "/scenarios", null, 200).size());
        assertEquals(existingNodes, api("GET", "/nodes", null, 200).size());

        var queued = api("POST", "/runs/planner", draft.formatted("100"), 202);
        long scenarioId = queued.get("scenarioId").asLong();
        assertEquals(2, api("GET", "/scenarios/" + scenarioId + "/nodes", null, 200).size());
        assertEquals(existingNodes, api("GET", "/scenarios/" + existingScenario + "/nodes", null, 200).size());
        assertEquals("OPTIMAL", awaitRun(queued, "OPTIMAL").get("status").asString());
    }

    private JsonNode solve(String body, String expectedStatus) throws Exception {
        var queued = api("POST", "/runs", body, 202);
        return awaitRun(queued, expectedStatus);
    }

    private JsonNode awaitRun(JsonNode queued, String expectedStatus) throws Exception {
        assertEquals("QUEUED", queued.get("status").asString());
        String endpoint = "/runs/" + queued.get("id").asLong();
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        do {
            var detail = api("GET", endpoint, null, 200);
            String status = detail.get("status").asString();
            if (!status.equals("QUEUED") && !status.equals("RUNNING")) {
                assertEquals(expectedStatus, status, detail.toString());
                return detail;
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        return fail("Run did not finish within 30 seconds");
    }

    private JsonNode upload(String path, String csv) throws Exception {
        String boundary = "csv-test";
        String body = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"test.csv\""
                + "\r\nContent-Type: text/csv\r\n\r\n" + csv + "\r\n--" + boundary + "--\r\n";
        return send("POST", "/api" + path, body, "multipart/form-data; boundary=" + boundary, 200);
    }

    private JsonNode api(String method, String path, String body, int status) throws Exception {
        return request(method, "/api" + path, body, status);
    }

    private JsonNode request(String method, String path, String body, int status) throws Exception {
        return send(method, path, body, "application/json", status);
    }

    private JsonNode send(String method, String path, String body, String contentType, int status) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", contentType).header("Accept", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), method + " " + path + " " + response.body());
        if (!response.body().isEmpty()) {
            assertTrue(response.headers().firstValue("content-type").orElse("").startsWith("application/json"),
                    method + " " + path + " should return JSON");
        }
        return response.body().isEmpty() ? null : json.readTree(response.body());
    }
}
