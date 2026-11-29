# Neutron Counter

Android application for the readout of a ³He neutron counter (SNC-18 tube, amplifier and
ADC board with an FTDI FT245R USB interface) by a smartphone, with event counting,
pulse-height analysis and waveform recording.

This code accompanies the paper *Restoring ADC-clipped ³He counter pulses: spectroscopy
with a smartphone readout* (A. S. Kussainov et al., 2026). The version used in the paper is
tagged **[v3.0](../../tree/v3.0)**.

## What it does

- Reads the ADC stream over USB OTG (31-sample frames, 10-bit ADC).
- Measures the baseline automatically (median of quiet samples, frozen per session).
- Counts events: normal mode (minimum below the lower noise level LNL + three non-decreasing
  samples) or ZERO mode (any sample at or below the zero level; one event per clipped pulse).
- Shows the count rate over a sliding window of 2–60 min with its Poisson error.
- Builds an on-device spectrum of the overshoot height above the baseline.
- Records every event frame and the following frame to a CSV file with UTC time stamps, for
  the offline reconstruction of clipped pulses.

## Documentation

- [docs/Neutron_Counter_v3.0_software_description.docx](docs/Neutron_Counter_v3.0_software_description.docx) —
  full description: data stream, algorithms, interface, code structure.
- [NOTES_NeutronCounter.md](NOTES_NeutronCounter.md) — working notes on behaviour and file formats.

## Build and install

Android Studio or the command line (Gradle 7.6, Android Gradle Plugin 7.4.1, JDK 11, e.g. the
one bundled with Android Studio):

```
./gradlew :usbSerialExamples:assembleDebug
adb install -r usbSerialExamples/build/outputs/apk/debug/usbSerialExamples-debug.apk
```

Minimum Android 5.0 (API 21). Tested on a Meizu M8c (Android 7.1.2).

## Project layout

- `usbSerialExamples/` — the application (`TerminalFragment` holds the measurement logic).
- `usbSerialForAndroid/` — the unmodified usb-serial-for-android 3.4.4 library.

## How to cite

> A. S. Kussainov, "Neutron Counter: Android application for 3He neutron counter readout and
> pulse-height analysis," version 3.0. GitHub, 2026. [Online]. Available:
> https://github.com/Arman-Kussainov/Feb23_2026_usb-serial-for-android-3.4.4/tree/v3.0

## License and credits

© 2022–2026 Arman Kussainov, MIT License (see [LICENSE.txt](LICENSE.txt)).

Built on [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android)
(© 2011–2013 Google Inc., © 2013 Mike Wakerly and contributors, MIT); its original README is in
[docs/README_usb-serial-for-android.md](docs/README_usb-serial-for-android.md). Other
third-party components are listed in [NOTICE.md](NOTICE.md).
