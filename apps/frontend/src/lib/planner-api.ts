import type { FeatureCollection, LineString, MultiPolygon, Point } from "geojson";

const apiUrl = (process.env.NEXT_PUBLIC_API_URL || "http://localhost:8080").replace(/\/$/, "");

export type Scenario = {
  id: number;
  name: string;
  description: string | null;
};

export type MapNode = {
  id: number;
  nodeNo: number;
  name: string;
  kind: "DEPOT" | "COMMUNITY" | "LAUNCH_POINT";
  latitude: number | null;
  longitude: number | null;
};

export type RunStatus = "QUEUED" | "RUNNING" | "OPTIMAL" | "FEASIBLE" | "INFEASIBLE" | "FAILED";

type RouteProperties = { tripId: number; mode: string };
type StopProperties = { nodeNo: number; name: string; deliveredUnits: number };
export type RunGeoJson = FeatureCollection<LineString | Point, RouteProperties | StopProperties>;

export type FloodExtent = FeatureCollection<MultiPolygon, { minDepthM: number; maxDepthM?: number }> & {
  status: "ESTIMATED" | "NO_ANCHORS" | "NO_TERRAIN" | "NO_CONNECTED_FLOOD";
  anchorCount: number;
  waterSurfaceM: number | null;
  touchesModelEdge: boolean;
  supportRadiusM: number;
};

export type TripStop = {
  seq: number;
  nodeId: number;
  nodeNo: number;
  name: string;
  deliveredUnits: number;
};

export type Trip = {
  id: number;
  tripNo: number;
  originNodeNo: number;
  stops: TripStop[];
  mode: string;
  loadUnits: number;
  durationMin: number;
};

export type RunDetail = {
  id: number;
  scenarioId: number;
  alpha: number;
  status: RunStatus;
  message: string | null;
  objectiveMin: number | null;
  trips: Trip[];
};

/** One row of GET /runs: a run without its trips. */
export type RunSummary = {
  id: number;
  scenarioId: number;
  solver: "GREEDY" | "MILP";
  alpha: number;
  status: RunStatus;
  message: string | null;
  objectiveMin: number | null;
  bestBoundMin: number | null;
  runtimeS: number | null;
  createdAt: string;
  totalTrips: number | null;
};

export type PlannerPoint = {
  kind: MapNode["kind"];
  name: string;
  latitude: number;
  longitude: number;
  capacityM3: number | null;
  households: number | null;
  waterLevelM: number | null;
};

export type PlannerDraft = {
  scenarioId: number;
  name: string;
  evacuationPercent: number;
  points: PlannerPoint[];
};

export class PlannerApiError extends Error {
  constructor(message: string, public readonly status: number) {
    super(message);
  }
}

export async function plannerRequest<T>(path: string, options?: RequestInit): Promise<T> {
  const response = await fetch(`${apiUrl}/api${path}`, {
    ...options,
    cache: "no-store",
    headers: {
      Accept: "application/json",
      ...(options?.body ? { "Content-Type": "application/json" } : {}),
    },
  });

  if (!response.ok) {
    const error = await response.json().catch(() => null);
    throw new PlannerApiError(error?.message || `Request failed (${response.status}).`, response.status);
  }

  if (response.status === 204) return undefined as T;
  return response.json();
}

export function plannerErrorMessage(error: unknown) {
  return error instanceof PlannerApiError ? error.message : "Could not reach the planning API. Try again.";
}
