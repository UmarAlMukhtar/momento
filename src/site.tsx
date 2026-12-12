import { createRoot } from "react-dom/client";
import { Landing } from "./pages/Landing";
import "./index.css";

// Old app bookmarks can contain private search terms or record identifiers.
const home = import.meta.env.BASE_URL;
if (location.pathname !== home || location.search || location.hash) {
  history.replaceState(null, "", home);
}

createRoot(document.getElementById("root")!).render(<Landing />);
