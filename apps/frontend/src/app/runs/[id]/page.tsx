import { Suspense } from "react";
import { RunResult } from "@/components/run-result";
import { Skeleton } from "@/components/ui/skeleton";

async function RunPageContent({ params }: PageProps<"/runs/[id]">) {
  const { id } = await params;
  return <RunResult key={id} id={id} />;
}

export default function RunPage(props: PageProps<"/runs/[id]">) {
  return (
    <Suspense fallback={<Skeleton className="mx-auto my-8 h-64 w-[90%] max-w-6xl" />}>
      <RunPageContent {...props} />
    </Suspense>
  );
}
