"use client";

import { maplibreGL } from "@maplibre/maplibre-gl-leaflet";
import {
  divIcon,
  geoJSON,
  latLngBounds,
  Marker as LeafletMarker,
  type LatLngBounds,
  type LatLngTuple,
} from "leaflet";
import {
  HouseIcon,
  LocateFixedIcon,
  MapPinIcon,
  WarehouseIcon,
} from "lucide-react";
import { useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import {
  MapContainer,
  Marker,
  Polygon,
  Polyline,
  Tooltip,
  useMap,
  useMapEvents,
} from "react-leaflet";
import { closedLinkStyle, type ClosedLinkPath } from "@/lib/scenario-map";
import { cn } from "@/lib/utils";
import { waterLevelBands, waterLevelColor } from "@/lib/water-level";
import type { FloodExtent, MapNode, RunGeoJson } from "@/lib/planner-api";
import "leaflet/dist/leaflet.css";
import "maplibre-gl/dist/maplibre-gl.css";

const markerStyles = {
  DEPOT: {
    Icon: WarehouseIcon,
    label: "Depot",
    color: "bg-primary text-primary-foreground",
  },
  COMMUNITY: {
    Icon: HouseIcon,
    label: "District",
    color: waterLevelColor(undefined),
  },
  LAUNCH_POINT: {
    Icon: LocateFixedIcon,
    label: "Launch point",
    color: "bg-violet-700 text-white",
  },
  MARKER: {
    Icon: MapPinIcon,
    label: "Map point",
    color: "bg-primary text-primary-foreground",
  },
};

function NodeMarker({
  name,
  kind,
  position,
  kits,
  waterLevel,
  onMove,
  onEdit,
}: {
  name: string;
  kind: keyof typeof markerStyles;
  position: LatLngTuple;
  kits?: number;
  waterLevel?: number;
  onMove?: (latitude: number, longitude: number) => void;
  onEdit?: () => void;
}) {
  const map = useMap();
  const markerRef = useRef<LeafletMarker>(null);
  const [{ content, icon }] = useState(() => {
    const content = document.createElement("span");
    return {
      content,
      icon: divIcon({
        html: content,
        className: "",
        iconSize: [44, 44],
        iconAnchor: [22, 22],
      }),
    };
  });
  const { Icon, label, color } = markerStyles[kind];
  const district = kind === "COMMUNITY";
  const depth =
    waterLevel === undefined
      ? "No water level data"
      : `Water level: ${waterLevel} m`;
  const title = `${label}: ${name}`;

  useEffect(() => {
    const marker = markerRef.current;
    if (!marker) return;
    marker.options.title = title;
    marker.getElement()?.setAttribute("title", title);
  }, [title]);

  return (
    <Marker
      ref={markerRef}
      position={position}
      icon={icon}
      title={title}
      draggable={onMove !== undefined}
      zIndexOffset={district ? 1000 : 0}
      eventHandlers={{
        click: ({ target }) => {
          if (onEdit) {
            onEdit();
            return;
          }
          map.eachLayer((layer) => {
            if (layer instanceof LeafletMarker && layer !== target) {
              layer.closeTooltip();
            }
          });
        },
        dragend: ({ target }) => {
          const { lat, lng } = (target as LeafletMarker).getLatLng().wrap();
          onMove?.(lat, lng);
        },
      }}
    >
      {createPortal(
        <span className="grid size-11 place-items-center">
          <span
            className={cn(
              "grid size-8 place-items-center rounded-full border-2 border-white shadow-md",
              district ? waterLevelColor(waterLevel) : color,
            )}
          >
            <Icon className="size-4" aria-hidden="true" />
          </span>
        </span>,
        content,
      )}
      {!onEdit && <Tooltip direction="top" offset={[0, -16]}>
        <strong>{label}</strong> · {name}
        {district && <div>{depth}</div>}
        {kits !== undefined && <div>{kits} kits delivered</div>}
      </Tooltip>}
    </Marker>
  );
}

function Basemap() {
  const map = useMap();

  useEffect(() => {
    const layer = maplibreGL({
      style: "https://tiles.openfreemap.org/styles/positron",
    }).addTo(map);
    const basemap = layer.getMaplibreMap();
    basemap.once("style.load", () => {
      basemap.addLayer({
        id: "planning-landmarks",
        type: "symbol",
        source: "openmaptiles",
        "source-layer": "poi",
        minzoom: 13,
        filter: [
          "all",
          ["has", "name"],
          [
            "any",
            [
              "all",
              ["==", ["get", "class"], "hospital"],
              ["==", ["get", "subclass"], "hospital"],
            ],
            [
              "all",
              ["==", ["get", "class"], "place_of_worship"],
              ["==", ["get", "subclass"], "buddhist"],
            ],
            [
              "match",
              ["get", "class"],
              ["museum", "monument", "castle"],
              true,
              false,
            ],
          ],
        ],
        layout: {
          "icon-image": ["get", "class"],
          "text-field": ["get", "name"],
          "text-font": ["Noto Sans Regular"],
          "text-anchor": "top",
          "text-offset": [0, 0.8],
          "text-size": 12,
          "text-max-width": 12,
          "symbol-sort-key": [
            "case",
            ["==", ["get", "class"], "hospital"],
            -1,
            ["number", ["get", "rank"], 100],
          ],
        },
        paint: {
          "text-color": "#475569",
          "text-halo-color": "#fff",
          "text-halo-width": 1.25,
        },
      });
    });
    return () => {
      layer.remove();
    };
  }, [map]);

  return null;
}

function FitMap({ bounds }: { bounds: LatLngBounds }) {
  const map = useMap();

  useEffect(() => {
    if (!bounds.isValid()) return;
    function fit() {
      const size = map.getSize();
      const desktop = size.x >= 768;
      map.fitBounds(bounds, {
        maxZoom: 16,
        paddingTopLeft: [40, 32],
        paddingBottomRight: desktop
          ? [440, 40]
          : [32, Math.round(size.y * 0.46) + 44],
        animate: false,
      });
    }
    fit();
    map.on("resize", fit);
    return () => {
      map.off("resize", fit);
    };
  }, [bounds, map]);

  return null;
}

function PlacePoint({
  onPlace,
}: {
  onPlace: (latitude: number, longitude: number) => void;
}) {
  useMapEvents({
    click: ({ latlng }) => onPlace(latlng.lat, latlng.wrap().lng),
  });
  return null;
}

export default function RouteMap({
  data,
  nodes,
  modeColors,
  selected,
  waterLevels,
  floodExtent,
  closures,
  showBoundary,
  showClosures,
  onPlacePoint,
  onMovePoint,
  onEditPoint,
}: {
  data?: RunGeoJson;
  nodes?: MapNode[];
  modeColors?: ReadonlyMap<string, string>;
  selected?: number;
  waterLevels?: ReadonlyMap<number, number>;
  floodExtent?: FloodExtent;
  closures: ClosedLinkPath[];
  showBoundary: boolean;
  showClosures: boolean;
  onPlacePoint?: (latitude: number, longitude: number) => void;
  onMovePoint?: (id: number, latitude: number, longitude: number) => void;
  onEditPoint?: (id: number) => void;
}) {
  const locatedNodes = useMemo(
    () =>
      nodes?.flatMap((node) =>
        node.latitude === null || node.longitude === null
          ? []
          : [
              {
                ...node,
                position: [node.latitude, node.longitude] as LatLngTuple,
              },
            ],
      ) ?? [],
    [nodes],
  );
  const resultBounds = useMemo(
    () => (data?.features.length ? geoJSON(data).getBounds() : undefined),
    [data],
  );
  const floodBands = useMemo(
    () =>
      floodExtent?.features.map(({ geometry, properties }) => ({
        minDepthM: properties.minDepthM,
        color:
          waterLevelBands.find(
            ({ lowerLimit }) => lowerLimit === properties.minDepthM,
          )?.areaColor ?? waterLevelBands[0].areaColor,
        polygons: geometry.coordinates.map((polygon) =>
          polygon.map((ring) =>
            ring.map(([longitude, latitude]): LatLngTuple => [
              latitude,
              longitude,
            ]),
          ),
        ),
      })) ?? [],
    [floodExtent],
  );
  const bounds = useMemo(() => {
    const bounds = resultBounds
      ? latLngBounds(resultBounds.getSouthWest(), resultBounds.getNorthEast())
      : latLngBounds(locatedNodes.map(({ position }) => position));
    floodBands.forEach(({ polygons }) =>
      polygons.forEach(([exterior]) =>
        exterior.forEach((point) => bounds.extend(point)),
      ),
    );
    closures.forEach(({ path }) =>
      path.forEach((point) => bounds.extend(point)),
    );
    return bounds;
  }, [resultBounds, locatedNodes, floodBands, closures]);
  const routes =
    data?.features.flatMap(({ geometry, properties }) => {
      if (geometry.type !== "LineString" || !("tripId" in properties))
        return [];
      return [
        {
          id: properties.tripId,
          color: modeColors?.get(properties.mode),
          positions: geometry.coordinates.map(
            ([longitude, latitude]): LatLngTuple => [latitude, longitude],
          ),
        },
      ];
    }) ?? [];
  const active = routes.find(({ id }) => id === selected);
  const nodeKinds = new Map(nodes?.map(({ nodeNo, kind }) => [nodeNo, kind]));

  return (
    <section
      aria-label={data ? "Delivery routes" : "Planning map"}
      className="absolute inset-0"
    >
      <MapContainer
        center={[18.7883, 98.9853]}
        zoom={13}
        className="isolate h-full w-full bg-muted"
      >
        <Basemap />
        {onPlacePoint ? (
          <PlacePoint onPlace={onPlacePoint} />
        ) : (
          <FitMap bounds={bounds} />
        )}
        {showBoundary &&
          floodBands.map(({ minDepthM, color, polygons }) => (
            <Polygon
              key={minDepthM}
              positions={polygons}
              pathOptions={{
                stroke: false,
                fillColor: color,
                fillOpacity: 0.46,
                interactive: false,
              }}
            />
          ))}
        {!data &&
          locatedNodes.map(({ id, nodeNo, position, name, kind }) => (
            <NodeMarker
              key={id}
              position={position}
              name={name}
              kind={kind}
              waterLevel={waterLevels?.get(nodeNo)}
              onMove={onMovePoint && ((latitude, longitude) => onMovePoint(id, latitude, longitude))}
              onEdit={onEditPoint && (() => onEditPoint(id))}
            />
          ))}
        {routes.map(({ id, positions, color }) => (
          <Polyline
            key={id}
            positions={positions}
            pathOptions={{
              color,
              weight: 4,
              opacity: selected === undefined ? 0.9 : 0.24,
              interactive: false,
            }}
          />
        ))}
        {active && (
          <Polyline
            positions={active.positions}
            pathOptions={{
              color: active.color,
              weight: 7,
              opacity: 1,
              interactive: false,
            }}
          />
        )}
        {showClosures &&
          closures.map(({ id, path, kind, from, to, approximate }) => (
            <Polyline
              key={id}
              positions={path}
              pathOptions={{
                color: closedLinkStyle[kind].color,
                dashArray: approximate ? "4 8" : "10 6",
                weight: 5,
              }}
            >
              <Tooltip sticky>
                <strong>{closedLinkStyle[kind].label}</strong>
                {from && to && (
                  <div>
                    {from} → {to}
                  </div>
                )}
                {approximate && <div>Approximate link (straight line)</div>}
              </Tooltip>
            </Polyline>
          ))}
        {data?.features.map(({ geometry, properties }) => {
          if (geometry.type !== "Point" || !("nodeNo" in properties))
            return null;
          const [longitude, latitude] = geometry.coordinates;
          const kind =
            nodeKinds.get(properties.nodeNo) ??
            (properties.deliveredUnits > 0 ? "COMMUNITY" : "MARKER");
          return (
            <NodeMarker
              key={properties.nodeNo}
              position={[latitude, longitude]}
              kind={kind}
              name={properties.name}
              waterLevel={waterLevels?.get(properties.nodeNo)}
              kits={
                kind === "COMMUNITY" ? properties.deliveredUnits : undefined
              }
            />
          );
        })}
      </MapContainer>
    </section>
  );
}
