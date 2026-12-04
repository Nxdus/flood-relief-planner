package com.oop.backend.data;

import com.oop.backend.api.ApiError;
import com.oop.backend.domain.Model.*;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

@Service
public class CsvImportService {
    public record RowError(long line, String message) {}
    public record Result(int created, int updated, List<RowError> errors) {}
    private static final List<String> COMMUNITY_COLUMNS = List.of("scenarioName", "nodeNo", "name",
            "latitude", "longitude", "households", "waterLevelM");
    private static final List<String> LINK_COLUMNS = List.of("fromNodeNo", "toNodeNo", "mode",
            "scenarioName", "distanceKm", "accessible");

    private final DomainStore store;
    private final ReferenceService reference;
    private final TransactionTemplate transaction;

    public CsvImportService(DomainStore store, ReferenceService reference, PlatformTransactionManager manager) {
        this.store = store;
        this.reference = reference;
        this.transaction = new TransactionTemplate(manager);
    }

    public Result communities(MultipartFile file) { return read(file, COMMUNITY_COLUMNS, this::community); }
    public Result links(MultipartFile file) { return read(file, LINK_COLUMNS, this::link); }

    private Result read(MultipartFile file, List<String> columns, Function<CSVRecord, Boolean> write) {
        var errors = new ArrayList<RowError>();
        int created = 0;
        int updated = 0;
        try (var reader = new PushbackReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            int first = reader.read();
            if (first != -1 && first != 0xfeff) reader.unread(first);
            try (var parser = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true)
                    .setDuplicateHeaderMode(org.apache.commons.csv.DuplicateHeaderMode.DISALLOW)
                    .setIgnoreEmptyLines(false).setTrim(true).get().parse(reader)) {
                if (!parser.getHeaderMap().keySet().containsAll(columns)) {
                    throw ApiError.invalid("file", "Required CSV columns: " + String.join(", ", columns));
                }
                var iterator = parser.iterator();
                while (true) {
                    long line = parser.getCurrentLineNumber() + 1;
                    CSVRecord row;
                    try {
                        if (!iterator.hasNext()) break;
                        row = iterator.next();
                    } catch (UncheckedIOException | IllegalStateException error) {
                        errors.add(new RowError(line, "Malformed CSV record"));
                        break;
                    }
                    try {
                        if (!row.isConsistent()) throw ApiError.invalid("file", "Incorrect number of columns");
                        if (Boolean.TRUE.equals(transaction.execute(status -> {
                            store.lockWrites();
                            return write.apply(row);
                        }))) created++;
                        else updated++;
                    } catch (ApiError | IllegalArgumentException error) {
                        errors.add(new RowError(line, error.getMessage()));
                    } catch (DataIntegrityViolationException error) {
                        errors.add(new RowError(line, "Row violates a data constraint"));
                    }
                }
            }
        } catch (IOException | IllegalArgumentException error) {
            throw ApiError.invalid("file", "Could not read CSV: " + error.getMessage());
        }
        return new Result(created, updated, List.copyOf(errors));
    }

    private boolean community(CSVRecord row) {
        long scenario = scenario(row.get("scenarioName")).id();
        int number = integer(row, "nodeNo");
        var existing = store.jdbc().query("select * from node where node_no=?", DomainStore.NODE, number);
        var node = existing.isEmpty() ? reference.saveNode(null, new Node(null, number, NodeKind.COMMUNITY,
                row.get("name"), optionalDecimal(row, "latitude"), optionalDecimal(row, "longitude"), null))
                : existing.getFirst();
        boolean created = store.count("select count(*) from scenario_community where scenario_id=? and node_id=?",
                scenario, node.id()) == 0;
        reference.upsertCommunity(scenario, new CommunityInput(node.id(), integer(row, "households"),
                decimal(row, "waterLevelM")));
        return created;
    }

    private boolean link(CSVRecord row) {
        long from = node(integer(row, "fromNodeNo")).id();
        long to = node(integer(row, "toNodeNo")).id();
        var mode = store.require("Mode " + row.get("mode"), "select * from transport_mode where code=?",
                DomainStore.MODE, row.get("mode"));
        Long scenarioId = row.get("scenarioName").isEmpty() ? null : scenario(row.get("scenarioName")).id();
        boolean accessible = switch (row.get("accessible").toLowerCase(java.util.Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw ApiError.invalid("accessible", "must be true or false");
        };
        var existing = store.jdbc().query("""
                select * from road_link where from_node_id=? and to_node_id=? and mode_id=?
                and scenario_id is not distinct from cast(? as bigint)
                """, DomainStore.LINK, from, to, mode.id(), scenarioId);
        Long id = existing.isEmpty() ? null : existing.getFirst().id();
        reference.saveLink(id, new RoadLink(null, from, to, mode.id(), scenarioId,
                decimal(row, "distanceKm"), accessible, LinkSource.CSV, null));
        return id == null;
    }

    private Node node(int number) {
        return store.require("Node number " + number, "select * from node where node_no=?", DomainStore.NODE, number);
    }

    private Scenario scenario(String name) {
        return store.require("Scenario " + name, "select * from scenario where name=?", DomainStore.SCENARIO, name);
    }

    private static int integer(CSVRecord row, String field) {
        try {
            return Integer.parseInt(row.get(field));
        } catch (NumberFormatException error) {
            throw ApiError.invalid(field, field + " must be an integer");
        }
    }

    private static Double optionalDecimal(CSVRecord row, String field) {
        return row.get(field).isEmpty() ? null : decimal(row, field);
    }

    private static double decimal(CSVRecord row, String field) {
        try {
            double value = Double.parseDouble(row.get(field));
            if (Double.isFinite(value)) return value;
        } catch (NumberFormatException ignored) {
            // Report the column with the invalid value.
        }
        throw ApiError.invalid(field, field + " must be a finite number");
    }
}
