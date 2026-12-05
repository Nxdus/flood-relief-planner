import type { RunStatus } from "@/lib/planner-api";

export const statusBadges: Record<
  RunStatus,
  { label: string; variant: "default" | "secondary" | "destructive" }
> = {
  QUEUED: { label: "Queued", variant: "secondary" },
  RUNNING: { label: "Running", variant: "secondary" },
  OPTIMAL: { label: "Optimal", variant: "default" },
  FEASIBLE: { label: "Feasible", variant: "default" },
  INFEASIBLE: { label: "Infeasible", variant: "destructive" },
  FAILED: { label: "Failed", variant: "destructive" },
};

export function isPending(status: RunStatus) {
  return status === "QUEUED" || status === "RUNNING";
}

