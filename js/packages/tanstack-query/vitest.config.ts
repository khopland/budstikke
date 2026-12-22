import { defineConfig } from "vitest/config";

// Runs every test twice: on the newest TanStack Query in the lockfile, and on the oldest one the
// peer range in ../../pnpm-workspace.yaml promises.
export default defineConfig({
  test: {
    projects: [
      { test: { name: "newest" } },
      {
        resolve: { alias: { "@tanstack/query-core": "query-core-oldest" } },
        test: { name: "oldest" },
      },
    ],
  },
});
