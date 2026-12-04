package com.oop.backend.api;

import com.oop.backend.run.RunModels.*;
import com.oop.backend.run.RunService;
import com.oop.backend.run.RunStore;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;

@RestController
@RequestMapping(path = "/api/runs", produces = MediaType.APPLICATION_JSON_VALUE)
class RunController {
    private final RunService service;
    private final RunStore runs;

    RunController(RunService service, RunStore runs) {
        this.service = service;
        this.runs = runs;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    Summary create(@RequestBody SolveRequest request) { return service.submit(request); }

    @GetMapping
    List<Summary> list(@RequestParam(required = false) Long scenarioId) { return runs.list(scenarioId); }

    @GetMapping("/{id}")
    Detail detail(@PathVariable long id) { return runs.detail(id); }

    @GetMapping("/{id}/geojson")
    JsonNode geojson(@PathVariable long id) { return runs.geojson(id); }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id) { service.delete(id); }
}
