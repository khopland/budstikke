import { defineConfig } from "tsdown";

export default defineConfig({
  entry: "src/index.ts",
  platform: "browser",
  format: "esm",
  dts: { sourcemap: true },
  sourcemap: true,
  clean: true,
  minify: false,
  deps: { skipNodeModulesBundle: true },
});
