# Neutron Counter — copyright and third-party notices

**Neutron Counter** (Android app for a neutron detector with an FTDI USB interface)
Copyright (c) 2022-2026 Arman Kussainov.
Released under the MIT License (see `LICENSE.txt`).

## Third-party components

| Component | Used for | Copyright | License |
|---|---|---|---|
| [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (`usbSerialForAndroid/`, and the example app this program is based on) | USB serial drivers (FTDI, CP210x, CH34x, PL2303, CDC) | (c) 2011-2013 Google Inc.; (c) 2013 Mike Wakerly; individual files: (c) 2014 Andreas Butti, (c) 2020 kai morich | MIT (`LICENSE.txt`) |
| `HexDump.java` (`usbSerialExamples/.../util/`) | sample decoding; **modified**: `returnCounts()` event detection added 2022-2026 by Arman Kussainov | (c) 2006 The Android Open Source Project | Apache License 2.0 |
| [PhotoView](https://github.com/Baseflow/PhotoView) | zoomable waveform plot | (c) 2018 Chris Banes | Apache License 2.0 |
| AndroidX AppCompat, Material Components for Android | UI | (c) Google LLC / The Android Open Source Project | Apache License 2.0 |

Apache License 2.0: https://www.apache.org/licenses/LICENSE-2.0

## How to cite the USB driver library

> Mike Wakerly and contributors, *usb-serial-for-android* (version 3.4.4),
> https://github.com/mik3y/usb-serial-for-android, MIT License.
