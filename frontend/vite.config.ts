import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Dev server proxies /api to the Quarkus backend so the frontend can use
// same-origin relative URLs in both dev and production.
export default defineConfig({
  plugins: [react()],
  build: {
    // Small fonts inlined as data: URLs would be blocked by the CSP (ADR 0077).
    assetsInlineLimit: (file) => (/\.woff2?$/.test(file) ? false : undefined),
  },
  server: {
    port: 5173,
    proxy: {
      "/api": "http://localhost:8080",
    },
  },
});
