import type { LatLngTuple } from "leaflet";
import { HouseIcon, LocateFixedIcon, WarehouseIcon } from "lucide-react";
import type { MapNode } from "@/lib/planner-api";
import { unreportedWaterLevel } from "@/lib/water-level";

export const pointStyles = {
  DEPOT: {
    Icon: WarehouseIcon,
    label: "Depot",
    color: "bg-primary text-primary-foreground",
  },
  COMMUNITY: {
    Icon: HouseIcon,
    label: "District",
    color: unreportedWaterLevel.color,
  },
  LAUNCH_POINT: {
    Icon: LocateFixedIcon,
    label: "Launch point",
    color: "bg-violet-700 text-white",
  },
} satisfies Record<MapNode["kind"], unknown>;

export type ClosedLink = {
  id: number;
  fromNodeId: number;
  toNodeId: number;
  geometry: string | null;
  kind: "ROAD" | "WATER";
};

export type ClosedLinkPath = Pick<ClosedLink, "id" | "kind"> & {
  path: LatLngTuple[];
  approximate: boolean;
  from?: string;
  to?: string;
};

export const closedLinkStyle = {
  ROAD: { color: "#b91c1c", label: "Closed road" },
  WATER: { color: "#92400e", label: "Closed boat link" },
};

export const affectedBoundsColor = "#1d4ed8";

export function decodeLinkGeometry(geometry: string): LatLngTuple[] {
  const coordinates: number[] = [];
  let component = 0;
  let shift = 0;

  for (const char of geometry) {
    const value = char.charCodeAt(0) - 63;
    if (value < 0 || value > 63 || shift > 25) return [];
    component += (value & 31) * 2 ** shift;
    if (value >= 32) {
      shift += 5;
      continue;
    }
    const previous = coordinates.at(-2) ?? 0;
    const delta = Math.floor(component / 2);
    coordinates.push(previous + (component % 2 ? -delta - 1 : delta));
    component = 0;
    shift = 0;
  }

  if (shift || coordinates.length < 4 || coordinates.length % 2) return [];
  const points: LatLngTuple[] = [];
  for (let i = 0; i < coordinates.length; i += 2) {
    const latitude = coordinates[i] / 1e5;
    const longitude = coordinates[i + 1] / 1e5;
    if (Math.abs(latitude) > 90 || Math.abs(longitude) > 180) return [];
    points.push([latitude, longitude]);
  }
  return points;
}
