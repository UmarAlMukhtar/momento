import type { PhotoContext } from "../engine/types";
import { formatAbsolute } from "../lib/time";

/**
 * Show exactly what the user attached: a still from the time of the placement.
 * The label avoids any suggestion of object recognition or live verification.
 */
export function PlacementPhoto({
  photo,
  objectName,
  compact = false,
}: {
  photo: PhotoContext;
  objectName: string;
  compact?: boolean;
}) {
  return (
    <figure className={compact ? "mt-2" : "mt-4"}>
      <img
        src={photo.dataUrl}
        alt={`User-confirmed photo for ${objectName}, captured ${formatAbsolute(photo.capturedAt)}`}
        className={
          compact
            ? "max-h-28 w-full max-w-xs rounded-lg object-cover"
            : "max-h-64 w-full rounded-lg object-cover"
        }
        loading="lazy"
      />
      <figcaption className="mt-2 text-xs leading-relaxed text-ink-muted">
        <span className="font-semibold text-ink-soft">User-confirmed photo</span> · captured{" "}
        {formatAbsolute(photo.capturedAt)}. This is the still you chose at that time — not object
        recognition, and not a live or present-day view.
      </figcaption>
    </figure>
  );
}
