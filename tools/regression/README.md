# Regression set

The same test drives on every update, on both phones, so a feature that worked once can't quietly break.

```bash
tools/regression/run.sh --build          # build both apps, run the core tests, then all drives on both phones
tools/regression/run.sh                  # drives only, with the apps already built by --build
tools/regression/run.sh --only town,a9 --ios-only
```

It runs on a Mac with Xcode, xcodegen and the Android SDK:

- iPhone: the simulator called `KiteTest` (another one with `KITE_SIM=Name`).
- Android: the emulator `kite` (another one with `KITE_AVD=name`). It starts the emulator headless if it isn't running.

Everything is silent. Kite's `-demo` launches never play sound, and the script never touches the Mac's volume or network. Waze stays off: no drive passes the `:waze` flag.

## The drives

| Name | Demo step | Language | What it checks |
|---|---|---|---|
| town | `long:town` | English | UK town commute: yards, roundabouts, arrival |
| m27 | `long:m27` | English | UK motorway: junctions, lanes, cameras |
| offroute | `long:town:off` | English | Leaves the route halfway: rerouting |
| paris | `long:paris:km` | French | Paris in French: voice and cards, clean-air zone |
| berlin | `long:berlin:km` | German | Berlin in German: Umweltzone |
| madrida6 | `long:madrida6:km` | Spanish | Spain's official cameras (DGT), exit cards |
| a9 | `long:a9:km` | German | A9 north of Munich: the German no-limit sign |
| versailles-card | `card:versailles:km` | French | Route sheet only: Paris zone notes (asked up to 3 times) |

To add a drive, add a line to `SET` in `run.sh`. The drive itself goes in `longDrives` in `DemoScript.kt`.

## What it saves

Everything goes in `build/regression/<commit>-<date>/`, which git ignores:

- `ios/` and `android/`: a screenshot every 2 minutes and at the end. Route-sheet runs also get screenshots at 40 s, 100 s and 160 s.
- `<drive>.trace`: everything Kite showed and said (KiteTrace and KiteVoice).
- `summary.txt`: each drive's route, plus its road-data and zone lines.
- `FLAGS.txt`: everything that went wrong. The script exits with 1 if anything is in it.

## What gets flagged

- **Crashes.** On iPhone, a new crash report in `~/Library/Logs/DiagnosticReports`, or Kite quitting during a drive. On Android, an `AndroidRuntime` error, or Kite quitting.
- **"no route",** or a drive missing from the build.
- **No arrival** within the time limit, for the drives that should arrive.
- **English left over** in a non-English run's spoken lines, for example "Turn left", "Continue", "Head", "toward", "Then", "In 200 meters" or "Reopens".
- **Failed steps:** build, core-test or install failures.

Zone notes and the no-limit sign rely on the public Overpass servers. When none answers, the trace says so ("no answer from the map servers", "N stretches unanswered"). Read those lines before calling a missing note a bug.
