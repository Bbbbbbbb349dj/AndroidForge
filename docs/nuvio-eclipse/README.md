# Nuvio Eclipse design handoff

Start with [IMPLEMENTATION.md](IMPLEMENTATION.md). Open [preview.html](preview.html) in a local browser (not GitHub's text viewer). The preview contains 23 screen destinations and two additional Statistics views. The original PNG captures could not be transferred through the text-file connector; reproduce the 25 screen references locally with the included script.

From this directory:

```sh
npm install --no-save --package-lock=false playwright
npx playwright install chromium
node render-screens.mjs
```

On Linux, Chromium may also require its system dependencies. These commands are for the design reference only; do not add Playwright to the Android application or its build dependencies. The script renders the standalone prototype, not the installed APK. Use the existing Android source as the implementation base. Do not ship sample content, statistics, or an HTML WebView.

The design branch is based on `arena/3ce57ebf-androidforge`; do not replace the active Arena branch with this branch. Copy or read the handoff folder as needed.
