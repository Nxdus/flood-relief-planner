export const waterLevelBands = [
  {
    label: "< 0.5 m",
    lowerLimit: 0,
    upperLimit: 0.5,
    color: "bg-cyan-200 text-cyan-950",
    areaColor: "#67e8f9",
  },
  {
    label: "0.5–<1 m",
    lowerLimit: 0.5,
    upperLimit: 1,
    color: "bg-sky-700 text-white",
    areaColor: "#0369a1",
  },
  {
    label: "≥ 1 m",
    lowerLimit: 1,
    upperLimit: Infinity,
    color: "bg-blue-950 text-white",
    areaColor: "#172554",
  },
];

export const unreportedWaterLevel = {
  label: "No data",
  color: "bg-slate-500 text-white",
};

export function waterLevelColor(meters: number | undefined) {
  return (
    waterLevelBands.find(
      ({ upperLimit }) => meters !== undefined && meters < upperLimit,
    )?.color ?? unreportedWaterLevel.color
  );
}
