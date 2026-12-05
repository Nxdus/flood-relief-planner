"use client";

import { CircleCheckIcon, CircleIcon, PlayIcon } from "lucide-react";
import { useRouter } from "next/navigation";
import { type FormEvent, useEffect, useId, useRef, useState } from "react";
import { AlphaField, EvacuationField, isInRange, isValidAlpha } from "@/components/alpha-field";
import { MapWorkspace } from "@/components/map-workspace";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { CardContent } from "@/components/ui/card";
import { Dialog, DialogClose, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Field, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Spinner } from "@/components/ui/spinner";
import { type MapNode, type PlannerDraft, plannerErrorMessage, plannerRequest } from "@/lib/planner-api";
import { pointStyles } from "@/lib/scenario-map";
import { cn } from "@/lib/utils";
import { waterLevelColor } from "@/lib/water-level";

const maxPoints = 50;
const pointKinds = Object.keys(pointStyles) as MapNode["kind"][];
const pointLabels = Object.fromEntries(
  pointKinds.map((kind) => [kind, pointStyles[kind].label]),
) as Record<MapNode["kind"], string>;

type DraftPoint = Omit<MapNode, "latitude" | "longitude"> & {
  latitude: number;
  longitude: number;
  capacityM3: string;
  households: string;
  waterLevelM: string;
};

function draftPoints(draft?: PlannerDraft): DraftPoint[] {
  return draft?.points.map((point, index) => ({
    id: -(index + 1), nodeNo: index + 1, kind: point.kind, name: point.name,
    latitude: point.latitude, longitude: point.longitude,
    capacityM3: String(point.capacityM3 ?? 100),
    households: point.households == null ? "" : String(point.households),
    waterLevelM: String(point.waterLevelM ?? 0),
  })) ?? [];
}

export function ScenarioCreator({ initialAlpha, draft, onCancel }: {
  initialAlpha: string;
  draft?: PlannerDraft;
  onCancel: () => void;
}) {
  const router = useRouter();
  const editing = draft !== undefined;
  const [initialPoints] = useState(() => draftPoints(draft));
  const nextPointId = useRef(initialPoints.length + 1);
  const submitting = useRef(false);
  const [points, setPoints] = useState<DraftPoint[]>(initialPoints);
  const [editingId, setEditingId] = useState<number>();
  const editingPoint = points.find((point) => point.id === editingId);
  const [name, setName] = useState(draft?.name ?? "");
  const [alpha, setAlpha] = useState(initialAlpha);
  const [evacuationPercent, setEvacuationPercent] = useState(String(draft?.evacuationPercent ?? 0));
  const [placing, setPlacing] = useState<MapNode["kind"]>();
  const [confirmingDiscard, setConfirmingDiscard] = useState(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");
  const formId = useId();
  const canPlace = points.length < maxPoints && !pending;
  const hasDepot = points.some((point) => point.kind === "DEPOT");
  const hasDistrict = points.some((point) => point.kind === "COMMUNITY");
  const hasRequiredPoints = hasDepot && hasDistrict;
  const canSubmit = hasRequiredPoints && isValidAlpha(alpha) && isInRange(evacuationPercent, 0, 100) && !pending;

  useEffect(() => {
    if (!placing) return;
    const cancel = (event: KeyboardEvent) => {
      if (event.key === "Escape") setPlacing(undefined);
    };
    window.addEventListener("keydown", cancel);
    return () => window.removeEventListener("keydown", cancel);
  }, [placing]);

  function placePoint(latitude: number, longitude: number) {
    if (!placing || !canPlace) return;
    const kind = placing;
    const nodeNo = nextPointId.current++;
    setPoints((current) => [...current, {
      id: -nodeNo, nodeNo, kind, name: `${pointLabels[kind]} ${nodeNo}`,
      latitude, longitude, capacityM3: "100", households: "", waterLevelM: "0",
    }]);
    setPlacing(undefined);
  }

  const dirty = editing
    ? name !== draft.name || evacuationPercent !== String(draft.evacuationPercent)
      || JSON.stringify(points) !== JSON.stringify(initialPoints)
    : points.length > 0 || name.trim() !== "";

  function leave() {
    if (dirty) setConfirmingDiscard(true);
    else onCancel();
  }

  function updatePoint(id: number, values: Partial<DraftPoint>) {
    setPoints((current) => current.map((point) => point.id === id ? { ...point, ...values } : point));
  }

  function editPoint(id: number) {
    setPlacing(undefined);
    setEditingId(id);
  }

  function savePoint(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!editingPoint) return;
    const fields = new FormData(event.currentTarget);
    updatePoint(editingPoint.id, {
      name: String(fields.get("name")).trim(),
      capacityM3: String(fields.get("capacity") ?? editingPoint.capacityM3),
      households: String(fields.get("households") ?? editingPoint.households),
      waterLevelM: String(fields.get("waterLevel") ?? editingPoint.waterLevelM),
    });
    setEditingId(undefined);
  }

  async function saveAndRun(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!canSubmit || submitting.current) return;
    const incompletePoint = points.find((point) => point.kind === "COMMUNITY" && !point.households);
    if (incompletePoint) {
      editPoint(incompletePoint.id);
      return;
    }
    submitting.current = true;
    setPlacing(undefined);
    setPending(true);
    setError("");
    try {
      const run = await plannerRequest<{ id: number }>(editing ? `/runs/planner/${draft.scenarioId}` : "/runs/planner", {
        method: editing ? "PUT" : "POST",
        body: JSON.stringify({
          name: name.trim(),
          alpha: Number(alpha),
          evacuationPercent: Number(evacuationPercent),
          points: points.map((point) => ({
            kind: point.kind, name: point.name.trim(),
            latitude: point.latitude, longitude: point.longitude,
            capacityM3: point.kind === "DEPOT" ? Number(point.capacityM3) : null,
            households: point.kind === "COMMUNITY" ? Number(point.households) : null,
            waterLevelM: point.kind === "COMMUNITY" ? Number(point.waterLevelM) : null,
          })),
        }),
      });
      router.push(`/runs/${run.id}`);
    } catch (error) {
      setError(plannerErrorMessage(error));
      submitting.current = false;
      setPending(false);
    }
  }

  const submitButton = (className?: string) => (
    <Button type="submit" form={formId} disabled={!canSubmit} className={className}>
      {pending ? <Spinner data-icon="inline-start" /> : <PlayIcon data-icon="inline-start" />}
      {pending ? "Computing routes…" : editing ? "Save and plan routes" : "Create and plan routes"}
    </Button>
  );

  return (
    <>
      <MapWorkspace
        title={editing ? "Edit scenario" : "New scenario"}
        description={placing
          ? `Placing ${pointLabels[placing].toLowerCase()} · click the map`
          : `${points.length} of ${maxPoints} points`}
        back={{ label: "Back to run settings", onClick: leave }}
        nodes={points}
        onPlacePoint={placePoint}
        onEditPoint={pending ? undefined : editPoint}
        onMovePoint={pending ? undefined : (id, latitude, longitude) => {
          updatePoint(id, { latitude, longitude });
          setPlacing(undefined);
        }}
        collapsedAction={submitButton()}
        footer={submitButton("w-full")}
      >
        <form id={formId} onSubmit={saveAndRun}>
          <CardContent>
            <FieldGroup className="gap-5">
              <Field>
                <FieldLabel htmlFor="draft-name">Scenario name</FieldLabel>
                <Input id="draft-name" value={name} onChange={(event) => setName(event.target.value)}
                  maxLength={120} required disabled={pending} placeholder="e.g. Mae Rim flood, Oct 2024" />
              </Field>

              <section aria-labelledby="draft-points" className="flex flex-col gap-3">
                <div className="flex items-baseline justify-between gap-2">
                  <h2 id="draft-points" className="text-sm font-medium">Points</h2>
                  <ul aria-label="Required points" className="flex gap-3 text-xs text-muted-foreground">
                    {([["Depot", hasDepot], ["District", hasDistrict]] as const).map(([label, done]) => (
                      <li key={label} className={cn("flex items-center gap-1", done && "text-foreground")}>
                        {done
                          ? <CircleCheckIcon aria-hidden="true" className="size-3.5 text-primary" />
                          : <CircleIcon aria-hidden="true" className="size-3.5" />}
                        {label}
                        <span className="sr-only">{done ? "added" : "required"}</span>
                      </li>
                    ))}
                  </ul>
                </div>
                <div role="group" aria-label="Add a point" className="grid grid-cols-3 gap-2">
                  {pointKinds.map((value) => {
                    const { Icon, label } = pointStyles[value];
                    const active = placing === value;
                    return (
                      <Button key={value} type="button" variant={active ? "default" : "outline"}
                        className="h-auto flex-col gap-1 py-2 whitespace-normal" disabled={!canPlace}
                        aria-pressed={active} onClick={() => setPlacing(active ? undefined : value)}>
                        <Icon aria-hidden="true" />
                        <span className="text-xs">{label}</span>
                      </Button>
                    );
                  })}
                </div>
                <p aria-live="polite" className="text-xs text-muted-foreground">
                  {placing ? `Click the map to place a ${pointLabels[placing].toLowerCase()}. Press Esc to cancel.`
                    : points.length === maxPoints ? `The scenario has reached the ${maxPoints}-point limit.`
                    : points.length ? "Select a point to edit it, or drag its pin to move it."
                    : "Choose a point type, then click the map. A launch point enables drone delivery."}
                </p>
                {points.length > 0 && (
                  <ul aria-label="Scenario points" className="divide-y rounded-lg border">
                    {points.map((point) => {
                      const { Icon } = pointStyles[point.kind];
                      const district = point.kind === "COMMUNITY";
                      const missing = district && !point.households;
                      return (
                        <li key={point.id}>
                          <button type="button" disabled={pending} onClick={() => editPoint(point.id)}
                            className="flex w-full items-center gap-3 px-3 py-2 text-left outline-none first:rounded-t-lg last:rounded-b-lg hover:bg-muted focus-visible:bg-muted focus-visible:ring-2 focus-visible:ring-ring/50 disabled:pointer-events-none disabled:opacity-50">
                            <span aria-hidden="true" className={cn("grid size-7 shrink-0 place-items-center rounded-full",
                              district ? waterLevelColor(point.waterLevelM ? Number(point.waterLevelM) : undefined) : pointStyles[point.kind].color)}>
                              <Icon className="size-3.5" />
                            </span>
                            <span className="flex min-w-0 flex-1 flex-col">
                              <span className="truncate text-sm font-medium">{point.name}</span>
                              <span className="truncate text-xs text-muted-foreground">
                                {point.kind === "DEPOT" ? `${point.capacityM3} m³ storage`
                                  : point.kind === "LAUNCH_POINT" ? "Drone launch site"
                                  : missing ? `${point.waterLevelM} m water`
                                  : `${point.households} households · ${point.waterLevelM} m water`}
                              </span>
                            </span>
                            {missing && <Badge variant="destructive">Add households</Badge>}
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                )}
              </section>

              <section aria-labelledby="draft-parameters" className="flex flex-col gap-4">
                <h2 id="draft-parameters" className="text-sm font-medium">Solver settings</h2>
                <EvacuationField id="draft-evacuation" value={evacuationPercent} disabled={pending}
                  onChange={setEvacuationPercent} />
                <AlphaField id="draft-alpha" value={alpha} disabled={pending} onChange={setAlpha} />
              </section>
              {error && <Alert variant="destructive"><AlertDescription>{error}</AlertDescription></Alert>}
              {editing && (
                <p className="text-xs text-muted-foreground">
                  Saving plans routes again and replaces this scenario&apos;s earlier results.
                </p>
              )}
            </FieldGroup>
          </CardContent>
        </form>
      </MapWorkspace>
      <Dialog open={confirmingDiscard} onOpenChange={setConfirmingDiscard}>
        <DialogContent showCloseButton={false}>
          <DialogHeader>
            <DialogTitle>{editing ? "Discard your changes?" : "Discard this scenario?"}</DialogTitle>
            <DialogDescription>
              {editing
                ? "The saved scenario stays as it was."
                : `The name and ${points.length} ${points.length === 1 ? "point" : "points"} you added will be lost.`}
            </DialogDescription>
          </DialogHeader>
          <DialogFooter>
            <DialogClose render={<Button type="button" variant="outline" />}>Keep editing</DialogClose>
            <Button type="button" variant="destructive" onClick={onCancel}>Discard</Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
      <Dialog open={editingPoint !== undefined} onOpenChange={(open) => { if (!open) setEditingId(undefined); }}>
        {editingPoint && (
          <DialogContent>
            <DialogHeader>
              <DialogTitle>Edit {pointLabels[editingPoint.kind].toLowerCase()}</DialogTitle>
              <DialogDescription>{editingPoint.latitude.toFixed(5)}, {editingPoint.longitude.toFixed(5)}</DialogDescription>
            </DialogHeader>
            <form key={editingPoint.id} onSubmit={savePoint} className="flex flex-col gap-4">
              <FieldGroup className="gap-3">
                <Field>
                  <FieldLabel htmlFor="edit-point-name">Point name</FieldLabel>
                  <Input id="edit-point-name" name="name" defaultValue={editingPoint.name} maxLength={160} pattern=".*\S.*" required />
                </Field>
                {editingPoint.kind === "DEPOT" && (
                  <Field>
                    <FieldLabel htmlFor="edit-point-capacity">Storage capacity (m³)</FieldLabel>
                    <Input id="edit-point-capacity" name="capacity" type="number" min="0.01" step="any" required
                      defaultValue={editingPoint.capacityM3} />
                  </Field>
                )}
                {editingPoint.kind === "COMMUNITY" && (
                  <div className="grid grid-cols-2 gap-2">
                    <Field>
                      <FieldLabel htmlFor="edit-point-households">Households</FieldLabel>
                      <Input id="edit-point-households" name="households" type="number" min="1" max="2147483647" required
                        defaultValue={editingPoint.households} />
                    </Field>
                    <Field>
                      <FieldLabel htmlFor="edit-point-water">Water level (m)</FieldLabel>
                      <Input id="edit-point-water" name="waterLevel" type="number" min="0" step="any" required
                        defaultValue={editingPoint.waterLevelM} />
                    </Field>
                  </div>
                )}
              </FieldGroup>
              <DialogFooter>
                <Button type="button" variant="destructive" onClick={() => {
                  setPoints((current) => current.filter((point) => point.id !== editingPoint.id));
                  setEditingId(undefined);
                }}>Remove point</Button>
                <DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
                <Button type="submit">Save changes</Button>
              </DialogFooter>
            </form>
          </DialogContent>
        )}
      </Dialog>
    </>
  );
}
