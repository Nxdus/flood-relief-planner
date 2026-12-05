"use client";

import { ArrowLeftIcon, ChevronDownIcon, LayersIcon } from "lucide-react";
import dynamic from "next/dynamic";
import Link from "next/link";
import {
  type PointerEvent,
  type ReactNode,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  useSyncExternalStore,
} from "react";
import { Button, buttonVariants } from "@/components/ui/button";
import { Card, CardFooter, CardHeader } from "@/components/ui/card";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import {
  plannerRequest,
  type FloodExtent,
  type MapNode,
  type RunGeoJson,
  type Trip,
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

const desktopQuery = "(min-width: 48rem)";

function subscribeDesktop(onChange: () => void) {
  const query = window.matchMedia(desktopQuery);
  query.addEventListener("change", onChange);
  return () => query.removeEventListener("change", onChange);
}

function useDesktop() {
  return useSyncExternalStore(
    subscribeDesktop,
    () => window.matchMedia(desktopQuery).matches,
    () => false,
  );
}

type Snap = "peek" | "half" | "full";

// Mobile sheet heights as a share of the viewport; peek is just the header.
const halfSheet = 0.46;
const fullSheet = 0.88;

export type WorkspaceBack =
  | { label: string; href: string }
  | { label: string; onClick: () => void };

export function MapWorkspace({
  title,
  description,
  status,
  back,
  footer,
  scenarioId,
  nodes,
  geometry,
  modeColors,
  trips,
  selected,
  hovered,
  onHoverRoute,
  onSelectRoute,
  collapsedAction,
  collapsedFeedback,
  peekSummary,
  onPlacePoint,
  onMovePoint,
  onEditPoint,
  children,
}: {
  title: string;
  description?: ReactNode;
  status?: ReactNode;
  back?: WorkspaceBack;
  footer?: ReactNode;
  scenarioId?: number;
  nodes?: MapNode[];
  geometry?: RunGeoJson;
  modeColors?: ReadonlyMap<string, string>;
  trips?: Trip[];
  selected?: number;
  hovered?: number;
  onHoverRoute?: (trip?: number) => void;
  onSelectRoute?: (trip: number) => void;
  collapsedAction?: ReactNode;
  collapsedFeedback?: ReactNode;
  peekSummary?: ReactNode;
  onPlacePoint?: (latitude: number, longitude: number) => void;
  onMovePoint?: (id: number, latitude: number, longitude: number) => void;
  onEditPoint?: (id: number) => void;
  children: ReactNode;
}) {
  const [snap, setSnap] = useState<Snap>("half");
  const expanded = snap !== "peek";
  const [dragHeight, setDragHeight] = useState<number>();
  const cardRef = useRef<HTMLDivElement>(null);
  const headerRef = useRef<HTMLDivElement>(null);
  const drag = useRef<{ startY: number; startHeight: number; moved: boolean }>(
    undefined,
  );
  const dragged = useRef(false);
  const [layersChoice, setLayersChoice] = useState<boolean>();
  const desktop = useDesktop();
  const layersOpen = layersChoice ?? desktop;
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
  const layersId = useId();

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

  // Picking a trip from the full-height sheet should reveal it on the map.
  const [seenSelected, setSeenSelected] = useState(selected);
  if (selected !== seenSelected) {
    setSeenSelected(selected);
    if (selected !== undefined && snap === "full") setSnap("half");
  }

  function heightLimits() {
    const viewport = window.innerHeight;
    return {
      peek: headerRef.current?.offsetHeight ?? 64,
      half: viewport * halfSheet,
      full: viewport * fullSheet,
    };
  }

  function startDrag(event: PointerEvent<HTMLButtonElement>) {
    const card = cardRef.current;
    if (!card) return;
    drag.current = {
      startY: event.clientY,
      startHeight: card.offsetHeight,
      moved: false,
    };
    event.currentTarget.setPointerCapture(event.pointerId);
  }

  function moveDrag(event: PointerEvent<HTMLButtonElement>) {
    const state = drag.current;
    if (!state) return;
    const delta = state.startY - event.clientY;
    if (Math.abs(delta) > 6) state.moved = true;
    if (!state.moved) return;
    const { peek, full } = heightLimits();
    setDragHeight(Math.min(full, Math.max(peek, state.startHeight + delta)));
  }

  function endDrag() {
    const state = drag.current;
    drag.current = undefined;
    if (!state?.moved) return;
    dragged.current = true;
    const height = dragHeight ?? state.startHeight;
    const limits = heightLimits();
    const nearest = (["peek", "half", "full"] as const).reduce((best, option) =>
      Math.abs(limits[option] - height) < Math.abs(limits[best] - height)
        ? option
        : best,
    );
    setSnap(nearest);
    setDragHeight(undefined);
  }

  function retry(reset: () => void) {
    reset();
    setAttempt((value) => value + 1);
  }

  const backIcon = <ArrowLeftIcon />;
  const backButton =
    back &&
    ("href" in back ? (
      <Link
        href={back.href}
        aria-label={back.label}
        className={buttonVariants({ variant: "ghost", size: "icon-sm" })}
      >
        {backIcon}
      </Link>
    ) : (
      <Button
        variant="ghost"
        size="icon-sm"
        aria-label={back.label}
        onClick={back.onClick}
      >
        {backIcon}
      </Button>
    ));

  return (
    <main className="relative isolate h-dvh w-full overflow-hidden bg-muted">
      <RouteMap
        key={mapKey}
        nodes={nodes}
        data={geometry}
        modeColors={modeColors}
        trips={trips}
        selected={selected}
        hovered={hovered}
        onHoverRoute={onHoverRoute}
        onSelectRoute={onSelectRoute}
        waterLevels={waterLevels ?? undefined}
        floodExtent={floodExtent ?? undefined}
        closures={closures}
        showBoundary={showBoundary}
        showClosures={showClosures}
        onPlacePoint={onPlacePoint}
        onMovePoint={onMovePoint}
        onEditPoint={onEditPoint}
        panelCollapsed={!expanded}
      />

      {scenarioId !== undefined && (
        <div className="absolute top-2.5 left-12 z-10 flex w-[min(18rem,calc(100vw-4rem))] flex-col items-start gap-2 md:top-auto md:bottom-6 md:left-4 md:w-72 md:flex-col-reverse">
          <Button
            variant="outline"
            size="sm"
            className="bg-card shadow-md"
            aria-expanded={layersOpen}
            aria-controls={layersId}
            onClick={() => setLayersChoice(!layersOpen)}
          >
            <LayersIcon data-icon="inline-start" />
            Map layers
          </Button>
          <Card
            id={layersId}
            hidden={!layersOpen}
            size="sm"
            role="region"
            aria-label="Map layers"
            className="w-full gap-3 shadow-lg"
          >
            <section className="flex flex-col gap-2 px-3">
              <h2 className="text-xs font-medium text-muted-foreground">
                Water depth
              </h2>
              {waterLevels ? (
                <ul className="grid grid-cols-2 gap-x-3 gap-y-1.5 text-xs">
                  {[...waterLevelBands, unreportedWaterLevel].map(
                    ({ label, color }) => (
                      <li key={label} className="flex items-center gap-2">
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
                <LayerStatus
                  message="Water levels unavailable."
                  onRetry={() =>
                    retry(() => {
                      setWaterData(undefined);
                      setClosureData(undefined);
                    })
                  }
                />
              ) : (
                <p role="status" className="text-xs text-muted-foreground">
                  Loading water levels…
                </p>
              )}
            </section>
            <Separator />
            <section className="flex flex-col gap-3 px-3">
              <LayerToggle
                id={`${layersId}-boundary`}
                label="Estimated flood extent"
                swatch={
                  <span
                    aria-hidden="true"
                    className="size-3 rounded-sm border bg-blue-100"
                    style={{ borderColor: affectedBoundsColor }}
                  />
                }
                checked={showBoundary && hasFloodExtent}
                disabled={!hasFloodExtent}
                onCheckedChange={setShowBoundary}
                help={
                  hasFloodExtent
                    ? `Depth fades to 0 m within ${floodExtent.supportRadiusM / 1000} km of district readings${floodExtent.touchesModelEdge ? ", clipped at grid edge" : ""}.`
                    : floodExtent?.status === "NO_ANCHORS"
                      ? "Needs a located district with water above 0 m."
                      : floodExtent?.status === "NO_TERRAIN"
                        ? "No terrain tiles here. Flood maps cover Thailand."
                        : floodExtent?.status === "NO_CONNECTED_FLOOD"
                          ? "No flooding connected to a river or canal."
                          : floodExtent === null
                            ? "Flood model unavailable."
                            : "Estimating flood extent…"
                }
              />
              {floodExtent === null && (
                <LayerStatus
                  message=""
                  retryLabel="Retry flood model"
                  onRetry={() => retry(() => setFloodData(undefined))}
                />
              )}
              <LayerToggle
                id={`${layersId}-closures`}
                label="Closed roads and boat links"
                swatch={
                  <span
                    aria-hidden="true"
                    className="w-3 border-t-2 border-dashed"
                    style={{ borderColor: closedLinkStyle.ROAD.color }}
                  />
                }
                checked={showClosures && closures.length > 0}
                disabled={!closures.length}
                onCheckedChange={setShowClosures}
                help={
                  closures.length > 0 ? (
                    <span className="flex flex-wrap gap-x-3 gap-y-1">
                      {[...new Set(closures.map(({ kind }) => kind))].map(
                        (kind) => (
                          <span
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
                          </span>
                        ),
                      )}
                    </span>
                  ) : closedLinks === undefined ? (
                    "Loading closures…"
                  ) : closedLinks?.length === 0 ? (
                    "No closures recorded."
                  ) : (
                    "No closure lines available."
                  )
                }
              />
              {closedLinks === null ? (
                <LayerStatus
                  message="Closed links unavailable."
                  onRetry={() => retry(() => setClosureData(undefined))}
                />
              ) : closedLinks && closedLinks.length > closures.length ? (
                <p className="text-xs text-muted-foreground">
                  Some closed links have no map coordinates.
                </p>
              ) : null}
            </section>
          </Card>
        </div>
      )}

      <Card
        ref={cardRef}
        style={
          dragHeight === undefined
            ? undefined
            : { height: dragHeight, maxHeight: "none" }
        }
        className={cn(
          "absolute inset-x-3 bottom-7 z-10 gap-0 py-0 shadow-lg md:inset-x-auto md:top-4 md:right-4 md:bottom-auto md:max-h-[calc(100dvh-2rem)] md:w-[25rem]",
          snap === "full" ? "max-h-[88dvh]" : "max-h-[46dvh]",
        )}
      >
        <button
          type="button"
          aria-label={`Resize ${title.toLowerCase()} panel`}
          className="flex h-6 w-full shrink-0 touch-none items-center justify-center outline-none focus-visible:bg-muted md:hidden"
          onPointerDown={startDrag}
          onPointerMove={moveDrag}
          onPointerUp={endDrag}
          onPointerCancel={endDrag}
          onClick={() => {
            if (dragged.current) {
              dragged.current = false;
              return;
            }
            // A tap without dragging steps through the three heights.
            setSnap((value) =>
              value === "half" ? "full" : value === "full" ? "peek" : "half",
            );
          }}
        >
          <span aria-hidden="true" className="h-1 w-9 rounded-full bg-muted-foreground/40" />
        </button>
        <CardHeader
          ref={headerRef}
          className={cn(
            "flex shrink-0 items-center gap-2 px-4 pt-1 pb-3 md:pt-3",
            expanded && "border-b",
            back && "pl-2",
          )}
        >
          {backButton}
          <div className="flex min-w-0 flex-1 flex-col">
            <h1 className="truncate text-base leading-snug font-semibold">
              {title}
            </h1>
            {description && (
              <p className="truncate text-xs text-muted-foreground">
                {description}
              </p>
            )}
          </div>
          {status}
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
            onClick={() => setSnap(expanded ? "peek" : "half")}
          >
            <ChevronDownIcon
              className={cn(
                "transition-transform",
                expanded ? "md:rotate-180" : "rotate-180 md:rotate-0",
              )}
            />
          </Button>
        </CardHeader>
        {!expanded && peekSummary && (
          <div className="px-4 pb-3 text-xs text-muted-foreground">
            {peekSummary}
          </div>
        )}
        {!expanded && collapsedFeedback}
        <div
          id={panelId}
          hidden={!expanded}
          className="min-h-0 flex-1 overflow-y-auto overscroll-contain py-4"
        >
          {children}
        </div>
        {footer && (
          <CardFooter hidden={!expanded} className="shrink-0 gap-2 px-4 py-3">
            {footer}
          </CardFooter>
        )}
      </Card>
    </main>
  );
}

function LayerToggle({
  id,
  label,
  swatch,
  help,
  checked,
  disabled,
  onCheckedChange,
}: {
  id: string;
  label: string;
  swatch: ReactNode;
  help: ReactNode;
  checked: boolean;
  disabled: boolean;
  onCheckedChange: (checked: boolean) => void;
}) {
  return (
    <div className="flex items-start justify-between gap-3">
      <div className="flex min-w-0 flex-col gap-0.5">
        <label
          htmlFor={id}
          className="flex items-center gap-2 text-xs font-medium"
        >
          {swatch}
          {label}
        </label>
        <div id={`${id}-help`} className="text-xs text-muted-foreground">
          {help}
        </div>
      </div>
      <Switch
        id={id}
        size="sm"
        checked={checked}
        disabled={disabled}
        onCheckedChange={onCheckedChange}
        aria-describedby={`${id}-help`}
      />
    </div>
  );
}

function LayerStatus({
  message,
  retryLabel = "Retry",
  onRetry,
}: {
  message: string;
  retryLabel?: string;
  onRetry: () => void;
}) {
  return (
    <div className="flex items-center justify-between gap-2">
      {message && (
        <p role="status" className="text-xs text-muted-foreground">
          {message}
        </p>
      )}
      <Button variant="link" size="xs" className="px-0" onClick={onRetry}>
        {retryLabel}
      </Button>
    </div>
  );
}
