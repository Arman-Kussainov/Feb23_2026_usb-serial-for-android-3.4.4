/*
 * Neutron Counter - Android app for a neutron detector with an FTDI USB interface.
 * Copyright (c) 2022-2026 Arman Kussainov
 *
 * Based on the example app of usb-serial-for-android
 * (https://github.com/mik3y/usb-serial-for-android):
 *   Copyright (c) 2011-2013 Google Inc.
 *   Copyright (c) 2013 Mike Wakerly
 *
 * Licensed under the MIT License, see LICENSE.txt in the project root.
 */

package com.hoho.android.usbserial.examples;

import com.hoho.android.usbserial.driver.CdcAcmSerialDriver;
import com.hoho.android.usbserial.driver.ProbeTable;
import com.hoho.android.usbserial.driver.UsbSerialProber;

/**
 * add devices here, that are not known to DefaultProber
 *
 * if the App should auto start for these devices, also
 * add IDs to app/src/main/res/xml/device_filter.xml
 */
class CustomProber {

    static UsbSerialProber getCustomProber() {
        ProbeTable customTable = new ProbeTable();
        customTable.addProduct(0x16d0, 0x087e, CdcAcmSerialDriver.class); // e.g. Digispark CDC
        return new UsbSerialProber(customTable);
    }

}
