import { Route, Routes } from "react-router-dom";
import { Layout } from "./components/Layout";
import { Home } from "./pages/Home";
import { Teach } from "./pages/Teach";
import { Remember } from "./pages/Remember";
import { Recall } from "./pages/Recall";
import { Library } from "./pages/Library";
import { ObjectDetail } from "./pages/ObjectDetail";
import { LocationDetail } from "./pages/LocationDetail";
import { Privacy } from "./pages/Privacy";
import { Command } from "./pages/Command";
import { NotFound } from "./pages/NotFound";

export function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route path="/" element={<Home />} />
        <Route path="/teach" element={<Teach />} />
        <Route path="/remember" element={<Remember />} />
        <Route path="/recall" element={<Recall />} />
        <Route path="/library" element={<Library />} />
        <Route path="/library/locations/:locationId" element={<LocationDetail />} />
        <Route path="/library/objects/:objectId" element={<ObjectDetail />} />
        <Route path="/privacy" element={<Privacy />} />
        <Route path="/command" element={<Command />} />
        <Route path="*" element={<NotFound />} />
      </Route>
    </Routes>
  );
}
