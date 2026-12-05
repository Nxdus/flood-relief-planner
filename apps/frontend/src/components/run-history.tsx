"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  Item,
  ItemActions,
  ItemContent,
  ItemGroup,
  ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import { plannerRequest, type RunSummary } from "@/lib/planner-api";
import { isPending, statusBadges } from "@/lib/run-status";

const SHOWN = 3;
const minutes = new Intl.NumberFormat("en", { maximumFractionDigits: 1 });

/** "now", "12m", "3h", "4 Dec": short enough for one line. */
function timeAgo(createdAt: string, now: number) {
  const minutesAgo = Math.floor((now - new Date(createdAt).getTime()) / 60000);
  if (minutesAgo < 1) return "now";
  if (minutesAgo < 60) return `${minutesAgo}m`;
  if (minutesAgo < 24 * 60) return `${Math.floor(minutesAgo / 60)}h`;
  return new Date(createdAt).toLocaleDateString("en", { day: "numeric", month: "short" });
}

/** Runs of one scenario, newest first. Polls while any run is queued or running. Key it by scenario. */
export function RunHistory({ scenarioId }: { scenarioId: number }) {
  const [state, setState] = useState<{ scenarioId: number; runs: RunSummary[]; now: number }>();
  const [failed, setFailed] = useState<number>();
  const [expanded, setExpanded] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    let timer: ReturnType<typeof setTimeout>;

    async function load() {
      try {
        const runs = await plannerRequest<RunSummary[]>(`/runs?scenarioId=${scenarioId}`, { signal });
        if (signal.aborted) return;
        setState({ scenarioId, runs, now: Date.now() });
        setFailed(undefined);
        timer = setTimeout(load, runs.some((run) => isPending(run.status)) ? 3000 : 30000);
      } catch {
        if (!signal.aborted) setFailed(scenarioId);
      }
    }

    void load();
    return () => {
      controller.abort();
      clearTimeout(timer);
    };
  }, [scenarioId]);

  const runs = state?.scenarioId === scenarioId ? state.runs : undefined;
  const shown = expanded ? runs : runs?.slice(0, SHOWN);

  return (
    <section aria-labelledby="run-history" className="flex flex-col gap-2">
      <h3 id="run-history" className="text-sm font-medium">
        Recent runs
      </h3>
      {failed === scenarioId ? (
        <p className="text-sm text-muted-foreground">Could not load past runs.</p>
      ) : !runs || !shown || !state ? (
        <div role="status" aria-label="Loading runs" className="flex flex-col gap-2">
          <Skeleton className="h-12 w-full" />
          <Skeleton className="h-12 w-full" />
        </div>
      ) : !runs.length ? (
        <p className="text-sm text-muted-foreground">No runs for this scenario yet.</p>
      ) : (
        <>
          <ItemGroup className="gap-0">
            {shown.map((run) => {
              const badge = statusBadges[run.status];
              return (
                <Item key={run.id} size="xs" className="-mx-2.5 w-auto" render={<Link href={`/runs/${run.id}`} />}>
                  <ItemContent className="min-w-0">
                    <ItemTitle>
                      #{run.id}
                      <span className="text-xs font-normal text-muted-foreground">
                        α {run.alpha}
                        {run.objectiveMin !== null && ` · ${minutes.format(run.objectiveMin)} min`}
                      </span>
                    </ItemTitle>
                  </ItemContent>
                  <ItemActions>
                    <span className="text-xs text-muted-foreground tabular-nums">
                      {timeAgo(run.createdAt, state.now)}
                    </span>
                    <Badge variant={badge.variant}>
                      {isPending(run.status) && <Spinner data-icon="inline-start" />}
                      {badge.label}
                    </Badge>
                  </ItemActions>
                </Item>
              );
            })}
          </ItemGroup>
          {runs.length > SHOWN && (
            <Button
              type="button"
              variant="ghost"
              size="sm"
              className="-ml-2.5 self-start"
              onClick={() => setExpanded((value) => !value)}
            >
              {expanded ? "Show fewer" : `Show all ${runs.length}`}
            </Button>
          )}
        </>
      )}
    </section>
  );
}
