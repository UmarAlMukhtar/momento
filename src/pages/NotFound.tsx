import { Link } from "react-router-dom";
import { EmptyState } from "../components/EmptyState";

export function NotFound() {
  return (
    <EmptyState
      title="This page isn’t here"
      action={
        <Link to="/app" className="btn-primary">
          Back to Memento
        </Link>
      }
    >
      The link may be old, or the memory you were looking for has been deleted.
    </EmptyState>
  );
}
