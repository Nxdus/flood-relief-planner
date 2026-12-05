"use client";

import {
  DatabaseIcon,
  EllipsisIcon,
  PencilIcon,
  PlayIcon,
  PlusIcon,
  Trash2Icon,
} from "lucide-react";
import { useRouter } from "next/navigation";
import { type FormEvent, useEffect, useId, useState, useTransition } from "react";
import { AlphaField, isValidAlpha } from "@/components/alpha-field";
import { MapWorkspace } from "@/components/map-workspace";
import { RunHistory } from "@/components/run-history";
import { ScenarioCreator } from "@/components/scenario-creator";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { CardContent } from "@/components/ui/card";
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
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
  type PlannerDraft,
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
  const [editor, setEditor] = useState<{ draft?: PlannerDraft }>();
  const [plannerDraft, setPlannerDraft] = useState<{
    scenarioId: number;
    draft: PlannerDraft | null;
  }>();
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [deleteError, setDeleteError] = useState("");
  const [alpha, setAlpha] = useState("0.5");
  const [error, setError] = useState("");
  const [requestPending, setRequestPending] = useState(false);
  const [navigating, startNavigation] = useTransition();
  const pending = requestPending || navigating;
  const formId = useId();
  const alphaValid = isValidAlpha(alpha);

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

  useEffect(() => {
    if (scenarioId === undefined) return;
    const controller = new AbortController();
    plannerRequest<PlannerDraft>(`/runs/planner/${scenarioId}`, { signal: controller.signal })
      .then((draft) => {
        if (!controller.signal.aborted) setPlannerDraft({ scenarioId, draft });
      })
      .catch(() => {
        if (!controller.signal.aborted) setPlannerDraft({ scenarioId, draft: null });
      });
    return () => controller.abort();
  }, [scenarioId]);
  const draft =
    plannerDraft?.scenarioId === scenarioId ? plannerDraft?.draft : undefined;

  async function deleteScenario() {
    if (!scenario || pending) return;
    setRequestPending(true);
    setDeleteError("");
    try {
      await plannerRequest(`/runs/planner/${scenario.id}`, { method: "DELETE" });
      setSelectedId(undefined);
      setPlannerDraft(undefined);
      setNodes([]);
      setDeleteOpen(false);
      setData(await loadScenarios());
    } catch (error) {
      setDeleteError(plannerErrorMessage(error));
    } finally {
      setRequestPending(false);
    }
  }

  async function loadDemo() {
    setRequestPending(true);
    setError("");
    try {
      try {
        await plannerRequest("/sample-data/chiang-mai-2024", {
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
          alpha: Number(alpha),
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
  const runButton = (className?: string) => (
    <Button
      type="submit"
      form={formId}
      disabled={pending || !alphaValid}
      className={className}
    >
      {pending ? (
        <Spinner data-icon="inline-start" />
      ) : (
        <PlayIcon data-icon="inline-start" />
      )}
      {pending ? "Submitting…" : "Plan routes"}
    </Button>
  );

  if (editor) {
    return (
      <ScenarioCreator
        initialAlpha={alpha}
        draft={editor.draft}
        onCancel={() => setEditor(undefined)}
      />
    );
  }

  return (
    <MapWorkspace
      title="Run settings"
      description="Routes use the exact MILP solver."
      nodes={nodes}
      scenarioId={scenario?.id}
      collapsedAction={scenario && runButton()}
      collapsedFeedback={scenario && error && (
        <CardContent className="pb-4">{feedback}</CardContent>
      )}
      footer={scenario && runButton("w-full")}
    >
      {!data ? (
        <CardContent className="flex flex-col gap-3">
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
            <div role="status" aria-label="Loading scenarios" className="flex flex-col gap-4">
              <Skeleton className="h-14 w-full" />
              <Skeleton className="h-14 w-full" />
            </div>
          )}
        </CardContent>
      ) : !scenario ? (
        <CardContent className="flex flex-col gap-4">
          <Empty className="p-0 md:p-0">
            <EmptyHeader>
              <EmptyMedia variant="icon">
                <DatabaseIcon />
              </EmptyMedia>
              <EmptyTitle>No scenarios yet</EmptyTitle>
              <EmptyDescription>
                {data.canLoadDemo
                  ? "Load sample scenarios, communities, and routes to try the planner."
                  : "Create a scenario to plan routes."}
              </EmptyDescription>
            </EmptyHeader>
            <div className="flex flex-wrap justify-center gap-2">
              {data.canLoadDemo && (
                <Button onClick={loadDemo} disabled={pending}>
                  {pending && <Spinner data-icon="inline-start" />}
                  {pending ? "Loading demo data…" : "Load demo data"}
                </Button>
              )}
              <Button
                variant={data.canLoadDemo ? "outline" : "default"}
                disabled={pending}
                onClick={() => setEditor({})}
              >
                <PlusIcon data-icon="inline-start" />
                Create scenario
              </Button>
            </div>
          </Empty>
          {feedback}
        </CardContent>
      ) : (
        <form id={formId} onSubmit={runMilp}>
          <CardContent>
            <FieldGroup className="gap-5">
              <Field>
                <FieldLabel htmlFor="scenario">Scenario</FieldLabel>
                <div className="flex gap-2">
                  <Select
                    value={scenario.id}
                    disabled={pending}
                    onValueChange={(id) => {
                      if (id === null) return;
                      setSelectedId(id);
                      setError("");
                    }}
                  >
                    <SelectTrigger id="scenario" className="min-w-0 flex-1">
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
                  <Button
                    type="button"
                    variant="outline"
                    aria-label="New scenario"
                    disabled={pending}
                    onClick={() => setEditor({})}
                  >
                    <PlusIcon data-icon="inline-start" />
                    New
                  </Button>
                  {draft && (
                    <DropdownMenu>
                      <DropdownMenuTrigger
                        render={
                          <Button
                            type="button"
                            variant="outline"
                            size="icon"
                            aria-label={`Actions for ${scenario.name}`}
                            disabled={pending}
                          />
                        }
                      >
                        <EllipsisIcon />
                      </DropdownMenuTrigger>
                      <DropdownMenuContent align="end" className="min-w-44">
                        <DropdownMenuItem onClick={() => setEditor({ draft })}>
                          <PencilIcon />
                          Edit scenario
                        </DropdownMenuItem>
                        <DropdownMenuItem
                          variant="destructive"
                          onClick={() => {
                            setDeleteError("");
                            setDeleteOpen(true);
                          }}
                        >
                          <Trash2Icon />
                          Delete scenario
                        </DropdownMenuItem>
                      </DropdownMenuContent>
                    </DropdownMenu>
                  )}
                </div>
                {scenario.description && (
                  <FieldDescription>{scenario.description}</FieldDescription>
                )}
              </Field>
              <AlphaField
                id="alpha"
                value={alpha}
                disabled={pending}
                onChange={(value) => {
                  setAlpha(value);
                  setError("");
                }}
              />
              {feedback}
              <RunHistory key={scenario.id} scenarioId={scenario.id} />
            </FieldGroup>
          </CardContent>
        </form>
      )}
      <Dialog
        open={deleteOpen}
        onOpenChange={(open) => {
          if (!pending) setDeleteOpen(open);
        }}
      >
        <DialogContent showCloseButton={false}>
          <DialogHeader>
            <DialogTitle>Delete “{scenario?.name}”?</DialogTitle>
            <DialogDescription>
              This removes the scenario, its points, and all of its run
              results. This can&apos;t be undone.
            </DialogDescription>
          </DialogHeader>
          {deleteError && (
            <Alert variant="destructive">
              <AlertDescription>{deleteError}</AlertDescription>
            </Alert>
          )}
          <DialogFooter>
            <DialogClose
              render={<Button type="button" variant="outline" disabled={pending} />}
            >
              Cancel
            </DialogClose>
            <Button
              type="button"
              variant="destructive"
              disabled={pending}
              onClick={deleteScenario}
            >
              {pending && <Spinner data-icon="inline-start" />}
              {pending ? "Deleting…" : "Delete scenario"}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </MapWorkspace>
  );
}
