package com.oop.backend.api;

import com.oop.backend.data.CsvImportService;
import com.oop.backend.data.DomainStore;
import com.oop.backend.data.ReferenceService;
import com.oop.backend.domain.Model.RoadLink;
import com.oop.backend.map.RoadNetworkService;
import com.oop.backend.map.RoadNetworkService.ComputeRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
class RoadNetworkController {
    private final DomainStore store;
    private final ReferenceService reference;
    private final CsvImportService csv;
    private final RoadNetworkService network;

    RoadNetworkController(DomainStore store, ReferenceService reference, CsvImportService csv, RoadNetworkService network) {
        this.store = store;
        this.reference = reference;
        this.csv = csv;
        this.network = network;
    }

    @GetMapping("/road-links")
    List<RoadLink> links(@RequestParam(required = false) Long modeId, @RequestParam(required = false) Long scenarioId) {
        return store.links(modeId, scenarioId);
    }

    @PostMapping("/road-links")
    @ResponseStatus(HttpStatus.CREATED)
    RoadLink create(@RequestBody RoadLink input) { return reference.saveLink(null, input); }

    @PutMapping("/road-links/{id}")
    RoadLink replace(@PathVariable long id, @RequestBody RoadLink input) { return reference.saveLink(id, input); }

    @DeleteMapping("/road-links/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id) { reference.deleteLink(id); }

    @PostMapping("/road-links/compute")
    RoadNetworkService.ComputeResult compute(@RequestBody(required = false) ComputeRequest request) {
        return network.compute(request == null ? new ComputeRequest(null, false) : request);
    }

    @PostMapping(path = "/road-links/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    CsvImportService.Result importLinks(@RequestPart("file") MultipartFile file) { return csv.links(file); }

    @PostMapping(path = "/scenario-communities/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    CsvImportService.Result importCommunities(@RequestPart("file") MultipartFile file) { return csv.communities(file); }
}
