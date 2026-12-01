import { defineConfig } from "@playwright/test";
export default defineConfig({
  testDir: "./tests", testMatch: ["question-verification.spec.js", "delayed-recall.spec.js", "album-upload.spec.js"], workers: 1, timeout: 30000,
  use: { baseURL: "http://localhost:5173", browserName: "chromium", trace: "off" },
  webServer: { command: "npm run preview", url: "http://localhost:5173", reuseExistingServer: false, timeout: 60000 },
});
