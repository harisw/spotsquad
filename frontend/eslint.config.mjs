import { defineConfig, globalIgnores } from "eslint/config";
import nextVitals from "eslint-config-next/core-web-vitals";
import nextTs from "eslint-config-next/typescript";

const eslintConfig = defineConfig([
  ...nextVitals,
  ...nextTs,
  // Folder boundaries: the frontend's version of the backend's ArchitectureTest.
  {
    files: ["src/**/*.{ts,tsx}"],
    rules: {
      "import/no-restricted-paths": [
        "error",
        {
          zones: [
            {
              target: "./src/features",
              from: "./src/app",
              message: "Routes compose features; a feature never reaches back into a route.",
            },
            {
              target: "./src/shared",
              from: ["./src/features", "./src/app"],
              message: "shared/ is the bottom layer: it may not know about features or routes.",
            },
            {
              target: "./src/features/lobby",
              from: "./src/features/game",
              message: "Features are independent. The lobby moves to a room by URL.",
            },
            {
              target: "./src/features/game",
              from: "./src/features/lobby",
              message: "Features are independent. The lobby moves to a room by URL.",
            },
          ],
        },
      ],
    },
  },
  // The model is pure TypeScript: a reducer and types, testable without a browser.
  {
    files: ["src/features/*/model/**/*.{ts,tsx}"],
    rules: {
      "no-restricted-imports": [
        "error",
        {
          patterns: [
            {
              group: ["react", "react/*", "react-dom", "react-dom/*", "next", "next/*"],
              message: "model/ is pure TypeScript: no React or Next.js.",
            },
            {
              group: ["**/connection", "**/connection/**", "**/scene", "**/scene/**"],
              message: "model/ is the core of the feature: connection/ and scene/ depend on it, not the other way round.",
            },
          ],
        },
      ],
    },
  },
  // Override default ignores of eslint-config-next.
  globalIgnores([
    // Default ignores of eslint-config-next:
    ".next/**",
    "out/**",
    "build/**",
    "next-env.d.ts",
    // Generated from the backend contracts: fix the generator, not the output.
    "src/contracts/**",
  ]),
]);

export default eslintConfig;
