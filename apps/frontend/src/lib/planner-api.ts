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

export type Trip = {
  id: number;
  tripNo: number;
  originNodeNo: number;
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

  return response.json();
}

export function plannerErrorMessage(error: unknown) {
  return error instanceof PlannerApiError ? error.message : "Could not reach the planning API. Try again.";
}
