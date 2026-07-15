import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import { fileURLToPath, URL } from "node:url";

export default defineConfig({
  plugins: [react()],
  // The published packages resolve through dist/. During local development we
  // intentionally use their sources so a clean checkout does not need a build first.
  resolve: {
    alias: {
      "@khopland/sse-query-bridge": fileURLToPath(
        new URL("../../../js/packages/core/src/index.ts", import.meta.url),
      ),
      "@khopland/sse-query-bridge-tanstack": fileURLToPath(
        new URL("../../../js/packages/tanstack-query/src/index.ts", import.meta.url),
      ),
    },
  },
  server: {
    proxy: {
      "/server-1": {
        target: "http://localhost:8080",
        rewrite: (path) => path.replace(/^\/server-1/, ""),
      },
      "/server-2": {
        target: "http://localhost:8081",
        rewrite: (path) => path.replace(/^\/server-2/, ""),
      },
    },
  },
});
