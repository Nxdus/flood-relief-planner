"use client";

import {
  Field,
  FieldDescription,
  FieldLabel,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Slider } from "@/components/ui/slider";

export function isInRange(value: string, min: number, max: number) {
  const number = Number(value);
  return (
    value.trim() !== "" && Number.isFinite(number) && number >= min && number <= max
  );
}

export function isValidAlpha(alpha: string) {
  return isInRange(alpha, 0, 1);
}

export function SliderField({
  id,
  label,
  value,
  min,
  max,
  step,
  fallback,
  description,
  invalidMessage,
  disabled,
  onChange,
}: {
  id: string;
  label: string;
  value: string;
  min: number;
  max: number;
  step: number;
  fallback: number;
  description: string;
  invalidMessage: string;
  disabled?: boolean;
  onChange: (value: string) => void;
}) {
  const valid = isInRange(value, min, max);
  return (
    <Field data-invalid={!valid || undefined}>
      <FieldLabel htmlFor={id}>{label}</FieldLabel>
      <div className="flex items-center gap-3">
        <Slider
          aria-label={label}
          min={min}
          max={max}
          step={step}
          value={[valid ? Number(value) : fallback]}
          disabled={disabled}
          onValueChange={(next) => {
            const number = Array.isArray(next) ? next[0] : next;
            onChange(String(Math.round(number * 100) / 100));
          }}
        />
        <Input
          id={id}
          type="number"
          inputMode="decimal"
          min={min}
          max={max}
          step="any"
          required
          value={value}
          disabled={disabled}
          aria-invalid={!valid || undefined}
          aria-describedby={`${id}-help`}
          className="w-20 shrink-0 tabular-nums"
          onChange={(event) => onChange(event.target.value)}
        />
      </div>
      <FieldDescription id={`${id}-help`}>
        {valid ? description : invalidMessage}
      </FieldDescription>
    </Field>
  );
}

export function AlphaField(props: {
  id: string;
  value: string;
  disabled?: boolean;
  onChange: (value: string) => void;
}) {
  return (
    <SliderField
      {...props}
      label="Feasibility level (α)"
      min={0}
      max={1}
      step={0.05}
      fallback={0.5}
      description="0 to 1. Higher values plan for more evacuation and fewer kits."
      invalidMessage="Enter a value from 0 to 1."
    />
  );
}

export function EvacuationField(props: {
  id: string;
  value: string;
  disabled?: boolean;
  onChange: (value: string) => void;
}) {
  return (
    <SliderField
      {...props}
      label="Evacuation (%)"
      min={0}
      max={100}
      step={1}
      fallback={0}
      description="0 to 100. Share of households expected to evacuate."
      invalidMessage="Enter a value from 0 to 100."
    />
  );
}
