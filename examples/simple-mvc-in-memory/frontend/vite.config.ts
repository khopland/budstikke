import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import { fileURLToPath, URL } from "node:url";

export default defineConfig({
  plugins: [react()],
  resolve: {
    alias: {
      "@khopland/budstikke": fileURLToPath(
        new URL("../../../js/packages/core/src/index.ts", import.meta.url),
      ),
      "@khopland/budstikke-tanstack": fileURLToPath(
        new URL("../../../js/packages/tanstack-query/src/index.ts", import.meta.url),
      ),
    },
  },
  server: {
    proxy: {
      "/api": "http://localhost:8080",
      "/budstikke": "http://localhost:8080",
    },
  },
});

