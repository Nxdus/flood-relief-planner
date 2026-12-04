package com.oop.backend.api;

import com.oop.backend.data.DomainStore;
import com.oop.backend.data.ReferenceService;
import com.oop.backend.domain.Model.*;
import com.oop.backend.map.FloodExtentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
class ReferenceController {
    private final DomainStore store;
    private final ReferenceService service;
    private final FloodExtentService floodExtent;

    ReferenceController(DomainStore store, ReferenceService service, FloodExtentService floodExtent) {
        this.store = store;
        this.service = service;
        this.floodExtent = floodExtent;
    }

    record Location(Double latitude, Double longitude) {}
    record CopyScenario(String name) {}

    @GetMapping("/nodes")
    List<Node> nodes(@RequestParam(required = false) NodeKind kind) { return store.nodes(kind); }

    @PostMapping("/nodes")
    @ResponseStatus(HttpStatus.CREATED)
    Node createNode(@RequestBody Node node) { return service.saveNode(null, node); }

    @PutMapping("/nodes/{id}")
    Node updateNode(@PathVariable long id, @RequestBody Node node) { return service.saveNode(id, node); }

    @PatchMapping("/nodes/{id}/location")
    Node moveNode(@PathVariable long id, @RequestBody Location location) {
        return service.moveNode(id, location.latitude(), location.longitude());
    }

    @DeleteMapping("/nodes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteNode(@PathVariable long id) { service.deleteNode(id); }

    @GetMapping("/modes")
    List<TransportMode> modes() { return store.modes(); }

    @PostMapping("/modes")
    @ResponseStatus(HttpStatus.CREATED)
    TransportMode createMode(@RequestBody TransportMode mode) { return service.saveMode(null, mode); }

    @PutMapping("/modes/{id}")
    TransportMode updateMode(@PathVariable long id, @RequestBody TransportMode mode) {
        return service.saveMode(id, mode);
    }

    @DeleteMapping("/modes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteMode(@PathVariable long id) { service.deleteMode(id); }

    @GetMapping("/relief-kit")
    ReliefKit kit() { return store.kit(); }

    @PutMapping("/relief-kit")
    ReliefKit saveKit(@RequestBody ReliefKit kit) { return service.saveKit(kit); }

    @GetMapping("/scenarios")
    List<Scenario> scenarios() { return store.scenarios(); }

    @PostMapping("/scenarios")
    @ResponseStatus(HttpStatus.CREATED)
    Scenario createScenario(@RequestBody Scenario scenario) { return service.saveScenario(null, scenario); }

    @PutMapping("/scenarios/{id}")
    Scenario updateScenario(@PathVariable long id, @RequestBody Scenario scenario) {
        return service.saveScenario(id, scenario);
    }

    @PostMapping("/scenarios/{id}/copy")
    @ResponseStatus(HttpStatus.CREATED)
    Scenario copyScenario(@PathVariable long id, @RequestBody CopyScenario request) {
        return service.copyScenario(id, request.name());
    }

    @DeleteMapping("/scenarios/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteScenario(@PathVariable long id) { service.deleteScenario(id); }

    @GetMapping("/scenarios/{id}/communities")
    List<ScenarioCommunity> communities(@PathVariable long id) { return service.communities(id); }

    @GetMapping("/scenarios/{id}/nodes")
    List<Node> scenarioNodes(@PathVariable long id) {
        store.scenario(id);
        return store.scenarioNodes(id);
    }

    @GetMapping("/scenarios/{id}/flood-extent")
    FloodExtentService.Extent floodExtent(@PathVariable long id) { return floodExtent.estimate(id); }

    @PutMapping("/scenarios/{id}/communities")
    List<ScenarioCommunity> replaceCommunities(@PathVariable long id, @RequestBody List<CommunityInput> input) {
        return service.replaceCommunities(id, input);
    }

    @GetMapping("/scenarios/{id}/demand")
    List<Demand> demand(@PathVariable long id, @RequestParam(defaultValue = "0.5") double alpha) {
        return service.demand(id, alpha);
    }
}
