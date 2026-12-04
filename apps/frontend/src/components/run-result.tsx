"use client";

import { ArrowLeftIcon, MapIcon } from "lucide-react";
import Link from "next/link";
import { useEffect, useState } from "react";
import { MapWorkspace } from "@/components/map-workspace";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import { CardContent } from "@/components/ui/card";
import { Spinner } from "@/components/ui/spinner";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import {
  plannerErrorMessage,
  plannerRequest,
  type MapNode,
  type RunDetail,
  type RunGeoJson,
  type Scenario,
} from "@/lib/planner-api";

const minutes = new Intl.NumberFormat("en", { maximumFractionDigits: 2 });
const routeColors = [
  "#185abc",
  "#08765d",
  "#9c3a10",
  "#752cb4",
  "#9e2859",
  "#6b5100",
];

function isPending(status: RunDetail["status"]) {
  return status === "QUEUED" || status === "RUNNING";
}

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
                  scenarios.find(({ id }) => id === result.scenarioId)?.name,
                );
            })
            .catch(() => {});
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

  const modeColors = new Map(
    [...new Set(run?.trips.map(({ mode }) => mode))]
      .sort()
      .map((mode, index) => [mode, routeColors[index % routeColors.length]]),
  );

  return (
    <MapWorkspace
      title="Run result"
      scenarioId={run?.scenarioId}
      geometry={geometry}
      nodes={nodes}
      modeColors={modeColors}
      selected={selected}
    >
      <CardContent className="flex flex-col gap-4 pb-4">
        <Link
          href="/"
          className={buttonVariants({
            variant: "outline",
            size: "sm",
            className: "self-start",
          })}
        >
          <ArrowLeftIcon data-icon="inline-start" /> Back to planner
        </Link>
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="flex min-w-0 flex-col gap-2">
            <h2 className="font-semibold tracking-tight">Run #{id}</h2>
            {run && (
              <p className="text-sm text-muted-foreground">
                {scenarioName || `Scenario #${run.scenarioId}`} · α {run.alpha}
              </p>
            )}
          </div>
          {status && (
            <Badge role="status" variant={succeeded ? "default" : "secondary"}>
              {status}
            </Badge>
          )}
        </div>
        {error ? (
          <div className="flex max-w-xl flex-col gap-3">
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
          <div className="flex items-center gap-3" role="status">
            <Spinner />
            {status === "QUEUED"
              ? "Waiting for the solver…"
              : status === "RUNNING"
                ? "Calculating delivery routes…"
                : "Loading run…"}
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
              selected={selected}
              onSelect={setSelected}
            />
          </>
        ) : (
          <Alert variant="destructive">
            <AlertTitle>
              {status === "INFEASIBLE" ? "No feasible plan" : "Solver failed"}
            </AlertTitle>
            <AlertDescription>
              {run.message || "Return to the planner to try another run."}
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
  selected,
  onSelect,
}: {
  run: RunDetail;
  geometry?: RunGeoJson;
  modeColors: ReadonlyMap<string, string>;
  selected?: number;
  onSelect: (trip?: number) => void;
}) {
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
      <dl className="grid grid-cols-3 gap-2 rounded-lg bg-muted px-3 py-2">
        {metrics.map(([label, value]) => (
          <div key={label} className="flex flex-col gap-1">
            <dt className="text-xs text-muted-foreground">{label}</dt>
            <dd className="text-lg font-semibold tracking-tight tabular-nums">
              {value}
            </dd>
          </div>
        ))}
      </dl>
      {geometry?.features.length ? (
        <div className="flex flex-wrap items-center justify-between gap-2">
          <ul
            aria-label="Transport mode legend"
            className="flex flex-wrap gap-x-4 gap-y-2"
          >
            {[...modeColors].map(([mode, color]) => (
              <li
                key={mode}
                className="inline-flex items-center gap-1.5 text-xs font-medium"
              >
                <span
                  aria-hidden="true"
                  className="h-1 w-4 rounded-full"
                  style={{ backgroundColor: color }}
                />
                {mode}
              </li>
            ))}
          </ul>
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
      ) : null}
      <section aria-label="Trips">
        <h3 className="mb-1 font-medium">Trips</h3>
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Trip</TableHead>
              <TableHead>Mode</TableHead>
              <TableHead>Origin</TableHead>
              <TableHead className="text-right">Kits</TableHead>
              <TableHead className="text-right">Time (min)</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {run.trips.map((trip) => {
              const mapped = mappedTrips.has(trip.id);
              const active = selected === trip.id;
              const select = () => onSelect(active ? undefined : trip.id);
              return (
                <TableRow
                  key={trip.id}
                  data-state={active ? "selected" : undefined}
                  className={mapped ? "cursor-pointer" : undefined}
                  onClick={mapped ? select : undefined}
                >
                  <TableCell>
                    <Button
                      variant="ghost"
                      size="sm"
                      disabled={!mapped}
                      aria-label={`Highlight ${trip.mode.toLowerCase()} trip ${trip.tripNo}`}
                      aria-pressed={active}
                      onClick={(event) => {
                        event.stopPropagation();
                        select();
                      }}
                    >
                      #{trip.tripNo}
                    </Button>
                  </TableCell>
                  <TableCell>{trip.mode}</TableCell>
                  <TableCell>#{trip.originNodeNo}</TableCell>
                  <TableCell className="text-right tabular-nums">
                    {trip.loadUnits}
                  </TableCell>
                  <TableCell className="text-right tabular-nums">
                    {minutes.format(trip.durationMin)}
                  </TableCell>
                </TableRow>
              );
            })}
            {!run.trips.length && (
              <TableRow>
                <TableCell colSpan={5}>No trips were needed.</TableCell>
              </TableRow>
            )}
          </TableBody>
        </Table>
      </section>
    </>
  );
}
