# Neutron Counter — notes

## Session

A session starts when the app opens and at every SAVE & RESTART.
LNL and Baseline mode are applied only at the start of a session (SAVE & RESTART; they
are part of the file names); pausing / reconnecting continues the same session.
**Range** and **spectrum channels** are buttons in the plot title rows (tap = next preset), applied immediately.

- **Baseline (auto, default)** — Baseline field empty. During the first 10 s of the session
  the app collects all samples of *quiet* packets (no event; the packet right after an event
  is skipped because it may hold a pulse tail) into a histogram and takes the **median**.
  The value is then **frozen for the whole session**.
  If no quiet data arrived in 10 s, the default 500 is used (`BLdef500` in file names).
- **Baseline (manual)** — type a number into the Baseline field; it is used as is.
- **LNL** — fixed number, trigger threshold (normal mode): an event is a minimum below LNL
  followed by non-decreasing samples, 3 in total including the minimum (`HexDump.returnCounts`).
  It is not tied to Baseline.
- **ZERO-mode trigger** (since 26.11.2026): a frame is an event frame if it contains **any**
  sample ≤ Zero level. One event per run of such samples; a new event only after the signal
  rose above the Zero level. A run that continues from the previous frame (frame ended ≤ Zero,
  next one starts ≤ Zero) is not a new event. Before, ZERO mode used the LNL rule with
  LNL = Zero level, which needed 3 samples at zero and missed shallow clipped pulses.
- During the 10 s measurement events are **not** counted (N / count rate), **not** added to
  the spectrum, and **waveforms are not recorded** (the first seconds of a session are
  usually unstable). Everything starts when the baseline is frozen.

## Count rate

Sliding window (since 24.11.2026):

- **rate = N_win / t_win ± √N_win / t_win**, updated every second, where the window is the
  **last Range minutes** (2 / 10 / 30 / 60; less at the start of counting).
  - Events = those that passed the filter: events by **LNL**; in ZERO mode only near-zero
    pulses (the same ones that are recorded and drawn). Tail packets are not counted.
  - Time = wall-clock time while the instrument is connected (a pause is not counted).
  - Counting starts when the baseline is frozen (~10 s into the session), together with
    waveform recording; it resets with SAVE & RESTART / ZERO ON/OFF.
- Header: window rate ± error and `N = N_win / Range`. Info line: session totals
  (total N, total t) — total N / total t is the mean over the whole session.
- **Plot "Count rate vs time"**: the window rate every second, **scrolling**, showing the
  last Range minutes. Y scale = highest visible value / 0.8.
  In the first seconds the value jumps (few events), then settles.
- **Frames** no longer affects the count rate; it only sets how many pulses the waveform
  plot shows before it clears.

## Files (`Documents/NeutronMonitor`)

Since 25.11.2026 the app writes **only**:

- `Waveforms_*.csv` — raw packets (logging always on), from the moment the baseline is
  frozen, e.g. `Waveforms_173312_22112026_UTC_LNL509_BLauto512.csv` (`_ZEROle5` in ZERO mode).
- `Screen_*.png` — screenshot of the app screen, saved by **SAVE & RESTART** (the finished session, before the plots are cleared);
  re-rendered at 2× (1440×2880 on the Meizu), without the phone's status bar.

`Data_*.txt` and `Spectrum_*.txt/.png` are **no longer written** (older ones on the phone are
from earlier versions). The spectrum and the count rate are only shown on screen.

## Ending a measurement

- **Simple exit** (Home / Back / unplugging the instrument) closes `Waveforms` correctly;
  the buffer is written to disk.
- **SAVE & RESTART** closes the waveform file and starts a new session (a new file appears
  ~10 s later, when the baseline is frozen). It first applies and checks the values in ⚙;
  with an invalid value nothing happens ("INVALID INPUT").
- **FREEZE / UNFREEZE** only stops / resumes drawing of the waveform plot;
  counting and recording continue.

## Spectrum (since 24.11.2026)

- **Amplitude = recovery peak − Baseline.** The recovery peak = max of the event packet
  **and the next packet** (the peak often falls into the next packet); the amplitude is
  added when that next packet arrives.
- Collected at 1 ADC count per bin. Clipped peaks give amplitude `1023 − Baseline`
  (512 for Baseline 511).
- **Display: channels button** above the spectrum (512 / 256 / 128 / 64 / 32, tap = next), applied immediately.
  The range 0…511 ADC is merged into N channels of 512/N ADC each; amplitudes ≥ 511
  (clipped peaks) go into the **last** channel. Display only, data are not changed.
- Only with the frozen baseline; all events by LNL (in ZERO mode LNL = Zero level).
- Display only (no spectrum files since 25.11.2026).

## Known limitations

- **Spectrum: one amplitude per event packet.** A packet holds 31 ADC samples (62 bytes).
  If two pulses land in the same packet (or in the packet and the next one), only one
  amplitude goes into the spectrum, while all events are counted in N.
  Fine for low-rate (background) measurements; it undercounts the spectrum at high rates.
- **Spectrum: pulses whose peak stays below Baseline are dropped** (amplitude < 0).

## Waveform plot

- **Frames = pulses per screen** (⚙, default 10, range 1…16). Each pulse gets a slot of
  `width / Frames` holding **two packets**: the event packet (blue / orange) and the
  **next packet as a grey dashed continuation** — the packet used for the recovery peak
  of the spectrum. The 62 points are spread over the slot, so fewer Frames = wider pulses.
  Display only (count rate, N, files are not affected). Applied on SAVE & RESTART and on
  return from a pause.
- If the next packet itself has an event, it is shown grey as the continuation AND as a
  new pulse in the next slot.
- The waveform plot is cleared when **Frames pulses are drawn OR Range time has passed**
  since the last clear (whichever comes first). Not while FREEZE is on.
- Guide lines: **LNL** dashed grey, **Baseline** solid green, each with its value at the
  right end (`LNL 509`, `BL 511`; the upper line's label above it, the lower one's below).
  Before the baseline is frozen the plot shows "Baseline: measuring…"; at the freeze the
  plot is cleared once and redrawn with the Baseline line. Redrawn whenever the plot clears.

## Screen layout (25.11.2026)

- Header: `NEUTRON COUNTER · session hh:mm:ss UTC`, device name, window rate ± error,
  `N = events / Range`.
- Bottom: only the status log (last 2 messages). The former info block (Baseline, LNL,
  session time, total N, t) is removed; Baseline / LNL are on the waveform plot.
- "Waveform window complete" messages are no longer printed.
- Event packets alternate blue / orange. Only event packets are drawn.
- Tail packets (after a zero hit) are **not drawn**; they are only recorded to the CSV
  for pulse-shape reconstruction.

## Waveform logging

- **Logging is always on** (the LOG button was removed 25.11.2026); recording starts when the baseline is frozen (~10 s into the session).
- **ZERO ON** sets display Min = 0, Max = 1023, LNL = Zero level and restarts the session
  (like SAVE & RESTART), so N, count speed and recording all refer to clipped pulses.
  **ZERO OFF** resets Min / Max / LNL to the defaults (250 / 600 / 509) and restarts again.
  With ZERO off everything can be set manually as before. If other ⚙ values are invalid,
  nothing changes ("INVALID INPUT"). LNL may be below the display Min (only 0 ≤ LNL ≤ Max).
- **ZERO mode** (button ZERO OFF / ZERO ON): only event packets (any sample `<= Zero level`,
  see ZERO-mode trigger above) are recorded, plus the next packet (tail) of each.
  Zero level is set in ⚙ ("Zero ≤", default 5 ADC; 0 = only pulses that really hit zero)
  and is read when ZERO is switched on (to change it: switch OFF, edit, switch ON).
  Files: `Waveforms_<time>_LNL…_BL…_ZEROle5.csv`. Switching the mode closes the current
  waveform file and the next one opens with the matching name, so modes never mix in a file.
  The waveform plot then also shows only these pulses (tails are not drawn).
- Rows are buffered and flushed to disk once per second (up to 1 s may be lost on a crash).
- Every packet that contains an event is written to `Waveforms_*.csv`.
- If any sample in an event packet is `<= 0` (saturated pulse), the **next** packet is written too,
  even without an event, to keep the pulse tail.
- The zero check runs only on packets counted as events.

## Buttons (25.11.2026)

- Above the waveform plot: **FREEZE / UNFREEZE**; the title shows **USB packets per second**
  (`Signal waveform · 320 pkt/s`, red `NO DATA` if connected but nothing arrives).
- Above the count-rate plot: **Range** (2 / 10 / 30 / 60 min, tap = next).
- Above the spectrum: **channels** (512 / 256 / 128 / 64 / 32, tap = next).
- Bottom bar: **⚙ SET**, **SAVE & RESTART**, **ZERO** (SAVE & RESTART also saves a screenshot).
