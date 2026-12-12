import { useEffect, useLayoutEffect, useState } from "react";
import { Navigate, Route, Routes, useLocation, useNavigate } from "react-router-dom";
import { Layout } from "./components/Layout";
import { Home } from "./pages/Home";
import { Landing } from "./pages/Landing";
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

function HomeRoute() {
  const [mobile, setMobile] = useState(() =>
    typeof window === "undefined" ? false : window.matchMedia("(max-width: 899px)").matches,
  );

  useEffect(() => {
    const query = window.matchMedia("(max-width: 899px)");
    const onChange = (event: MediaQueryListEvent) => setMobile(event.matches);
    query.addEventListener("change", onChange);
    return () => query.removeEventListener("change", onChange);
  }, []);

  // Decide before paint so a phone never flashes the desktop product page.
  return mobile ? <Navigate to="/app" replace /> : <Landing />;
}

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

export function App() {
  return (
    <>
      <UrlPrivacyBoundary />
      <Routes>
        <Route path="/" element={<HomeRoute />} />

        <Route path="/app" element={<Layout />}>
          <Route index element={<Home />} />
          <Route path="teach" element={<Teach />} />
          <Route path="remember" element={<Remember />} />
          <Route path="recall" element={<Recall />} />
          <Route path="library" element={<Library />} />
          <Route path="library/object" element={<ObjectDetail />} />
          <Route path="library/location" element={<LocationDetail />} />
          <Route path="library/objects/:objectId" element={<Navigate to="/app/library" replace />} />
          <Route path="library/locations/:locationId" element={<Navigate to="/app/library" replace />} />
          <Route path="library/*" element={<Navigate to="/app/library" replace />} />
          <Route path="privacy" element={<Privacy />} />
          <Route path="command" element={<Command />} />
          <Route path="*" element={<NotFound />} />
        </Route>

        {/* Older top-level routes redirect without carrying content or IDs. */}
        <Route path="/teach" element={<Navigate to="/app/teach" replace />} />
        <Route path="/remember" element={<Navigate to="/app/remember" replace />} />
        <Route path="/recall" element={<Navigate to="/app/recall" replace />} />
        <Route path="/library" element={<Navigate to="/app/library" replace />} />
        <Route path="/library/object" element={<Navigate to="/app/library" replace />} />
        <Route path="/library/location" element={<Navigate to="/app/library" replace />} />
        <Route path="/library/objects/:objectId" element={<Navigate to="/app/library" replace />} />
        <Route path="/library/locations/:locationId" element={<Navigate to="/app/library" replace />} />
        <Route path="/library/*" element={<Navigate to="/app/library" replace />} />
        <Route path="/privacy" element={<Navigate to="/app/privacy" replace />} />
        <Route path="/command" element={<Navigate to="/app/command" replace />} />
        <Route path="*" element={<NotFound />} />
      </Routes>
    </>
  );
}
