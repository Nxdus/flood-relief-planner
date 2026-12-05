import type { MapNode, RunGeoJson, Trip } from "@/lib/planner-api";

/** Node names by node number, from the scenario's nodes and the stop points of a run's GeoJSON. */
export function nodeNames(data?: RunGeoJson, nodes?: MapNode[]) {
  const names = new Map<number, string>();
  for (const { nodeNo, name } of nodes ?? []) names.set(nodeNo, name);
  for (const { geometry, properties } of data?.features ?? []) {
    if (geometry.type === "Point" && "nodeNo" in properties) {
      names.set(properties.nodeNo, properties.name);
    }
  }
  return names;
}

export function nodeLabel(nodeNo: number, names: ReadonlyMap<number, string>) {
  return names.get(nodeNo) ?? `Node #${nodeNo}`;
}

/** "Depot 1 → District 2 → Depot 1": the full round trip in travel order. */
export function tripSequence(trip: Trip, names: ReadonlyMap<number, string>) {
  const origin = nodeLabel(trip.originNodeNo, names);
  return [origin, ...trip.stops.map((stop) => stop.name || nodeLabel(stop.nodeNo, names)), origin];
}

// Route colors stay out of the blue family so they separate from the flood shading,
// and away from the closed-road red/brown and the violet launch point.
const modeColors: Record<string, string> = {
  TRUCK: "#ea580c",
  BOAT: "#db2777",
  DRONE: "#65a30d",
};
const fallbackColors = ["#a16207", "#c026d3", "#4d7c0f"];

export function modeColor(mode: string, index: number) {
  return modeColors[mode] ?? fallbackColors[index % fallbackColors.length];
}

export function modeName(mode: string) {
  return mode.charAt(0) + mode.slice(1).toLowerCase();
}

/** Short trip codes that are unique across the whole plan: B1…B13, T1, T2, D1… */
export function tripLabels(trips: readonly Trip[]) {
  const modes = [...new Set(trips.map(({ mode }) => mode))];
  const prefixes = new Map<string, string>();
  for (const mode of modes) {
    let length = 1;
    while (
      length < mode.length &&
      modes.some(
        (other) =>
          other !== mode &&
          other.slice(0, length).toUpperCase() === mode.slice(0, length).toUpperCase(),
      )
    ) {
      length++;
    }
    prefixes.set(mode, mode.slice(0, length).toUpperCase());
  }
  const counts = new Map<string, number>();
  const labels = new Map<number, string>();
  for (const trip of [...trips].sort((a, b) => a.id - b.id)) {
    const count = (counts.get(trip.mode) ?? 0) + 1;
    counts.set(trip.mode, count);
    labels.set(trip.id, `${prefixes.get(trip.mode)}${count}`);
  }
  return labels;
}

/** "Community 5, Community 6 +2": where a trip goes, in order. */
export function tripDestinations(trip: Trip, names: ReadonlyMap<number, string>) {
  const stops = trip.stops.map((stop) => stop.name || nodeLabel(stop.nodeNo, names));
  if (!stops.length) return "No stops";
  const shown = stops.slice(0, 2).join(", ");
  return stops.length > 2 ? `${shown} +${stops.length - 2}` : shown;
}
