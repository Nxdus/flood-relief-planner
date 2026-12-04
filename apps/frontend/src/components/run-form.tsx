"use client";

import { DatabaseIcon, PlayIcon, PlusIcon } from "lucide-react";
import { useRouter } from "next/navigation";
import { type FormEvent, useEffect, useId, useState, useTransition } from "react";
import { MapWorkspace } from "@/components/map-workspace";
import { ScenarioCreator } from "@/components/scenario-creator";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { CardContent, CardFooter } from "@/components/ui/card";
import {
  Empty,
  EmptyDescription,
  EmptyHeader,
  EmptyMedia,
  EmptyTitle,
} from "@/components/ui/empty";
import {
  Field,
  FieldDescription,
  FieldGroup,
  FieldLabel,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import {
  PlannerApiError,
  plannerErrorMessage,
  plannerRequest,
  type MapNode,
  type Scenario,
} from "@/lib/planner-api";

async function loadScenarios(signal?: AbortSignal) {
  const scenarios = await plannerRequest<Scenario[]>("/scenarios", { signal });
  if (scenarios.length) return { scenarios, canLoadDemo: false };

  const [nodes, modes, kit] = await Promise.all([
    plannerRequest<unknown[]>("/nodes", { signal }),
    plannerRequest<unknown[]>("/modes", { signal }),
    plannerRequest<unknown>("/relief-kit", { signal }).catch((error) => {
      if (error instanceof PlannerApiError && error.status === 404) return null;
      throw error;
    }),
  ]);
  return {
    scenarios,
    canLoadDemo: !nodes.length && !modes.length && kit === null,
  };
}

export function RunForm() {
  const router = useRouter();
  const [data, setData] = useState<Awaited<ReturnType<typeof loadScenarios>>>();
  const [nodes, setNodes] = useState<MapNode[]>([]);
  const [selectedId, setSelectedId] = useState<number>();
  const [creating, setCreating] = useState(false);
  const [alpha, setAlpha] = useState("0.5");
  const [error, setError] = useState("");
  const [requestPending, setRequestPending] = useState(false);
  const [navigating, startNavigation] = useTransition();
  const pending = requestPending || navigating;
  const formId = useId();
  const alphaValue = Number(alpha);
  const alphaValid =
    alpha.trim() !== "" &&
    Number.isFinite(alphaValue) &&
    alphaValue >= 0 &&
    alphaValue <= 1;

  useEffect(() => {
    const controller = new AbortController();
    loadScenarios(controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) setData(data);
      })
      .catch((error) => {
        if (!controller.signal.aborted) setError(plannerErrorMessage(error));
      });
    return () => controller.abort();
  }, []);

  const scenario =
    data?.scenarios.find((item) => item.id === selectedId) ??
    data?.scenarios[0];
  const scenarioId = scenario?.id;

  useEffect(() => {
    if (scenarioId === undefined) return;
    const controller = new AbortController();
    plannerRequest<MapNode[]>(`/scenarios/${scenarioId}/nodes`, { signal: controller.signal })
      .then((nodes) => {
        if (!controller.signal.aborted) setNodes(nodes);
      })
      .catch(() => {});
    return () => controller.abort();
  }, [scenarioId]);

  async function loadDemo() {
    setRequestPending(true);
    setError("");
    try {
      try {
        await plannerRequest("/sample-data/api-demo", {
          method: "POST",
          body: "{}",
        });
      } catch (error) {
        if (!(error instanceof PlannerApiError && error.status === 409))
          throw error;
      }
      setData(await loadScenarios());
    } catch (error) {
      setError(plannerErrorMessage(error));
    } finally {
      setRequestPending(false);
    }
  }

  async function runMilp(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!scenario || pending || !alphaValid) return;
    setRequestPending(true);
    setError("");
    try {
      const run = await plannerRequest<{ id: number }>("/runs", {
        method: "POST",
        body: JSON.stringify({
          scenarioId: scenario.id,
          alpha: alphaValue,
          solver: "MILP",
        }),
      });
      startNavigation(() => router.push(`/runs/${run.id}`));
    } catch (error) {
      setError(plannerErrorMessage(error));
    } finally {
      setRequestPending(false);
    }
  }

  const feedback = error && (
    <Alert variant="destructive">
      <AlertDescription>{error}</AlertDescription>
    </Alert>
  );
  const runButtonContent = (
    <>
      {pending ? (
        <Spinner data-icon="inline-start" />
      ) : (
        <PlayIcon data-icon="inline-start" />
      )}
      {pending ? "Submitting…" : "Run MILP"}
    </>
  );
  const createScenarioButton = (
    <Button type="button" variant="outline" disabled={pending} onClick={() => setCreating(true)}>
      <PlusIcon data-icon="inline-start" />
      Create Scenario
    </Button>
  );

  if (creating) {
    return <ScenarioCreator initialAlpha={alpha} onCancel={() => setCreating(false)} />;
  }

  return (
    <MapWorkspace
      title="Run settings"
      nodes={nodes}
      scenarioId={scenario?.id}
      collapsedAction={scenario && (
        <Button type="submit" form={formId} disabled={pending || !alphaValid}>
          {runButtonContent}
        </Button>
      )}
      collapsedFeedback={scenario && error && (
        <CardContent className="pb-4">{feedback}</CardContent>
      )}
    >
      {!data ? (
        <CardContent className="flex flex-col gap-3 pb-4">
          {feedback ? (
            <>
              {feedback}
              <Button
                variant="outline"
                className="self-start"
                onClick={() => {
                  setError("");
                  loadScenarios()
                    .then(setData)
                    .catch((error) => setError(plannerErrorMessage(error)));
                }}
              >
                Try again
              </Button>
            </>
          ) : (
            <Skeleton
              role="status"
              aria-label="Loading scenarios"
              className="h-36 w-full"
            />
          )}
        </CardContent>
      ) : !scenario ? (
        <CardContent className="flex flex-col gap-4 pb-4">
          <Empty>
            <EmptyHeader>
              <EmptyMedia variant="icon">
                <DatabaseIcon />
              </EmptyMedia>
              <EmptyTitle>No scenarios yet</EmptyTitle>
              <EmptyDescription>
                {data.canLoadDemo
                  ? "Load sample scenarios, communities, and routes to try the planner."
                  : "Create a scenario to run the solver."}
              </EmptyDescription>
            </EmptyHeader>
            {data.canLoadDemo && (
              <Button onClick={loadDemo} disabled={pending}>
                {pending && <Spinner data-icon="inline-start" />}
                {pending ? "Loading demo data…" : "Load Demo Data"}
              </Button>
            )}
            {createScenarioButton}
          </Empty>
          {feedback}
        </CardContent>
      ) : (
        <form id={formId} onSubmit={runMilp} className="flex flex-col gap-4">
          <CardContent>
            <FieldGroup className="gap-4">
              <Field>
                <FieldLabel htmlFor="scenario">Scenario</FieldLabel>
                <Select
                  value={scenario.id}
                  disabled={pending}
                  onValueChange={(id) => {
                    if (id === null) return;
                    setSelectedId(id);
                    setError("");
                  }}
                >
                  <SelectTrigger id="scenario">
                    <SelectValue>{scenario.name}</SelectValue>
                  </SelectTrigger>
                  <SelectContent alignItemWithTrigger={false}>
                    <SelectGroup>
                      {data.scenarios.map((item) => (
                        <SelectItem key={item.id} value={item.id}>
                          {item.name}
                        </SelectItem>
                      ))}
                    </SelectGroup>
                  </SelectContent>
                </Select>
                {scenario.description && (
                  <FieldDescription>{scenario.description}</FieldDescription>
                )}
              </Field>
              <Field>
                <FieldLabel htmlFor="alpha">Feasibility level (α)</FieldLabel>
                <Input
                  id="alpha"
                  type="number"
                  min="0"
                  max="1"
                  step="any"
                  required
                  value={alpha}
                  disabled={pending}
                  className="max-w-40"
                  aria-describedby="alpha-help"
                  onChange={(event) => {
                    setAlpha(event.target.value);
                    setError("");
                  }}
                />
                <FieldDescription id="alpha-help">
                  Enter a value from 0 to 1.
                </FieldDescription>
              </Field>
              {feedback}
            </FieldGroup>
          </CardContent>
          <CardFooter className="sticky bottom-0 flex-wrap gap-2 bg-card md:static">
            <Button
              type="submit"
              disabled={pending || !alpha.trim()}
              className="w-full sm:w-auto"
            >
              {runButtonContent}
            </Button>
            {createScenarioButton}
          </CardFooter>
        </form>
      )}
    </MapWorkspace>
  );
}
