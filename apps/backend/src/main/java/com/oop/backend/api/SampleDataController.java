package com.oop.backend.api;

import com.oop.backend.data.SampleDataService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping(path = "/api/sample-data", produces = MediaType.APPLICATION_JSON_VALUE)
class SampleDataController {
    private final SampleDataService service;

    SampleDataController(SampleDataService service) { this.service = service; }

    record LoadRequest(Boolean replace) {}

    @GetMapping
    List<SampleDataService.Dataset> list() { return service.list(); }

    @PostMapping("/{id}")
    SampleDataService.Counts load(@PathVariable String id, @RequestBody(required = false) LoadRequest request) {
        return service.load(id, request != null && Boolean.TRUE.equals(request.replace()));
    }
}
