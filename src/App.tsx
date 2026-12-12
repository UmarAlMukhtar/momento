import { useEffect, useLayoutEffect } from "react";
import { Route, Routes, useLocation, useNavigate } from "react-router-dom";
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
import { safeAddress } from "./lib/urlPrivacy";

/** Remove any query string or content hash that reaches the router. */
function UrlPrivacyBoundary() {
  const location = useLocation();
  const navigate = useNavigate();

  useLayoutEffect(() => {
    const current = `${location.pathname}${location.search}${location.hash}`;
    const safe = safeAddress(location.pathname, location.search, location.hash);
    if (current !== safe) navigate(safe, { replace: true });
  }, [location, navigate]);

  return null;
}

/**
 * Old object/place links carried IDs in the path. Redirect without reading or
 * displaying the identifier, so the stale entry is replaced in the address bar.
 */
function LegacyLibraryRedirect() {
  const navigate = useNavigate();
  useEffect(() => {
    navigate("/library", { replace: true });
  }, [navigate]);
  return null;
}

export function App() {
  return (
    <>
      <UrlPrivacyBoundary />
      <Routes>
        <Route element={<Layout />}>
          <Route path="/" element={<Home />} />
          <Route path="/teach" element={<Teach />} />
          <Route path="/remember" element={<Remember />} />
          <Route path="/recall" element={<Recall />} />
          <Route path="/library" element={<Library />} />
          <Route path="/library/object" element={<ObjectDetail />} />
          <Route path="/library/location" element={<LocationDetail />} />
          <Route path="/library/objects/:objectId" element={<LegacyLibraryRedirect />} />
          <Route path="/library/locations/:locationId" element={<LegacyLibraryRedirect />} />
          <Route path="/library/*" element={<LegacyLibraryRedirect />} />
          <Route path="/privacy" element={<Privacy />} />
          <Route path="/command" element={<Command />} />
          <Route path="*" element={<NotFound />} />
        </Route>
      </Routes>
    </>
  );
}
