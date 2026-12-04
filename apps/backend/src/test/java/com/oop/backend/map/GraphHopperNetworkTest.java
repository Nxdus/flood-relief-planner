package com.oop.backend.map;

import com.oop.backend.domain.Model.Node;
import com.oop.backend.domain.Model.NodeKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class GraphHopperNetworkTest {
    @TempDir Path temp;

    @Test
    void usesOfflineRoadsAndLetsBoatsReverseAOneWayStreet() throws Exception {
        var extract = temp.resolve("streets.osm");
        Files.writeString(extract, """
                <osm version="0.6" generator="fixture">
                  <node id="1" lat="18.8" lon="98.98"/>
                  <node id="2" lat="18.8" lon="98.99"/>
                  <node id="3" lat="18.83" lon="98.99"/>
                  <node id="4" lat="18.83" lon="98.98"/>
                  <way id="10">
                    <nd ref="1"/><nd ref="2"/>
                    <tag k="highway" v="residential"/><tag k="oneway" v="yes"/>
                  </way>
                  <way id="11">
                    <nd ref="2"/><nd ref="3"/><nd ref="4"/><nd ref="1"/>
                    <tag k="highway" v="residential"/>
                  </way>
                </osm>
                """);
        var network = new GraphHopperNetwork(extract.toString(), temp.resolve("graph").toString());
        var a = new Node(1L, 1, NodeKind.DEPOT, "A", 18.8, 98.98, 100.0);
        var b = new Node(2L, 2, NodeKind.COMMUNITY, "B", 18.8, 98.99, null);
        try {
            var roadOut = network.leg("road", a, b).orElseThrow();
            var roadBack = network.leg("road", b, a).orElseThrow();
            var boatBack = network.leg("water", b, a).orElseThrow();
            assertTrue(roadBack.distanceKm() > roadOut.distanceKm() * 2);
            assertEquals(roadOut.distanceKm(), boatBack.distanceKm(), 0.01);
            assertFalse(boatBack.geometry().isBlank());
        } finally {
            network.close();
        }
    }
}
