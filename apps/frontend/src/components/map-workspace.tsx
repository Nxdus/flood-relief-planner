"use client";

import { ChevronDownIcon, ChevronUpIcon } from "lucide-react";
import dynamic from "next/dynamic";
import {
  type ReactNode,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useState,
} from "react";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import {
  plannerRequest,
  type FloodExtent,
  type MapNode,
  type RunGeoJson,
} from "@/lib/planner-api";
import {
  affectedBoundsColor,
  closedLinkStyle,
  decodeLinkGeometry,
  type ClosedLink,
} from "@/lib/scenario-map";
import { cn } from "@/lib/utils";
import { unreportedWaterLevel, waterLevelBands } from "@/lib/water-level";

const RouteMap = dynamic(() => import("@/components/route-map"), {
  ssr: false,
  loading: () => (
    <Skeleton
      className="absolute inset-0 rounded-none"
      role="status"
      aria-label="Loading map"
    />
  ),
});

export function MapWorkspace({
  title,
  scenarioId,
  nodes,
  geometry,
  modeColors,
  selected,
  collapsedAction,
  collapsedFeedback,
  onPlacePoint,
  onMovePoint,
  onEditPoint,
  children,
}: {
  title: string;
  scenarioId?: number;
  nodes?: MapNode[];
  geometry?: RunGeoJson;
  modeColors?: ReadonlyMap<string, string>;
  selected?: number;
  collapsedAction?: ReactNode;
  collapsedFeedback?: ReactNode;
  onPlacePoint?: (latitude: number, longitude: number) => void;
  onMovePoint?: (id: number, latitude: number, longitude: number) => void;
  onEditPoint?: (id: number) => void;
  children: ReactNode;
}) {
  const [expanded, setExpanded] = useState(true);
  const [showBoundary, setShowBoundary] = useState(true);
  const [showClosures, setShowClosures] = useState(true);
  const [mapKey, setMapKey] = useState(0);
  const [waterData, setWaterData] = useState<{
    scenarioId: number;
    levels: ReadonlyMap<number, number> | null;
  }>();
  const [attempt, setAttempt] = useState(0);
  const [floodData, setFloodData] = useState<{
    scenarioId: number;
    extent: FloodExtent | null;
  }>();
  const [closureData, setClosureData] = useState<{
    scenarioId: number;
    links: ClosedLink[] | null;
  }>();
  const panelId = useId();

  useLayoutEffect(() => {
    // Next.js keeps hidden pages mounted, but React Leaflet removes their map.
    return () => setMapKey((key) => key + 1);
  }, []);

  useEffect(() => {
    if (scenarioId === undefined) return;
    const controller = new AbortController();
    const { signal } = controller;
    plannerRequest<{ nodeNo: number; waterLevelM: number }[]>(
      `/scenarios/${scenarioId}/communities`,
      { signal },
    )
      .then((communities) => {
        if (!signal.aborted) {
          setWaterData({
            scenarioId,
            levels: new Map(
              communities.map(({ nodeNo, waterLevelM }) => [
                nodeNo,
                waterLevelM,
              ]),
            ),
          });
        }
      })
      .catch(() => {
        if (!signal.aborted) setWaterData({ scenarioId, levels: null });
      });
    return () => controller.abort();
  }, [scenarioId, attempt]);

  useEffect(() => {
    if (scenarioId === undefined) return;
    const controller = new AbortController();
    const { signal } = controller;
    plannerRequest<FloodExtent>(`/scenarios/${scenarioId}/flood-extent`, {
      signal,
    })
      .then((extent) => {
        if (!signal.aborted) setFloodData({ scenarioId, extent });
      })
      .catch(() => {
        if (!signal.aborted) setFloodData({ scenarioId, extent: null });
      });
    return () => controller.abort();
  }, [scenarioId, attempt]);

  useEffect(() => {
    if (scenarioId === undefined) return;
    const controller = new AbortController();
    const { signal } = controller;
    Promise.all([
      plannerRequest<
        (Omit<ClosedLink, "kind"> & {
          accessible: boolean;
          modeId: number;
        })[]
      >(`/road-links?scenarioId=${scenarioId}`, { signal }),
      plannerRequest<{ id: number; kind: "ROAD" | "WATER" | "AIR" }[]>(
        "/modes",
        { signal },
      ),
    ])
      .then(([links, modes]) => {
        if (signal.aborted) return;
        const kinds = new Map(modes.map(({ id, kind }) => [id, kind]));
        setClosureData({
          scenarioId,
          links: links.flatMap((link) => {
            const kind = kinds.get(link.modeId);
            return !link.accessible && (kind === "ROAD" || kind === "WATER")
              ? [{ ...link, kind }]
              : [];
          }),
        });
      })
      .catch(() => {
        if (!signal.aborted) setClosureData({ scenarioId, links: null });
      });
    return () => controller.abort();
  }, [scenarioId, attempt]);

  const waterLevels =
    waterData?.scenarioId === scenarioId ? waterData?.levels : undefined;
  const closedLinks =
    closureData?.scenarioId === scenarioId ? closureData?.links : undefined;
  const floodExtent =
    floodData?.scenarioId === scenarioId ? floodData?.extent : undefined;
  const hasFloodExtent = floodExtent?.status === "ESTIMATED";
  const closures = useMemo(() => {
    const nodesById = new Map(nodes?.map((node) => [node.id, node]));
    return (
      closedLinks?.flatMap(({ id, geometry, kind, fromNodeId, toNodeId }) => {
        const from = nodesById.get(fromNodeId);
        const to = nodesById.get(toNodeId);
        const path = geometry ? decodeLinkGeometry(geometry) : [];
        const approximate = path.length === 0;
        if (
          approximate &&
          from?.latitude != null &&
          from.longitude != null &&
          to?.latitude != null &&
          to.longitude != null
        ) {
          path.push(
            [from.latitude, from.longitude],
            [to.latitude, to.longitude],
          );
        }
        if (!path.length) return [];
        return [
          { id, kind, approximate, path, from: from?.name, to: to?.name },
        ];
      }) ?? []
    );
  }, [closedLinks, nodes]);

  return (
    <main className="relative isolate h-dvh w-full overflow-hidden bg-muted">
      <RouteMap
        key={mapKey}
        nodes={nodes}
        data={geometry}
        modeColors={modeColors}
        selected={selected}
        waterLevels={waterLevels ?? undefined}
        floodExtent={floodExtent ?? undefined}
        closures={closures}
        showBoundary={showBoundary}
        showClosures={showClosures}
        onPlacePoint={onPlacePoint}
        onMovePoint={onMovePoint}
        onEditPoint={onEditPoint}
      />
      <Card className="absolute inset-x-3 bottom-7 z-10 max-h-[46dvh] gap-0 py-0 shadow-lg md:inset-x-auto md:right-4 md:top-4 md:bottom-auto md:max-h-[calc(100dvh-3rem)] md:w-[25rem]">
        <CardHeader className="flex shrink-0 items-center justify-between gap-3 px-4 py-3">
          <CardTitle>
            <h1>{title}</h1>
          </CardTitle>
          <div className="flex items-center gap-2">
            {!expanded && collapsedAction}
            <Button
              variant="ghost"
              size="icon-sm"
              aria-label={
                expanded
                  ? `Collapse ${title.toLowerCase()}`
                  : `Expand ${title.toLowerCase()}`
              }
              aria-controls={panelId}
              aria-expanded={expanded}
              onClick={() => setExpanded(!expanded)}
            >
              {expanded ? <ChevronDownIcon /> : <ChevronUpIcon />}
            </Button>
          </div>
        </CardHeader>
        {!expanded && collapsedFeedback}
        <div
          id={panelId}
          hidden={!expanded}
          className="min-h-0 overflow-y-auto overscroll-contain"
        >
          {scenarioId !== undefined && (
            <section
              aria-label="Water depth legend"
              className="flex flex-col gap-1.5 px-4 pb-3"
            >
              <h2 className="text-xs font-medium">Water depth</h2>
              {waterLevels ? (
                <ul className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-muted-foreground">
                  {[...waterLevelBands, unreportedWaterLevel].map(
                    ({ label, color }) => (
                      <li key={label} className="flex items-center gap-1.5">
                        <span
                          aria-hidden="true"
                          className={cn("size-2.5 rounded-full", color)}
                        />
                        {label}
                      </li>
                    ),
                  )}
                </ul>
              ) : waterLevels === null ? (
                <div className="flex items-center justify-between gap-2">
                  <p role="status" className="text-xs text-muted-foreground">
                    Water levels unavailable.
                  </p>
                  <Button
                    variant="link"
                    size="sm"
                    onClick={() => {
                      setWaterData(undefined);
                      setClosureData(undefined);
                      setAttempt((value) => value + 1);
                    }}
                  >
                    Retry
                  </Button>
                </div>
              ) : (
                <p role="status" className="text-xs text-muted-foreground">
                  Loading water levels…
                </p>
              )}
              <div
                role="group"
                aria-label="Scenario map layers"
                className="mt-2 flex flex-col gap-2 border-t pt-2"
              >
                <div className="flex items-center justify-between gap-3">
                  <div className="flex flex-col gap-0.5">
                    <label
                      htmlFor={`${panelId}-boundary`}
                      className="flex items-center gap-2 text-xs font-medium"
                    >
                      <span
                        aria-hidden="true"
                        className="size-3 rounded-sm border bg-blue-100"
                        style={{ borderColor: affectedBoundsColor }}
                      />
                      Estimated flood extent
                    </label>
                    <p
                      id={`${panelId}-boundary-help`}
                      className="text-xs text-muted-foreground"
                    >
                      {hasFloodExtent
                        ? `Estimated depth fades to 0 m at ${floodExtent.supportRadiusM / 1000} km from district readings${floodExtent.touchesModelEdge ? " · clipped at grid edge." : "."}`
                        : floodExtent?.status === "NO_ANCHORS"
                          ? "Needs a located district with a water level above 0 m."
                          : floodExtent?.status === "NO_TERRAIN"
                            ? "No terrain tiles cover these districts. Flood maps cover Thailand."
                            : floodExtent?.status === "NO_CONNECTED_FLOOD"
                              ? "No flooding connected to a river or canal at this level."
                              : floodExtent === null
                                ? "Flood model unavailable."
                                : "Estimating flood extent…"}
                    </p>
                  </div>
                  <Switch
                    id={`${panelId}-boundary`}
                    checked={showBoundary && hasFloodExtent}
                    disabled={!hasFloodExtent}
                    onCheckedChange={setShowBoundary}
                    aria-describedby={`${panelId}-boundary-help`}
                  />
                </div>
                {floodExtent === null && (
                  <Button
                    variant="link"
                    size="sm"
                    className="self-start"
                    onClick={() => {
                      setFloodData(undefined);
                      setAttempt((value) => value + 1);
                    }}
                  >
                    Retry flood model
                  </Button>
                )}
                <div className="flex items-center justify-between gap-3">
                  <div className="flex flex-col gap-0.5">
                    <label
                      htmlFor={`${panelId}-closures`}
                      className="text-xs font-medium"
                    >
                      Closed roads and boat links
                    </label>
                    {closures.length > 0 ? (
                      <ul
                        id={`${panelId}-closures-help`}
                        className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-muted-foreground"
                      >
                        {[...new Set(closures.map(({ kind }) => kind))].map(
                          (kind) => (
                            <li
                              key={kind}
                              className="flex items-center gap-1.5"
                            >
                              <span
                                aria-hidden="true"
                                className="w-4 border-t-2 border-dashed"
                                style={{
                                  borderColor: closedLinkStyle[kind].color,
                                }}
                              />
                              {closedLinkStyle[kind].label}
                            </li>
                          ),
                        )}
                      </ul>
                    ) : (
                      <p
                        id={`${panelId}-closures-help`}
                        className="text-xs text-muted-foreground"
                      >
                        {closedLinks?.length === 0
                          ? "No closures recorded."
                          : "No closure lines available."}
                      </p>
                    )}
                  </div>
                  <Switch
                    id={`${panelId}-closures`}
                    checked={showClosures && closures.length > 0}
                    disabled={!closures.length}
                    onCheckedChange={setShowClosures}
                    aria-describedby={`${panelId}-closures-help`}
                  />
                </div>
              </div>
              {closedLinks === null ? (
                <div className="flex items-center justify-between gap-2">
                  <p role="status" className="text-xs text-muted-foreground">
                    Closed links unavailable.
                  </p>
                  <Button
                    variant="link"
                    size="sm"
                    onClick={() => {
                      setClosureData(undefined);
                      setAttempt((value) => value + 1);
                    }}
                  >
                    Retry
                  </Button>
                </div>
              ) : closedLinks && closedLinks.length > closures.length ? (
                <p className="text-xs text-muted-foreground">
                  Some closed links have no map coordinates.
                </p>
              ) : null}
            </section>
          )}
          {children}
        </div>
      </Card>
    </main>
  );
}
