"use client";

import { maplibreGL } from "@maplibre/maplibre-gl-leaflet";
import {
  divIcon,
  geoJSON,
  latLngBounds,
  layerGroup,
  Map as LeafletMap,
  Marker as LeafletMarker,
  type LatLngBounds,
  type LatLngTuple,
} from "leaflet";
import { MapPinIcon } from "lucide-react";
import { Fragment, useEffect, useMemo, useRef, useState } from "react";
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
import {
  closedLinkStyle,
  pointStyles,
  type ClosedLinkPath,
} from "@/lib/scenario-map";
import { cn } from "@/lib/utils";
import { waterLevelBands, waterLevelColor } from "@/lib/water-level";
import type { FloodExtent, MapNode, RunGeoJson, Trip } from "@/lib/planner-api";
import { nodeNames, tripLabels, tripSequence } from "@/lib/trip-summary";
import "leaflet/dist/leaflet.css";
import "maplibre-gl/dist/maplibre-gl.css";

const markerStyles = {
  ...pointStyles,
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

type RouteLine = {
  id: number;
  color?: string;
  positions: LatLngTuple[];
};

const arrowSpacingPx = 96;
const arrowSizePx = 22;

/** Points along a route, evenly spaced on screen, each with the heading of its segment. */
function arrowsAlong(map: LeafletMap, positions: LatLngTuple[], zoom: number) {
  const points = positions.map((position) => map.project(position, zoom));
  const arrows: { position: LatLngTuple; angle: number }[] = [];
  let next = arrowSpacingPx / 2;
  let total = 0;
  for (let i = 1; i < points.length; i++) {
    const from = points[i - 1];
    const to = points[i];
    const length = from.distanceTo(to);
    if (length === 0) continue;
    total += length;
    const angle = (Math.atan2(to.y - from.y, to.x - from.x) * 180) / Math.PI;
    for (; next <= total; next += arrowSpacingPx) {
      const t = (length - (total - next)) / length;
      const point = from.add(to.subtract(from).multiplyBy(t));
      const { lat, lng } = map.unproject(point, zoom);
      arrows.push({ position: [lat, lng], angle });
    }
  }
  if (!arrows.length && total >= 28) {
    // Short route: one arrow at the middle of the line.
    let remaining = total / 2;
    for (let i = 1; i < points.length; i++) {
      const length = points[i - 1].distanceTo(points[i]);
      if (remaining <= length && length > 0) {
        const t = remaining / length;
        const point = points[i - 1].add(points[i].subtract(points[i - 1]).multiplyBy(t));
        const { lat, lng } = map.unproject(point, zoom);
        arrows.push({
          position: [lat, lng],
          angle:
            (Math.atan2(points[i].y - points[i - 1].y, points[i].x - points[i - 1].x) * 180) /
            Math.PI,
        });
        break;
      }
      remaining -= length;
    }
  }
  return arrows;
}

/** Direction chevrons along every route, so the travel direction reads at a glance. */
function RouteArrows({
  routes,
  selected,
}: {
  routes: RouteLine[];
  selected?: number;
}) {
  const map = useMap();
  const [zoom, setZoom] = useState(() => map.getZoom());
  useMapEvents({ zoomend: () => setZoom(map.getZoom()) });
  const arrows = useMemo(
    () =>
      routes.flatMap(({ id, color, positions }) =>
        arrowsAlong(map, positions, zoom).map((arrow) => ({ ...arrow, id, color })),
      ),
    [map, routes, zoom],
  );

  useEffect(() => {
    const group = layerGroup();
    for (const { position, angle, id, color } of arrows) {
      const dimmed = selected !== undefined && selected !== id;
      const element = document.createElement("span");
      element.style.cssText = `display:block;width:${arrowSizePx}px;height:${arrowSizePx}px;transform:rotate(${angle}deg);opacity:${dimmed ? 0.3 : 1};filter:drop-shadow(0 1px 1px rgb(0 0 0 / .35))`;
      element.innerHTML = `<svg viewBox="0 0 16 16" width="${arrowSizePx}" height="${arrowSizePx}" aria-hidden="true"><path d="M3 2.5 13 8 3 13.5 5.8 8Z" fill="${color ?? "#475569"}" stroke="#fff" stroke-width="1.6" stroke-linejoin="round"/></svg>`;
      new LeafletMarker(position, {
        icon: divIcon({ html: element, className: "pointer-events-none", iconSize: [arrowSizePx, arrowSizePx], iconAnchor: [arrowSizePx / 2, arrowSizePx / 2] }),
        interactive: false,
        keyboard: false,
        zIndexOffset: -500,
      }).addTo(group);
    }
    group.addTo(map);
    return () => {
      group.remove();
    };
  }, [map, arrows, selected]);

  return null;
}

/** Point a given fraction of the way along a route, measured on screen. */
function pointAtFraction(
  map: LeafletMap,
  positions: LatLngTuple[],
  zoom: number,
  fraction: number,
): LatLngTuple | undefined {
  const points = positions.map((position) => map.project(position, zoom));
  const lengths = points.slice(1).map((point, i) => points[i].distanceTo(point));
  let remaining = lengths.reduce((sum, length) => sum + length, 0) * fraction;
  for (let i = 0; i < lengths.length; i++) {
    if (remaining <= lengths[i] && lengths[i] > 0) {
      const t = remaining / lengths[i];
      const point = points[i].add(points[i + 1].subtract(points[i]).multiplyBy(t));
      const { lat, lng } = map.unproject(point, zoom);
      return [lat, lng];
    }
    remaining -= lengths[i];
  }
  return undefined;
}

/** A short code (B7, T1…) on each route; only the selected trip's code once one is selected. */
function RouteLabels({
  routes,
  labels,
  selected,
}: {
  routes: RouteLine[];
  labels: ReadonlyMap<number, string>;
  selected?: number;
}) {
  const map = useMap();
  const [zoom, setZoom] = useState(() => map.getZoom());
  useMapEvents({ zoomend: () => setZoom(map.getZoom()) });

  useEffect(() => {
    const group = layerGroup();
    routes.forEach(({ id, color, positions }, index) => {
      const label = labels.get(id);
      if (!label || (selected !== undefined && selected !== id)) return;
      // Spread labels along their lines so overlapping routes do not stack their tags.
      const fraction = selected === id ? 0.3 : 0.2 + 0.6 * ((index * 0.618) % 1);
      const position = pointAtFraction(map, positions, zoom, fraction);
      if (!position) return;
      const element = document.createElement("span");
      element.textContent = label;
      element.style.cssText = `display:grid;place-items:center;height:20px;min-width:30px;padding:0 6px;border-radius:10px;border:2px solid #fff;background:${color ?? "#475569"};color:#fff;font:600 12px/1 Inter,system-ui,sans-serif;box-shadow:0 1px 3px rgb(0 0 0 / .4)`;
      new LeafletMarker(position, {
        icon: divIcon({ html: element, className: "pointer-events-none", iconSize: [34, 20], iconAnchor: [17, 10] }),
        interactive: false,
        keyboard: false,
        zIndexOffset: 300,
      }).addTo(group);
    });
    group.addTo(map);
    return () => {
      group.remove();
    };
  }, [map, routes, labels, selected, zoom]);

  return null;
}

function StopBadges({
  trip,
  positions,
  color,
}: {
  trip: Trip;
  positions: ReadonlyMap<number, LatLngTuple>;
  color?: string;
}) {
  return trip.stops.map(({ seq, nodeNo, name }) => {
    const position = positions.get(nodeNo);
    if (!position) return null;
    const html = document.createElement("span");
    html.className =
      "grid size-5 place-items-center rounded-full border-2 border-white text-[11px] font-semibold leading-none text-white shadow-md";
    html.style.backgroundColor = color ?? "#475569";
    html.textContent = String(seq);
    return (
      <Marker
        key={`${trip.id}-${seq}`}
        position={position}
        icon={divIcon({ html, className: "", iconSize: [20, 20], iconAnchor: [-3, 23] })}
        title={`Stop ${seq}: ${name}`}
        interactive={false}
        keyboard={false}
        zIndexOffset={2000}
      />
    );
  });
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

function FitMap({
  bounds,
  panelCollapsed,
}: {
  bounds: LatLngBounds;
  panelCollapsed?: boolean;
}) {
  const map = useMap();
  const fitted = useRef(false);

  useEffect(() => {
    if (!bounds.isValid()) return;
    function fit(animate = false) {
      const size = map.getSize();
      const desktop = size.x >= 768;
      map.fitBounds(bounds, {
        maxZoom: 16,
        paddingTopLeft: [40, 32],
        paddingBottomRight: desktop
          ? [440, 40]
          : [32, panelCollapsed ? 120 : Math.round(size.y * 0.46) + 44],
        animate,
      });
    }
    fit(fitted.current);
    fitted.current = true;
    const refit = () => fit();
    map.on("resize", refit);
    return () => {
      map.off("resize", refit);
    };
  }, [bounds, map, panelCollapsed]);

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
  trips,
  selected,
  hovered,
  onHoverRoute,
  onSelectRoute,
  waterLevels,
  floodExtent,
  closures,
  showBoundary,
  showClosures,
  onPlacePoint,
  onMovePoint,
  onEditPoint,
  panelCollapsed,
}: {
  data?: RunGeoJson;
  nodes?: MapNode[];
  modeColors?: ReadonlyMap<string, string>;
  trips?: Trip[];
  selected?: number;
  hovered?: number;
  onHoverRoute?: (trip?: number) => void;
  onSelectRoute?: (trip: number) => void;
  waterLevels?: ReadonlyMap<number, number>;
  floodExtent?: FloodExtent;
  closures: ClosedLinkPath[];
  showBoundary: boolean;
  showClosures: boolean;
  onPlacePoint?: (latitude: number, longitude: number) => void;
  onMovePoint?: (id: number, latitude: number, longitude: number) => void;
  onEditPoint?: (id: number) => void;
  panelCollapsed?: boolean;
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
  const routes = useMemo(
    () =>
      data?.features.flatMap(({ geometry, properties }): RouteLine[] => {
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
      }) ?? [],
    [data, modeColors],
  );
  const stopPositions = useMemo(() => {
    const positions = new Map<number, LatLngTuple>();
    for (const { geometry, properties } of data?.features ?? []) {
      if (geometry.type === "Point" && "nodeNo" in properties) {
        positions.set(properties.nodeNo, [
          geometry.coordinates[1],
          geometry.coordinates[0],
        ]);
      }
    }
    return positions;
  }, [data]);
  const names = useMemo(() => nodeNames(data, nodes), [data, nodes]);
  const labels = useMemo(() => tripLabels(trips ?? []), [trips]);
  const active = routes.find(({ id }) => id === selected);
  const hoveredRoute = routes.find(({ id }) => id === hovered);
  const focusBounds = useMemo(
    () => (active ? latLngBounds(active.positions) : bounds),
    [active, bounds],
  );
  const focusId = hovered ?? selected;
  const focusTrip = trips?.find(({ id }) => id === focusId);
  const focusRoute = routes.find(({ id }) => id === focusId);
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
          <FitMap bounds={focusBounds} panelCollapsed={panelCollapsed} />
        )}
        {showBoundary &&
          floodBands.map(({ minDepthM, color, polygons }) => (
            <Polygon
              key={minDepthM}
              positions={polygons}
              pathOptions={{
                stroke: false,
                fillColor: color,
                fillOpacity: data ? 0.3 : 0.46,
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
          <Fragment key={id}>
            <Polyline
              positions={positions}
              pathOptions={{
                color: "#fff",
                weight: 9,
                opacity: selected === undefined ? 0.9 : 0.2,
                interactive: false,
              }}
            />
            <Polyline
              positions={positions}
              pathOptions={{
                color,
                weight: 5,
                opacity: selected === undefined ? 0.95 : 0.3,
                interactive: false,
              }}
            />
          </Fragment>
        ))}
        {active && (
          <>
            <Polyline
              positions={active.positions}
              pathOptions={{ color: "#fff", weight: 13, opacity: 1, interactive: false }}
            />
            <Polyline
              positions={active.positions}
              pathOptions={{ color: active.color, weight: 8, opacity: 1, interactive: false }}
            />
          </>
        )}
        {(onHoverRoute || onSelectRoute) &&
          routes.map(({ id, positions }) => {
            const trip = trips?.find((item) => item.id === id);
            return (
              // Invisible wide stroke so thin routes are easy to hover and click.
              <Polyline
                key={`hit-${id}`}
                positions={positions}
                pathOptions={{ color: "#000", opacity: 0, weight: 20 }}
                eventHandlers={{
                  mouseover: () => onHoverRoute?.(id),
                  mouseout: () => onHoverRoute?.(undefined),
                  click: () => onSelectRoute?.(id),
                }}
              >
                {trip && (
                  <Tooltip sticky direction="top" offset={[0, -8]}>
                    <div className="flex w-56 flex-col gap-0.5 whitespace-normal">
                      <strong>
                        Trip {trip.tripNo} · {trip.mode}
                      </strong>
                      <div>
                        {trip.loadUnits} {trip.loadUnits === 1 ? "kit" : "kits"}{" "}
                        · {Math.round(trip.durationMin * 100) / 100} min round
                        trip
                      </div>
                      <ol className="mt-1 flex flex-col gap-0.5 border-t pt-1">
                        <li>Start: {tripSequence(trip, names)[0]}</li>
                        {trip.stops.slice(0, 6).map((stop) => (
                          <li key={stop.seq}>
                            {stop.seq}. {stop.name} · {stop.deliveredUnits}{" "}
                            {stop.deliveredUnits === 1 ? "kit" : "kits"}
                          </li>
                        ))}
                        {trip.stops.length > 6 && (
                          <li>+{trip.stops.length - 6} more stops</li>
                        )}
                      </ol>
                    </div>
                  </Tooltip>
                )}
              </Polyline>
            );
          })}
        {routes.length > 0 && <RouteArrows routes={routes} selected={selected} />}
        {routes.length > 0 && (
          <RouteLabels routes={routes} labels={labels} selected={selected} />
        )}
        {focusTrip && (
          <StopBadges
            trip={focusTrip}
            positions={stopPositions}
            color={focusRoute?.color}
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
        {hoveredRoute && (
          <Fragment key={`hover-${hoveredRoute.id}`}>
            <Polyline
              positions={hoveredRoute.positions}
              pathOptions={{ color: "#fff", weight: 13, opacity: 1, interactive: false }}
            />
            <Polyline
              positions={hoveredRoute.positions}
              pathOptions={{
                color: hoveredRoute.color,
                weight: 8,
                opacity: 1,
                interactive: false,
              }}
            />
          </Fragment>
        )}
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
