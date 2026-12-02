// Headless Chromium that also runs inside a container with no user namespaces, and the workspace's own
// sources served to the tests (the conformance suite reads index.html, workspace.css and the Kotlin
// that generates markup). CHROME_BIN selects the binary.
const fs = require("fs");
const path = require("path");
const project = path.resolve(__dirname, "../../../..");
const source = path.join(project, "src", "jsMain");

// Karma cannot list a directory, so the Kotlin file names travel as a manifest written next to this config.
const kotlin = [];
(function walk(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walk(full);
    else if (entry.name.endsWith(".kt")) kotlin.push(path.relative(source, full).split(path.sep).join("/"));
  }
})(path.join(source, "kotlin"));
const resources = fs.readdirSync(path.join(source, "resources")).map((name) => "resources/" + name);
const manifest = path.join(__dirname, "workspace-sources.json");
fs.writeFileSync(manifest, JSON.stringify(kotlin.concat(resources)));

config.set({
  browsers: ["ChromeHeadlessNoSandbox"],
  customLaunchers: {
    ChromeHeadlessNoSandbox: {
      base: "ChromeHeadless",
      flags: ["--no-sandbox", "--disable-gpu", "--disable-dev-shm-usage"]
    }
  },
  client: Object.assign({}, config.client, { mocha: Object.assign({}, (config.client || {}).mocha, { timeout: 30000 }) }),
  proxies: Object.assign({}, config.proxies, {
    "/workspace-source/": "/absolute" + source + "/",
    "/workspace-sources.json": "/absolute" + manifest
  })
});
config.files = (config.files || []).concat([
  { pattern: source + "/resources/*", included: false, served: true, watched: false },
  { pattern: source + "/kotlin/**/*.kt", included: false, served: true, watched: false },
  { pattern: manifest, included: false, served: true, watched: false }
]);
