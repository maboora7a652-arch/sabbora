# Calculator

This is [Calcios](https://github.com/revolover00/calcios) by revolover00 (MIT, see [LICENSE](LICENSE)), changed for Sabbora. Its own description is in [README.calcios.md](README.calcios.md); the pictures that it mentions are not here.

Both apps show `page/calculator.html`: one file with everything in it, built from `src/`. The tablet app opens it from its assets, the laptop app in a window of Chrome or Edge.

## What was changed

- `src/core/problem.ts` is new: it turns LaTeX that was read from handwriting into a sum, an equation or a set of equations.
- `src/core/latex.ts` is the part of the original's `visionScan.ts` that tidies LaTeX. The camera button and the online scanner are gone.
- `src/host.ts` is new: `window.sabboraSolve(lines)` is called by the app, and `window.SabboraHost.tell(json)` tells it the answer.
- `src/App.tsx` and `src/components/CalculatorHardware.tsx`: grows with its window, puts its halves side by side in a wide one, answers a touch at once, and takes a touch that flickers for one.
- `index.html` forbids the page to load or send anything.

## Build and test

```powershell
npm ci
$env:NODE_OPTIONS = '--no-experimental-webstorage'; npx vitest run
npm run build
Copy-Item dist\index.html page\calculator.html
```
