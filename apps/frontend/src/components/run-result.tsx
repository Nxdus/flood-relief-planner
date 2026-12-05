"use client";

import { MapIcon } from "lucide-react";
import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { MapWorkspace } from "@/components/map-workspace";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import { CardContent } from "@/components/ui/card";
import { Spinner } from "@/components/ui/spinner";
import {
  plannerErrorMessage,
  plannerRequest,
  type MapNode,
  type RunDetail,
  type RunGeoJson,
  type Scenario,
} from "@/lib/planner-api";
import { isPending, statusBadges } from "@/lib/run-status";
import {
  modeColor,
  modeName,
  nodeLabel,
  nodeNames,
  tripDestinations,
  tripLabels,
} from "@/lib/trip-summary";
import { cn } from "@/lib/utils";

const minutes = new Intl.NumberFormat("en", { maximumFractionDigits: 2 });

export function RunResult({ id }: { id: string }) {
  const [run, setRun] = useState<RunDetail>();
  const [scenarioName, setScenarioName] = useState<string>();
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const [geometry, setGeometry] = useState<RunGeoJson>();
  const [nodes, setNodes] = useState<MapNode[]>();
  const [mapError, setMapError] = useState("");
  const [mapAttempt, setMapAttempt] = useState(0);
  const [selected, setSelected] = useState<number>();
  const [hovered, setHovered] = useState<number>();

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    let timer: ReturnType<typeof setTimeout>;
    let loadedScenario = false;

    async function poll() {
      try {
        const result = await plannerRequest<RunDetail>(
          `/runs/${encodeURIComponent(id)}`,
          { signal },
        );
        if (signal.aborted) return;
        setRun(result);
        if (!loadedScenario) {
          loadedScenario = true;
          plannerRequest<Scenario[]>("/scenarios", { signal })
            .then((scenarios) => {
              if (!signal.aborted)
                setScenarioName(
                  scenarios.find(({ id }) => id === result.scenarioId)?.name ??
                    `Scenario #${result.scenarioId}`,
                );
            })
            .catch(() => {
              if (!signal.aborted)
                setScenarioName(`Scenario #${result.scenarioId}`);
            });
        }
        if (isPending(result.status)) timer = setTimeout(poll, 2000);
      } catch (error) {
        if (!signal.aborted) setError(plannerErrorMessage(error));
      }
    }

    void poll();
    return () => {
      controller.abort();
      clearTimeout(timer);
    };
  }, [id, attempt]);

  const status = run?.status;
  const succeeded = status === "OPTIMAL" || status === "FEASIBLE";
  const finishedId = succeeded ? run?.id : undefined;
  const scenarioId = run?.scenarioId;

  useEffect(() => {
    if (scenarioId === undefined) return;
    const controller = new AbortController();
    const { signal } = controller;
    plannerRequest<MapNode[]>(`/scenarios/${scenarioId}/nodes`, { signal })
      .then((data) => {
        if (!signal.aborted) setNodes(data);
      })
      .catch(() => {});
    return () => controller.abort();
  }, [scenarioId]);

  useEffect(() => {
    if (finishedId === undefined) return;
    const controller = new AbortController();
    const { signal } = controller;
    plannerRequest<RunGeoJson>(`/runs/${finishedId}/geojson`, { signal })
      .then((data) => {
        if (!signal.aborted) setGeometry(data);
      })
      .catch((error) => {
        if (!signal.aborted) setMapError(plannerErrorMessage(error));
      });
    return () => controller.abort();
  }, [finishedId, mapAttempt]);

  const modeColors = useMemo(
    () =>
      new Map(
        [...new Set(run?.trips.map(({ mode }) => mode))]
          .sort()
          .map((mode, index) => [mode, modeColor(mode, index)]),
      ),
    [run?.trips],
  );
  const names = useMemo(() => nodeNames(geometry, nodes), [geometry, nodes]);

  const badge = status && statusBadges[status];
  const failed = status === "INFEASIBLE" || status === "FAILED";

  return (
    <MapWorkspace
      title={scenarioName ?? "Run result"}
      description={run ? `Run #${id} · α ${run.alpha}` : `Run #${id}`}
      peekSummary={
        succeeded && run
          ? `${run.trips.reduce((sum, trip) => sum + trip.loadUnits, 0)} kits · ${run.trips.length} ${run.trips.length === 1 ? "trip" : "trips"}${run.objectiveMin === null ? "" : ` · ${minutes.format(run.objectiveMin)} min`}`
          : undefined
      }
      status={
        badge && (
          <Badge role="status" variant={badge.variant}>
            {isPending(status) && <Spinner data-icon="inline-start" />}
            {badge.label}
          </Badge>
        )
      }
      back={{ label: "Back to run settings", href: "/" }}
      footer={
        (failed || error) && (
          <Link href="/" className={buttonVariants({ className: "w-full" })}>
            Back to run settings
          </Link>
        )
      }
      scenarioId={run?.scenarioId}
      geometry={geometry}
      nodes={nodes}
      modeColors={modeColors}
      trips={run?.trips}
      selected={selected}
      hovered={hovered}
      onHoverRoute={setHovered}
      onSelectRoute={(trip) =>
        setSelected((current) => (current === trip ? undefined : trip))
      }
    >
      <CardContent className="flex flex-col gap-4">
        {error ? (
          <div className="flex flex-col gap-3">
            <Alert variant="destructive">
              <AlertTitle>Could not load run</AlertTitle>
              <AlertDescription>{error}</AlertDescription>
            </Alert>
            <Button
              variant="outline"
              className="self-start"
              onClick={() => {
                setError("");
                setAttempt(attempt + 1);
              }}
            >
              Try again
            </Button>
          </div>
        ) : !run || isPending(run.status) ? (
          <div
            role="status"
            className="flex flex-col items-center gap-3 py-6 text-center"
          >
            <Spinner className="size-6" />
            <div className="flex flex-col gap-1">
              <p className="font-medium">
                {status === "QUEUED"
                  ? "Waiting for the solver…"
                  : status === "RUNNING"
                    ? "Calculating delivery routes…"
                    : "Loading run…"}
              </p>
              {run && (
                <p className="text-xs text-muted-foreground">
                  This page updates automatically.
                </p>
              )}
            </div>
          </div>
        ) : succeeded ? (
          <>
            {mapError ? (
              <div className="flex flex-col gap-2">
                <Alert variant="destructive">
                  <AlertDescription>{mapError}</AlertDescription>
                </Alert>
                <Button
                  variant="outline"
                  className="self-start"
                  onClick={() => {
                    setMapError("");
                    setMapAttempt(mapAttempt + 1);
                  }}
                >
                  Retry map
                </Button>
              </div>
            ) : !geometry ? (
              <p
                role="status"
                className="flex items-center gap-2 text-sm text-muted-foreground"
              >
                <Spinner /> Loading routes…
              </p>
            ) : !geometry.features.length ? (
              <Alert>
                <MapIcon />
                <AlertDescription>
                  No coordinates are available for this run.
                </AlertDescription>
              </Alert>
            ) : null}
            <CompletedRun
              run={run}
              geometry={geometry}
              modeColors={modeColors}
              names={names}
              selected={selected}
              hovered={hovered}
              onSelect={setSelected}
              onHover={setHovered}
            />
          </>
        ) : (
          <Alert variant="destructive">
            <AlertTitle>
              {status === "INFEASIBLE" ? "No feasible plan" : "Solver failed"}
            </AlertTitle>
            <AlertDescription>
              {run.message ||
                "Try another scenario or feasibility level in run settings."}
            </AlertDescription>
          </Alert>
        )}
      </CardContent>
    </MapWorkspace>
  );
}

function CompletedRun({
  run,
  geometry,
  modeColors,
  names,
  selected,
  hovered,
  onSelect,
  onHover,
}: {
  run: RunDetail;
  geometry?: RunGeoJson;
  modeColors: ReadonlyMap<string, string>;
  names: ReadonlyMap<number, string>;
  selected?: number;
  hovered?: number;
  onSelect: (trip?: number) => void;
  onHover: (trip?: number) => void;
}) {
  const labels = useMemo(() => tripLabels(run.trips), [run.trips]);
  const origins = new Set(run.trips.map(({ originNodeNo }) => originNodeNo));
  const groups = [...modeColors.keys()].map((mode) => ({
    mode,
    trips: run.trips.filter((trip) => trip.mode === mode),
  }));
  const mappedTrips = new Set(
    geometry?.features.flatMap(({ properties }) =>
      "tripId" in properties ? [properties.tripId] : [],
    ),
  );
  const metrics = [
    [
      "Kits delivered",
      run.trips.reduce((sum, trip) => sum + trip.loadUnits, 0),
    ],
    ["Trips planned", run.trips.length],
    [
      "Total travel time",
      run.objectiveMin === null
        ? "—"
        : `${minutes.format(run.objectiveMin)} min`,
    ],
  ] as const;

  return (
    <>
      <dl className="grid grid-cols-3 divide-x rounded-lg border">
        {metrics.map(([label, value]) => (
          <div key={label} className="flex flex-col gap-1 px-3 py-2">
            <dt className="text-xs text-muted-foreground">{label}</dt>
            <dd className="text-lg font-semibold tracking-tight tabular-nums">
              {value}
            </dd>
          </div>
        ))}
      </dl>
      <section aria-labelledby="trips-heading" className="flex flex-col gap-3">
        <div className="flex min-h-7 items-center justify-between gap-2">
          <h2 id="trips-heading" className="text-sm font-medium">
            Trips
          </h2>
          {selected !== undefined && (
            <Button
              variant="ghost"
              size="sm"
              onClick={() => onSelect(undefined)}
            >
              Show all trips
            </Button>
          )}
        </div>
        {mappedTrips.size > 0 && (
          <p className="-mt-1 text-xs text-muted-foreground">
            {origins.size === 1 &&
              `All trips start from ${nodeLabel([...origins][0], names)}. `}
            Arrows show travel direction. Select a trip to zoom to it and
            number its stops.
          </p>
        )}
        {run.trips.length ? (
          groups.map(({ mode, trips }) => (
            <div key={mode} className="flex flex-col gap-1.5">
              <div className="flex items-center gap-2 text-xs">
                <span
                  aria-hidden="true"
                  className="h-1.5 w-5 shrink-0 rounded-full"
                  style={{ backgroundColor: modeColors.get(mode) }}
                />
                <h3 className="font-medium">{modeName(mode)}</h3>
                <span className="text-muted-foreground tabular-nums">
                  {trips.length} {trips.length === 1 ? "trip" : "trips"} ·{" "}
                  {trips.reduce((sum, trip) => sum + trip.loadUnits, 0)} kits ·{" "}
                  {minutes.format(
                    trips.reduce((sum, trip) => sum + trip.durationMin, 0),
                  )}{" "}
                  min
                </span>
              </div>
              <ul className="divide-y rounded-lg border">
                {trips.map((trip) => {
                  const mapped = mappedTrips.has(trip.id);
                  const active = selected === trip.id;
                  return (
                    <li key={trip.id}>
                      <button
                        type="button"
                        disabled={!mapped}
                        aria-pressed={active}
                        onClick={() => onSelect(active ? undefined : trip.id)}
                        onPointerEnter={() => mapped && onHover(trip.id)}
                        onPointerLeave={() => onHover(undefined)}
                        onFocus={() => mapped && onHover(trip.id)}
                        onBlur={() => onHover(undefined)}
                        className={cn(
                          "flex w-full items-center gap-3 px-3 py-2 text-left outline-none first:rounded-t-lg last:rounded-b-lg hover:bg-muted focus-visible:bg-muted focus-visible:ring-2 focus-visible:ring-ring/50 disabled:cursor-default disabled:hover:bg-transparent",
                          (active || hovered === trip.id) && "bg-muted",
                        )}
                      >
                        <span
                          className="grid h-6 min-w-9 shrink-0 place-items-center rounded-md px-1.5 text-xs font-semibold text-white"
                          style={{ backgroundColor: modeColors.get(trip.mode) }}
                        >
                          <span className="sr-only">Trip </span>
                          {labels.get(trip.id)}
                        </span>
                        <span className="flex min-w-0 flex-1 flex-col">
                          <span className="truncate text-sm font-medium">
                            {tripDestinations(trip, names)}
                          </span>
                          <span className="truncate text-xs text-muted-foreground">
                            {trip.stops.length}{" "}
                            {trip.stops.length === 1 ? "stop" : "stops"}
                            {origins.size > 1 &&
                              ` · from ${nodeLabel(trip.originNodeNo, names)}`}
                            {!mapped && " · not on map"}
                          </span>
                        </span>
                        <span className="flex shrink-0 flex-col items-end text-xs tabular-nums">
                          <span className="font-medium">
                            {trip.loadUnits}{" "}
                            {trip.loadUnits === 1 ? "kit" : "kits"}
                          </span>
                          <span className="text-muted-foreground">
                            {minutes.format(trip.durationMin)} min
                          </span>
                        </span>
                      </button>
                      {active && (
                        <ol
                          aria-label={`Stops of trip ${labels.get(trip.id)}`}
                          className="flex flex-col gap-1.5 bg-muted/50 px-3 py-2 pl-7 text-xs"
                        >
                          <li className="flex items-center gap-2">
                            <span className="w-12 shrink-0 text-muted-foreground">
                              Start
                            </span>
                            {nodeLabel(trip.originNodeNo, names)}
                          </li>
                          {trip.stops.map((stop) => (
                            <li key={stop.seq} className="flex items-center gap-2">
                              <span
                                aria-hidden="true"
                                className="grid size-5 w-12 shrink-0 place-items-center"
                              >
                                <span
                                  className="grid size-5 place-items-center rounded-full text-[11px] font-semibold text-white"
                                  style={{ backgroundColor: modeColors.get(trip.mode) }}
                                >
                                  {stop.seq}
                                </span>
                              </span>
                              <span className="min-w-0 flex-1 truncate">
                                <span className="sr-only">Stop {stop.seq}: </span>
                                {stop.name || nodeLabel(stop.nodeNo, names)}
                              </span>
                              <span className="shrink-0 tabular-nums text-muted-foreground">
                                {stop.deliveredUnits}{" "}
                                {stop.deliveredUnits === 1 ? "kit" : "kits"}
                              </span>
                            </li>
                          ))}
                          <li className="flex items-center gap-2">
                            <span className="w-12 shrink-0 text-muted-foreground">
                              Return
                            </span>
                            {nodeLabel(trip.originNodeNo, names)}
                          </li>
                        </ol>
                      )}
                    </li>
                  );
                })}
              </ul>
            </div>
          ))
        ) : (
          <p className="rounded-lg border px-3 py-4 text-center text-sm text-muted-foreground">
            No trips were needed.
          </p>
        )}
      </section>
    </>
  );
}
