"use client";

import { MapPinIcon, PlayIcon } from "lucide-react";
import { useRouter } from "next/navigation";
import { type FormEvent, useRef, useState } from "react";
import { MapWorkspace } from "@/components/map-workspace";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { CardContent, CardFooter } from "@/components/ui/card";
import { Dialog, DialogClose, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Field, FieldDescription, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Spinner } from "@/components/ui/spinner";
import { type MapNode, plannerErrorMessage, plannerRequest } from "@/lib/planner-api";

const pointLabels = { DEPOT: "Depot", COMMUNITY: "District", LAUNCH_POINT: "Launch point" };
const pointKinds = Object.keys(pointLabels) as MapNode["kind"][];

type DraftPoint = Omit<MapNode, "latitude" | "longitude"> & {
  latitude: number;
  longitude: number;
  capacityM3: string;
  households: string;
  waterLevelM: string;
};

export function ScenarioCreator({ initialAlpha, onCancel }: { initialAlpha: string; onCancel: () => void }) {
  const router = useRouter();
  const nextPointId = useRef(1);
  const submitting = useRef(false);
  const [points, setPoints] = useState<DraftPoint[]>([]);
  const [editingId, setEditingId] = useState<number>();
  const editingPoint = points.find((point) => point.id === editingId);
  const [name, setName] = useState("");
  const [alpha, setAlpha] = useState(initialAlpha);
  const [evacuationPercent, setEvacuationPercent] = useState("0");
  const [kind, setKind] = useState<MapNode["kind"]>("DEPOT");
  const [placing, setPlacing] = useState(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");
  const canPlace = points.length < 50 && !pending;
  const hasRequiredPoints = points.some((point) => point.kind === "DEPOT")
    && points.some((point) => point.kind === "COMMUNITY");

  function placePoint(latitude: number, longitude: number) {
    if (!placing || !canPlace) return;
    const nodeNo = nextPointId.current++;
    setPoints((current) => [...current, {
      id: -nodeNo, nodeNo, kind, name: `${pointLabels[kind]} ${nodeNo}`,
      latitude, longitude, capacityM3: "100", households: "", waterLevelM: "0",
    }]);
    setPlacing(false);
  }

  function updatePoint(id: number, values: Partial<DraftPoint>) {
    setPoints((current) => current.map((point) => point.id === id ? { ...point, ...values } : point));
  }

  function editPoint(id: number) {
    setPlacing(false);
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
    if (!hasRequiredPoints || submitting.current) return;
    const incompletePoint = points.find((point) => point.kind === "COMMUNITY" && !point.households);
    if (incompletePoint) {
      editPoint(incompletePoint.id);
      return;
    }
    submitting.current = true;
    setPlacing(false);
    setPending(true);
    setError("");
    try {
      const run = await plannerRequest<{ id: number }>("/runs/planner", {
        method: "POST",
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

  return (
    <>
      <MapWorkspace
        title="Create Scenario"
        nodes={points}
        onPlacePoint={placePoint}
        onEditPoint={pending ? undefined : editPoint}
        onMovePoint={pending ? undefined : (id, latitude, longitude) => {
          updatePoint(id, { latitude, longitude });
          setPlacing(false);
        }}
      >
        <form onSubmit={saveAndRun} className="flex flex-col gap-4">
          <CardContent>
            <FieldGroup className="gap-4">
              <Field>
                <FieldLabel htmlFor="draft-name">Scenario name</FieldLabel>
                <Input id="draft-name" value={name} onChange={(event) => setName(event.target.value)} maxLength={120} required disabled={pending} />
              </Field>
              <Field>
                <FieldLabel htmlFor="draft-kind">Point type</FieldLabel>
                <div className="flex flex-wrap gap-2">
                  <Select value={kind} onValueChange={(value) => { if (value) setKind(value); }} disabled={!canPlace || placing}>
                    <SelectTrigger id="draft-kind"><SelectValue>{pointLabels[kind]}</SelectValue></SelectTrigger>
                    <SelectContent alignItemWithTrigger={false}>
                      <SelectGroup>
                        {pointKinds.map((value) => <SelectItem key={value} value={value}>{pointLabels[value]}</SelectItem>)}
                      </SelectGroup>
                    </SelectContent>
                  </Select>
                  <Button type="button" variant={placing ? "secondary" : "outline"} disabled={!canPlace}
                    aria-pressed={placing} onClick={() => setPlacing(!placing)}>
                    <MapPinIcon data-icon="inline-start" />
                    {placing ? "Cancel placement" : "Place on map"}
                  </Button>
                </div>
                <FieldDescription aria-live="polite">
                  {placing ? `Click the map to place a ${pointLabels[kind].toLowerCase()}.`
                    : points.length === 50 ? "The scenario has reached the 50-point limit."
                    : "Add at least one depot and one district. A launch point enables drone delivery when available."}
                </FieldDescription>
                {points.length > 0 && (
                  <FieldDescription>Select a name or pin to edit the point. Drag a pin to move it.</FieldDescription>
                )}
              </Field>
              {points.length > 0 && (
                <ul className="divide-y rounded-lg border">
                  {points.map((point) => (
                    <li key={point.id}>
                      <Button type="button" variant="ghost" className="w-full justify-start" disabled={pending}
                        onClick={() => editPoint(point.id)}>
                        <span className="truncate">{point.name}</span>
                      </Button>
                    </li>
                  ))}
                </ul>
              )}
              <div className="grid grid-cols-2 gap-2">
                <Field>
                  <FieldLabel htmlFor="draft-evacuation">Evacuation (%)</FieldLabel>
                  <Input id="draft-evacuation" type="number" min="0" max="100" step="any" required value={evacuationPercent}
                    disabled={pending} onChange={(event) => setEvacuationPercent(event.target.value)} />
                </Field>
                <Field>
                  <FieldLabel htmlFor="draft-alpha">Feasibility level (α)</FieldLabel>
                  <Input id="draft-alpha" type="number" min="0" max="1" step="any" required value={alpha}
                    disabled={pending} onChange={(event) => setAlpha(event.target.value)} />
                </Field>
              </div>
              {error && <Alert variant="destructive"><AlertDescription>{error}</AlertDescription></Alert>}
            </FieldGroup>
          </CardContent>
          <CardFooter className="sticky bottom-0 flex-wrap gap-2 bg-card md:static">
            <Button type="submit" disabled={pending || !hasRequiredPoints}>
              {pending ? <Spinner data-icon="inline-start" /> : <PlayIcon data-icon="inline-start" />}
              {pending ? "Computing routes…" : "Create and run MILP"}
            </Button>
            <Button type="button" variant="outline" disabled={pending} onClick={onCancel}>Cancel</Button>
          </CardFooter>
        </form>
      </MapWorkspace>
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
