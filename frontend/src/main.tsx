import React from "react";
import ReactDOM from "react-dom/client";
import { BrowserRouter, Routes, Route } from "react-router-dom";
import App from "./App";
import { AdminApp } from "./admin/AdminApp";
import "@fontsource-variable/space-grotesk";
import "@fontsource/ibm-plex-mono/400.css";
import "@fontsource/ibm-plex-mono/500.css";
import "@fontsource/ibm-plex-mono/600.css";
import "./styles.css";
import { ThemeProvider } from "./theme";
import { UnitsProvider } from "./units";

if (import.meta.env.PROD && "serviceWorker" in navigator) {
  window.addEventListener("load", () => {
    navigator.serviceWorker.register("/sw.js").catch((e) => console.warn("Page shell will not be saved:", e));
  });
}

ReactDOM.createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <ThemeProvider>
      <UnitsProvider>
        <BrowserRouter>
          <Routes>
            {/* Password-gated ops console, separate from the athlete app (bean gfb3). */}
            <Route path="/admin/*" element={<AdminApp />} />
            <Route path="/*" element={<App />} />
          </Routes>
        </BrowserRouter>
      </UnitsProvider>
    </ThemeProvider>
  </React.StrictMode>
);
