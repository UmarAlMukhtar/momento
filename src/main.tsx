import React from "react";
import ReactDOM from "react-dom/client";
import { BrowserRouter } from "react-router-dom";
import { App } from "./App";
import { MemoryProvider } from "./state/MemoryProvider";
import { scrubLegacyAddressBar } from "./lib/urlPrivacy";
import "./index.css";

// Must run before BrowserRouter reads the location. Old `?q=…`, `?objectName=…`
// and `/library/objects/:id` addresses are replaced without inspecting or
// echoing their contents. The initial document request has already reached the
// host by this point; that limitation is documented in the Privacy Centre.
scrubLegacyAddressBar();

ReactDOM.createRoot(document.getElementById("root") as HTMLElement).render(
  <React.StrictMode>
    <BrowserRouter>
      <MemoryProvider>
        <App />
      </MemoryProvider>
    </BrowserRouter>
  </React.StrictMode>,
);
