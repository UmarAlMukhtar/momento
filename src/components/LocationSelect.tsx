import { useId } from "react";
import { flattenLocations } from "../engine/locations";
import { useMemory } from "../state/MemoryProvider";

interface LocationSelectProps {
  value: string;
  onChange: (value: string) => void;
  id?: string;
  includeNone?: string;
  describedBy?: string;
  required?: boolean;
  disabled?: boolean;
  invalid?: boolean;
}

export function LocationSelect({
  value,
  onChange,
  id,
  includeNone,
  describedBy,
  required,
  disabled,
  invalid,
}: LocationSelectProps) {
  const autoId = useId();
  const selectId = id ?? autoId;
  const { data } = useMemory();
  const nodes = flattenLocations(data.locations);

  return (
    <select
      id={selectId}
      className={`input ${invalid ? "input-error" : ""}`}
      value={value}
      onChange={(event) => onChange(event.target.value)}
      aria-describedby={describedBy}
      required={required}
      disabled={disabled}
    >
      {includeNone !== undefined ? <option value="">{includeNone}</option> : null}
      {nodes.length === 0 && includeNone === undefined ? (
        <option value="" disabled>
          No places yet
        </option>
      ) : null}
      {nodes.map((node) => (
        <option key={node.location.id} value={node.location.id}>
          {node.path}
        </option>
      ))}
    </select>
  );
}
