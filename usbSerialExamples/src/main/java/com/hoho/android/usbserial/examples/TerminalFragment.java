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

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static java.lang.Math.round;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.method.ScrollingMovementMethod;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;
import com.hoho.android.usbserial.util.HexDump;
import com.hoho.android.usbserial.util.SerialInputOutputManager;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.Writer;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import android.media.MediaScannerConnection;

import com.github.chrisbanes.photoview.PhotoView;
public class TerminalFragment extends Fragment implements SerialInputOutputManager.Listener {

    // Cached View References (Eliminates repeated findViewById lookups)
    private PhotoView localView;
    private ImageView neutronView;
    private ImageView mcaView;
    private TextView countsView;
    // 22.11.2026 new light UI: header and axis labels
    private TextView sessionCountsView, connStatusView;
    private TextView axisSigMax, axisSigMin, axisRateMax, axisRateRange, axisMcaMax;
    private TextView speedUnitsView, headerTitle;
    private static final int[] RANGE_PRESETS = {2, 10, 30, 60};            // minutes
    private static final int[] CHANNEL_PRESETS = {512, 256, 128, 64, 32};  // spectrum channels
    private long session_events = 0;

    // ---- 22.11.2026 session state ----
    private String sessionStamp = "";            // session start, used in all file names
    private volatile String sessionSuffix = "";  // "_LNL509_BLauto512", set when baseline is frozen
    private long lastUiMs = 0;

    // ---- auto baseline: median of quiet samples, measured once per session, then frozen ----
    private static final long BASELINE_MEASURE_MS = 10000;
    private final int[] baseHist = new int[4096];   // 10- or 12-bit ADC
    private long baseTotal = 0;
    private long measureStartMs = 0;
    private boolean baselineFrozen = false;
    private boolean baselineManual = false;      // Baseline field not empty -> manual value
    private int baselineManualVal = 500;
    private boolean skipNextQuiet = false;       // packet right after an event may hold a pulse tail
    private String baselineFrozenAt = "";

    // ---- 24.11.2026 count rate = N / t (running mean), scrolling plot ----
    // N = events that passed the filter (LNL; in ZERO mode near-zero pulses) since counting
    // started (baseline frozen); t = wall-clock time while connected since then.
    private long accEvents = 0;
    private int pendingPeak = -1;   // max of the last event packet, waiting for the next packet
    // 24.11.2026 spectrum display: ADC range shown and number of merged channels (⚙)
    private static final int SPECTRUM_ADC = 512;
    private int spectrumChannels = 512;
    private TextView axisMcaRight;
    private long countAccMs = 0;          // finished connected segments
    private long countSegStartMs = 0;     // current connected segment start (0 = not running)
    private static final int HIST_CAP = 3600;          // 1 value per second, up to 60 min
    private final float[] rateHist = new float[HIST_CAP];
    private int histHead = 0, histCount = 0;
    // 24.11.2026 sliding window: accepted events and duration of every 1-s tick
    private final int[] secEvents = new int[HIST_CAP];
    private final int[] secMs = new int[HIST_CAP];
    private int secHead = 0, secCount = 0;
    private long lastTickEvents = 0, lastTickMs = 0;
    private long winEvents = 0;      // events in the last Range minutes
    private double winSec = 0;       // duration of that window, s
    private final float[] ratePts = new float[4 * HIST_CAP + 8];
    private final Runnable rateTick = new Runnable() {
        @Override public void run() {
            onRateTick();
            mainLooper.postDelayed(this, 1000);
        }
    };
    private boolean mcaDirty = false;

    // 22.11.2026 light "print" palette
    private static final int PLOT_BG = Color.WHITE;
    private static final int PLOT_GRID = 0xFFE3E3E3;
    private static final int SIGNAL_A = 0xFF1F4E9C;   // blue
    private static final int SIGNAL_B = 0xFFD55E00;   // orange
    private static final int RATE_COLOR = 0xFF1F4E9C;
    private static final int MCA_COLOR = 0xFFD55E00;
    private static final int NOISE_COLOR = 0xFF888888;

    // Reusable Graphics Objects (Eliminates heap allocation & GC pressure)
    private final android.graphics.Paint linePaint = new android.graphics.Paint();
    private final android.graphics.Paint markerPaint = new android.graphics.Paint();
    private final android.graphics.Path linePath = new android.graphics.Path();
    private final android.graphics.Paint gridPaint = new android.graphics.Paint();
    private final android.graphics.Paint noisePaint = new android.graphics.Paint();
    private final android.graphics.Paint baselinePaint = new android.graphics.Paint();
    private final android.graphics.Paint contPaint = new android.graphics.Paint();
    private final android.graphics.Paint guideLabelPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Paint labelBgPaint = new android.graphics.Paint();
    private final android.graphics.Paint contMarkerPaint = new android.graphics.Paint();
    private final android.graphics.Paint timelinePaint = new android.graphics.Paint();
    private final android.graphics.Paint mcaPaint = new android.graphics.Paint();


    private boolean isDrawingPaused = false;

    // Add this field to track whether waveform logging is active:
    private boolean isLoggingWaveforms = true;   // 23.11.2026: LOG ON by default
    // 24.11.2026 ZERO mode: record only pulses reaching zero / near zero (min <= zeroLevel)
    private boolean zeroOnly = false;
    private int zeroLevel = 5;
    private boolean lastRestartOk = false;    // result of the last SAVE & RESTART
    private boolean restartFromZero = false;  // SAVE & RESTART triggered by the ZERO button
    // default settings: used at start-up and restored by ZERO OFF
    private static final int DEF_MIN = 250, DEF_MAX = 600, DEF_LNL = 509;
    private static final int DEF_FRAMES = 10, MAX_FRAMES = 16;   // pulses per waveform screen
    private boolean captureNextBuffer = false;
    private final ExecutorService diskExecutor = Executors.newSingleThreadExecutor();

    // Add this field for the MCA spectrum bins:
    private final int[] mca_bins = new int[1024];

    private static final String METAG = "CCCP";
    private static final String INTENT_ACTION_GRANT_USB = BuildConfig.APPLICATION_ID + ".GRANT_USB";
    private static final int WRITE_WAIT_MILLIS = 2000;
    private static final int READ_WAIT_MILLIS = 2000;
    private final BroadcastReceiver broadcastReceiver;
    private final Handler mainLooper;
    int height = Resources.getSystem().getDisplayMetrics().heightPixels;
    int width = Resources.getSystem().getDisplayMetrics().widthPixels;
    // observation time in seconds
    int time_range = 2; // in minutes

    // space allotted for the registered signal
    // 22.11.2026: heights re-balanced for the new layout (settings moved to a panel)
    int window_height = (int) (0.28 * (double) height);
    int neutron_window_height = (int) (0.15 * (double) height);
    Bitmap mybitmap = Bitmap.createBitmap(width, window_height, Bitmap.Config.ARGB_8888);
    Bitmap TimeBitmap = Bitmap.createBitmap(width, neutron_window_height, Bitmap.Config.ARGB_8888);

    // Create the MCA graph bitmap matching the screen width
    Bitmap McaBitmap = Bitmap.createBitmap(width, neutron_window_height, Bitmap.Config.ARGB_8888);

    // 22.11.2026: one Canvas per bitmap, created once (replaces per-pixel setPixel drawing)
    private final android.graphics.Canvas sigCanvas = new android.graphics.Canvas(mybitmap);
    private final android.graphics.Canvas timeCanvas = new android.graphics.Canvas(TimeBitmap);
    private final android.graphics.Canvas mcaCanvas = new android.graphics.Canvas(McaBitmap);
    // reusable buffers: timeline line segments and parsed ADC samples of one USB packet
    private final float[] timelinePts = new float[8 * width + 8];
    private int[] samples = new int[64];

    int frame_count = 0;
    int color_switch = 0;
    long time_start = 0, time_passed = 0;
    int events_counter = 0;

    double count_speed = 0;
    int low_noise=509;
    // int high_noise=513;

    // Add this field to store the committed baseline parameter:
    int baseline_val = 500;

    // data range to display
    double min, max;
    double resolution;
    // scaling for speed count
    //double scaling = 20d;


    // how thick should be data point displayed
    //int half_width_y, half_width_x, thk=0;
    private static final int HALF_WIDTH = 0;
    //private static final int FIXED_MAX_FRAMES = 11;
    int max_frames;
    int data_points;
    int frame_width;
    //int max_frames;
    private int deviceId, portNum, baudRate;
    private boolean withIoManager;
    private TextView receiveText;
    //private ControlLines controlLines;
    private SerialInputOutputManager usbIoManager;
    private UsbSerialPort usbSerialPort;
    private UsbPermission usbPermission = UsbPermission.Unknown;
    private boolean connected = false;

    File CountsData;

    // Add these fields to manage the raw waveform file session:
    private File WaveformsDataFile;
    private Writer waveforms_writer;          // 22.11.2026 buffered
    private long lastWaveFlush = 0;

    long current_Time_Millis;
    // 15.04.2026
    SimpleDateFormat sdf = new SimpleDateFormat("yyyy MM dd HH mm ss", java.util.Locale.US);
    SimpleDateFormat stamp = new SimpleDateFormat("HHmmss_ddMMyyyy'_UTC'");

    private final SimpleDateFormat logTimeFormat = new SimpleDateFormat("HH:mm:ss", java.util.Locale.US);
    // 22.11.2026: SimpleDateFormat is not thread-safe -> separate copies for the disk thread
    private final SimpleDateFormat sdfDisk = new SimpleDateFormat("yyyy MM dd HH mm ss", java.util.Locale.US);
    private final SimpleDateFormat stampDisk = new SimpleDateFormat("HHmmss_ddMMyyyy'_UTC'", java.util.Locale.US);


    public TerminalFragment() {
        broadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (INTENT_ACTION_GRANT_USB.equals(intent.getAction())) {
                    usbPermission = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                            ? UsbPermission.Granted : UsbPermission.Denied;
                    connect();
                }
            }
        };
        mainLooper = new Handler(Looper.getMainLooper());
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(true);
        setRetainInstance(true);
        deviceId = getArguments().getInt("device");
        portNum = getArguments().getInt("port");
        baudRate = getArguments().getInt("baud");
        withIoManager = getArguments().getBoolean("withIoManager");
        // 15.04.2026 Force UTC at the start
        sdf.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        stamp.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        logTimeFormat.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        sdfDisk.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        stampDisk.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        // PUBLIC STORAGE FIX (Visible in File Manager)
        try {
            // Get the public Documents folder
            File publicDocuments = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
            CountsData = new File(publicDocuments, "NeutronMonitor");

            if (!CountsData.exists()) {
                CountsData.mkdirs();
            }
            // 22.11.2026: the Data file is created when the baseline is frozen
            // (its name carries LNL and Baseline), see freezeBaseline()

        } catch (Exception e) {
            e.printStackTrace();
            // Fallback: If public storage fails, go back to the hidden one so the app doesn't crash
            CountsData = new File(requireContext().getExternalFilesDir(null), "NeutronMonitor");
            CountsData.mkdirs();
        }
        startSession(System.currentTimeMillis());
    }


    // Android 12+: FLAG_MUTABLE so the system can add EXTRA_PERMISSION_GRANTED to the intent.
    // Android 14+: a mutable PendingIntent must use an explicit intent (setPackage).
    private PendingIntent createUsbPermissionIntent() {
        Intent intent = new Intent(INTENT_ACTION_GRANT_USB);
        intent.setPackage(requireActivity().getPackageName());
        int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0;
        return PendingIntent.getBroadcast(requireActivity(), 0, intent, flags);
    }

    @Override
    public void onResume() {
        super.onResume();
        // Android 14+: receivers must declare exported/not exported. ContextCompat keeps old phones working.
        ContextCompat.registerReceiver(requireActivity(), broadcastReceiver,
                new IntentFilter(INTENT_ACTION_GRANT_USB), ContextCompat.RECEIVER_NOT_EXPORTED);

        if (usbPermission == UsbPermission.Unknown || usbPermission == UsbPermission.Granted)
            mainLooper.post(this::connect);

        // Session continues after a pause: only display settings are refreshed here,
        // LNL / Baseline / Range change only with SAVE & RESTART (they are in the file names)
        refreshParametersSafely(measureStartMs == 0);

        frame_count = 0;
        pendingCont = false;
        waveWinStartMs = System.currentTimeMillis();
        drawTimeline();
        drawSpectrum();
        updateHeader();
        mainLooper.removeCallbacks(rateTick);
        mainLooper.postDelayed(rateTick, 1000);
        onUserActivity();   // full brightness now, dim after DIM_AFTER_MS without touches
    }

    // 27.11.2026: battery saving - the screen (55 % of the drain on the Meizu) is dimmed to the
    // minimum after 30 s without a touch; any touch restores it. Only this app's window is
    // affected, the system brightness setting is not changed. Acquisition is not affected.
    private static final long DIM_AFTER_MS = 30000;
    private static final float DIM_LEVEL = 0.01f;
    private boolean dimmed = false;
    private final Runnable dimScreen = () -> setWindowBrightness(DIM_LEVEL);

    void onUserActivity() {
        mainLooper.removeCallbacks(dimScreen);
        if (dimmed) setWindowBrightness(android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
        if (isResumed()) mainLooper.postDelayed(dimScreen, DIM_AFTER_MS);
    }

    private void setWindowBrightness(float level) {
        if (getActivity() == null) return;
        android.view.Window w = getActivity().getWindow();
        android.view.WindowManager.LayoutParams lp = w.getAttributes();
        lp.screenBrightness = level;
        w.setAttributes(lp);
        dimmed = level >= 0;
    }

    @Override
    public void onPause() {
        mainLooper.removeCallbacks(dimScreen);
        if (dimmed) setWindowBrightness(android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
        mainLooper.removeCallbacks(rateTick);
        if (connected) {
            status("disconnected");
            disconnect();
        }
        getActivity().unregisterReceiver(broadcastReceiver);
        super.onPause();
    }

    @Override
    public void onDestroy() {
        diskExecutor.execute(() -> {
            try {
                // Close active waveforms writer on destroy
                if (waveforms_writer != null) {
                    waveforms_writer.flush();
                    waveforms_writer.close();
                    waveforms_writer = null;
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        });

        super.onDestroy();
    }

    /*
     * UI
     */
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {

        View view = inflater.inflate(R.layout.fragment_terminal, container, false);

        // Cache view references once
        receiveText = view.findViewById(R.id.receive_text);
        localView = view.findViewById(R.id.graph);
        neutronView = view.findViewById(R.id.time_graph);
        mcaView = view.findViewById(R.id.mca_graph);
        countsView = view.findViewById(R.id.DisplayedCountSpeed);
        sessionCountsView = view.findViewById(R.id.session_counts);
        connStatusView = view.findViewById(R.id.conn_status);
        axisSigMax = view.findViewById(R.id.axis_sig_max);
        axisSigMin = view.findViewById(R.id.axis_sig_min);
        axisRateMax = view.findViewById(R.id.axis_rate_max);
        axisRateRange = view.findViewById(R.id.axis_rate_range);
        axisMcaMax = view.findViewById(R.id.axis_mca_max);
        speedUnitsView = view.findViewById(R.id.SpeedUnits);
        headerTitle = view.findViewById(R.id.header_title);
        waveTitle = view.findViewById(R.id.wave_title);
        axisMcaRight = view.findViewById(R.id.axis_mca_right);
        // 25.11.2026: Range and spectrum channels are buttons in the plot title rows;
        // each tap switches to the next preset and applies immediately
        Button rangeBtn = view.findViewById(R.id.range_btn);
        rangeBtn.setText(time_range + " min");
        rangeBtn.setOnClickListener(v -> {
            int i = 0;
            while (i < RANGE_PRESETS.length && RANGE_PRESETS[i] != time_range) i++;
            time_range = RANGE_PRESETS[(i + 1) % RANGE_PRESETS.length];
            rangeBtn.setText(time_range + " min");
            if (axisRateRange != null) axisRateRange.setText("last " + time_range + " min");
            drawTimeline();
            updateHeader();
            status("Range = " + time_range + " min");
        });
        Button chBtn = view.findViewById(R.id.channels_btn);
        chBtn.setText(spectrumChannels + " ch");
        chBtn.setOnClickListener(v -> {
            int i = 0;
            while (i < CHANNEL_PRESETS.length && CHANNEL_PRESETS[i] != spectrumChannels) i++;
            spectrumChannels = CHANNEL_PRESETS[(i + 1) % CHANNEL_PRESETS.length];
            chBtn.setText(spectrumChannels + " ch");
            drawSpectrum();
        });

        // Pre-configure static paint styles
        linePaint.setStyle(android.graphics.Paint.Style.STROKE);
        linePaint.setStrokeWidth(2f);
        linePaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        linePaint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        linePaint.setAntiAlias(true);

        markerPaint.setStyle(android.graphics.Paint.Style.FILL);
        markerPaint.setAntiAlias(true);

        gridPaint.setColor(PLOT_GRID);
        gridPaint.setStrokeWidth(1f);

        noisePaint.setColor(NOISE_COLOR);
        noisePaint.setStrokeWidth(2f);
        noisePaint.setPathEffect(new android.graphics.DashPathEffect(new float[]{12f, 8f}, 0f));

        baselinePaint.setColor(0xFF2E7D32);   // green
        baselinePaint.setStrokeWidth(2f);

        guideLabelPaint.setTextSize(11 * getResources().getDisplayMetrics().scaledDensity);
        guideLabelPaint.setTypeface(android.graphics.Typeface.MONOSPACE);
        labelBgPaint.setStyle(android.graphics.Paint.Style.FILL);

        contPaint.setColor(0xFF9E9E9E);       // grey dashed: packet after the pulse
        contPaint.setStyle(android.graphics.Paint.Style.STROKE);
        contPaint.setStrokeWidth(2f);
        contPaint.setAntiAlias(true);
        contPaint.setPathEffect(new android.graphics.DashPathEffect(new float[]{8f, 6f}, 0f));
        contMarkerPaint.setColor(0xFF9E9E9E);
        contMarkerPaint.setStyle(android.graphics.Paint.Style.FILL);
        contMarkerPaint.setAntiAlias(true);

        timelinePaint.setColor(RATE_COLOR);
        timelinePaint.setStrokeWidth(3f);   // same 3-pixel bold trace as before
        timelinePaint.setStrokeCap(android.graphics.Paint.Cap.SQUARE);

        mcaPaint.setColor(MCA_COLOR);
        mcaPaint.setStyle(android.graphics.Paint.Style.FILL);

        // Bitmaps are attached once; afterwards only invalidate() is needed
        // (this also keeps the PhotoView zoom instead of resetting it on every packet)
        clearPlot(sigCanvas);
        clearPlot(timeCanvas);
        clearPlot(mcaCanvas);
        localView.setImageBitmap(mybitmap);
        neutronView.setImageBitmap(TimeBitmap);
        mcaView.setImageBitmap(McaBitmap);

        // Settings panel toggle
        View settingsPanel = view.findViewById(R.id.settings_panel);
        view.findViewById(R.id.settings_btn).setOnClickListener(v ->
                settingsPanel.setVisibility(settingsPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));

        // status text colour now comes from the layout (light theme)
        receiveText.setMovementMethod(ScrollingMovementMethod.getInstance());
        setConnStatus(false);

        // 25.05.2023
        //receiveText.setVisibility(View.GONE);

        View stopBtn = view.findViewById(R.id.stop_btn);
        stopBtn.setOnClickListener(v -> {
            // AK 12.06.2026: Combined Logic - Save and Restart only if fields are valid
            lastRestartOk = refreshParametersSafely(true);
            if (lastRestartOk) {
                // 25.11.2026: screenshot of the finished session, BEFORE the plots are cleared
                // (only when the user presses SAVE & RESTART, not when ZERO restarts the session)
                if (!restartFromZero) saveScreenshot();
                status("SAVE & RESTART: closing session, applying new settings.");

                // 25.11.2026: only the waveform CSV is kept as a file (Data_*.txt and
                // Spectrum_*.txt/.png are no longer written). Close it on the disk thread.
                diskExecutor.execute(() -> {
                    try {
                        if (waveforms_writer != null) {
                            waveforms_writer.flush();
                            waveforms_writer.close();
                            waveforms_writer = null;
                            if (getContext() != null && WaveformsDataFile != null)
                                MediaScannerConnection.scanFile(getContext(),
                                        new String[]{WaveformsDataFile.getAbsolutePath()}, null, null);
                        }
                    } catch (IOException e) {
                        e.printStackTrace();
                    }
                });

// 3. Reset visual and logic state
                clearPlot(sigCanvas);
                clearPlot(timeCanvas);
                clearPlot(mcaCanvas);

                // Force UI ImageViews to redraw the cleared canvases instantly
                localView.invalidate();
                neutronView.invalidate();
                mcaView.invalidate();

                axisRateMax.setText("");
                axisMcaMax.setText("");

                frame_count = 0;
                pendingCont = false;
                waveWinStartMs = System.currentTimeMillis();
                events_counter = 0;
                count_speed = 0.0; // Reset active speed calculation variable

                time_start = System.currentTimeMillis();

                // 4. New session: baseline is measured again
                startSession(System.currentTimeMillis());
                updateHeader();
                drawSignalGuides();   // LNL line on the cleared waveform plot (Baseline after freeze)

            } else {
                Toast.makeText(getActivity(), "INVALID INPUT: Session continues with old settings.", Toast.LENGTH_LONG).show();
            }
        });



        View pauseBtn = view.findViewById(R.id.pause_btn);
        pauseBtn.setOnClickListener(v -> {
            isDrawingPaused = !isDrawingPaused;
            if (isDrawingPaused) {
                ((Button) pauseBtn).setText("UNFREEZE");
                pauseBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#D55E00")));
                status("Waveform plot frozen. Acquisition and recording continue.");
            } else {
                ((Button) pauseBtn).setText("FREEZE");
                pauseBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#1F4E9C")));
                status("Waveform plot live again.");
            }
        });


        // 25.11.2026: the LOG button is removed - waveform logging is always on.
        // The screenshot (2x render of the app screen) is taken by SAVE & RESTART.

        // 24.11.2026 ZERO mode toggle: record only pulses with min <= "Zero ≤" level (+ tail packet).
        // Switching closes the current waveform file; the next one is named ..._ZEROle<level>.csv
        View zeroBtn = view.findViewById(R.id.zero_btn);
        EditText ZeroText = view.findViewById(R.id.ZeroLevelValue);
        EditText LowNoiseField = view.findViewById(R.id.NoiseLowValue);
        EditText MinField = view.findViewById(R.id.MinValue);
        EditText MaxField = view.findViewById(R.id.MaxValue);
        ZeroText.setText(String.valueOf(zeroLevel));
        zeroBtn.setOnClickListener(v -> {
            if (!zeroOnly) {
                int z;
                try {
                    z = Integer.parseInt(ZeroText.getText().toString().trim());
                } catch (NumberFormatException e) {
                    z = -1;
                }
                if (z < 0 || z >= 1024) {
                    Toast.makeText(getActivity(), "INVALID INPUT: Zero level must be 0…1023.", Toast.LENGTH_LONG).show();
                    return;
                }
                // 24.11.2026: ZERO ON -> display 0..1023, LNL = Zero level, new session
                // (counting, count speed, N and recording then all refer to clipped pulses)
                String pMin = MinField.getText().toString(), pMax = MaxField.getText().toString(),
                        pLnl = LowNoiseField.getText().toString();
                MinField.setText("0");
                MaxField.setText("1023");
                LowNoiseField.setText(String.valueOf(z));
                zeroLevel = z;
                zeroOnly = true;
                restartFromZero = true;
                stopBtn.performClick();          // SAVE & RESTART with the new values
                restartFromZero = false;
                if (!lastRestartOk) {            // other settings invalid -> undo, stay in normal mode
                    zeroOnly = false;
                    MinField.setText(pMin); MaxField.setText(pMax); LowNoiseField.setText(pLnl);
                    return;
                }
                captureNextBuffer = false;   // don't carry a tail armed in the normal mode
                ((Button) zeroBtn).setText("ZERO ON");
                zeroBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#7B1FA2")));
                status("ZERO mode: display 0…1023, LNL = " + zeroLevel + ", new session.");
            } else {
                // ZERO OFF -> Min / Max / LNL back to the defaults, new session
                String pMin = MinField.getText().toString(), pMax = MaxField.getText().toString(),
                        pLnl = LowNoiseField.getText().toString();
                MinField.setText(String.valueOf(DEF_MIN));
                MaxField.setText(String.valueOf(DEF_MAX));
                LowNoiseField.setText(String.valueOf(DEF_LNL));
                zeroOnly = false;
                restartFromZero = true;
                stopBtn.performClick();
                restartFromZero = false;
                if (!lastRestartOk) {
                    zeroOnly = true;
                    MinField.setText(pMin); MaxField.setText(pMax); LowNoiseField.setText(pLnl);
                    return;
                }
                ((Button) zeroBtn).setText("ZERO OFF");
                zeroBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#757575")));
                status("ZERO mode off: defaults Min " + DEF_MIN + ", Max " + DEF_MAX + ", LNL " + DEF_LNL + ", new session.");
            }
        });




        // signal min value to display
        EditText MinEditText=view.findViewById(R.id.MinValue);
        // default range value
        MinEditText.setText(String.valueOf(DEF_MIN));

        // signal max value to display
        EditText MaxEditText=view.findViewById(R.id.MaxValue);
        MaxEditText.setText(String.valueOf(DEF_MAX));

        // noise low level
        EditText LowNoiseText=view.findViewById(R.id.NoiseLowValue);
        LowNoiseText.setText(String.valueOf(DEF_LNL));

        // Initialize your baseline configuration field with 500 by default:
        EditText BaselineText = view.findViewById(R.id.BaselineValue);
        BaselineText.setText("");          // empty = auto (median, frozen per session)
        BaselineText.setHint("auto");

        // Frames per window: default = all that fit the screen width (24 on a 720 px screen)
        EditText FramesText = view.findViewById(R.id.FramesValue);
        // 24.11.2026: Frames = pulses per screen (each = pulse + next packet), default 10
        FramesText.setText(String.valueOf(DEF_FRAMES));
        FramesText.setHint("1–" + MAX_FRAMES);

        return view;
    }

    @Override
    public void onNewData(byte[] data) {
        mainLooper.post(() -> {
            receive(data);
        });
    }

    @Override
    public void onRunError(Exception e) {
        mainLooper.post(() -> {
            status("connection lost: " + e.getMessage());
            disconnect();
        });
    }

    /*
     * Serial + UI
     */
    private void connect() {
        UsbDevice device = null;
        UsbManager usbManager = (UsbManager) getActivity().getSystemService(Context.USB_SERVICE);
        for (UsbDevice v : usbManager.getDeviceList().values())
            if (v.getDeviceId() == deviceId)
                device = v;
        // 29.11.2026: after a reset/re-plug Android gives the chip a new id -> find it by VID:PID
        if (device == null && lastVid >= 0) {
            for (UsbDevice v : usbManager.getDeviceList().values())
                if (v.getVendorId() == lastVid && v.getProductId() == lastPid) {
                    device = v;
                    deviceId = v.getDeviceId();
                }
        }
        if (device == null) {
            status("connection failed: device not found");
            return;
        }
        UsbSerialDriver driver = UsbSerialProber.getDefaultProber().probeDevice(device);
        if (driver == null) {
            driver = CustomProber.getCustomProber().probeDevice(device);
        }
        if (driver == null) {
            status("connection failed: no driver for device");
            return;
        }
        if (driver.getPorts().size() < portNum) {
            status("connection failed: not enough ports at device");
            return;
        }
        usbSerialPort = driver.getPorts().get(portNum);
        UsbDeviceConnection usbConnection = null;
        try {
            if (usbManager.hasPermission(driver.getDevice())) {
                usbConnection = usbManager.openDevice(driver.getDevice());
            } else {
                // Request permission if we don't have it
                PendingIntent usbPermissionIntent = createUsbPermissionIntent();
                usbManager.requestPermission(driver.getDevice(), usbPermissionIntent);
                status("Requesting USB permission...");
                return; // Stop here and wait for the user to click OK
            }
        } catch (Exception e) {
            status("Connection error: " + e.getMessage());
            return;
        }

        if (usbConnection == null && usbPermission == UsbPermission.Unknown && !usbManager.hasPermission(driver.getDevice())) {
            usbPermission = UsbPermission.Requested;
            PendingIntent usbPermissionIntent = createUsbPermissionIntent();
            usbManager.requestPermission(driver.getDevice(), usbPermissionIntent);
            return;
        }
        if (usbConnection == null) {
            if (!usbManager.hasPermission(driver.getDevice()))
                status("connection failed: permission denied");
            else
                status("connection failed: open failed");
            return;
        }

        try {
            usbSerialPort.open(usbConnection);
            usbSerialPort.setParameters(baudRate, 8, 1, UsbSerialPort.PARITY_NONE);
            if (withIoManager) {
                usbIoManager = new SerialInputOutputManager(usbSerialPort, this);
                usbIoManager.start();
            }
            status("connected");
            connected = true;
            lastVid = device.getVendorId();
            lastPid = device.getProductId();
            lastPacketMs = System.currentTimeMillis();   // watchdog: 10 s of grace from now
            deviceLabel = describeDevice(driver);
            setConnStatus(true);
            if (baselineFrozen && countSegStartMs == 0) countSegStartMs = System.currentTimeMillis();
            time_start = System.currentTimeMillis();

            //controlLines.start();
        } catch (Exception e) {
            status("connection failed: " + e.getMessage());
            disconnect();
        }
    }

    private void disconnect() {
        connected = false;
        zeroRunOpen = false;   // a reconnect never continues a pulse
        setConnStatus(false);
        stopCountSegment(System.currentTimeMillis());
        //controlLines.stop();

        if (usbIoManager != null) {
            usbIoManager.setListener(null);
            usbIoManager.stop();
        }
        usbIoManager = null;

        try {
            if (usbSerialPort != null) {
                usbSerialPort.close();
            }
        } catch (IOException ignored) {}
        usbSerialPort = null;

// --- DATA SAFETY SECRETS ---
        diskExecutor.execute(() -> {
            try {
                // Close active waveforms writer on disconnect
                if (waveforms_writer != null) {
                    waveforms_writer.flush();
                    waveforms_writer.close();
                    waveforms_writer = null;
                }

                // This makes the file pop up in the File Manager immediately!
                if (getContext() != null && WaveformsDataFile != null) {
                    MediaScannerConnection.scanFile(getContext(),
                            new String[]{WaveformsDataFile.getAbsolutePath()}, null, null);
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        });

    }

    private void receive(byte[] data) {

        if (data.length == 0) return;
        lastPacketMs = System.currentTimeMillis();   // watchdog
        pktCount++;   // 25.11.2026: packets/s indicator in the waveform title

        long now = System.currentTimeMillis();

        // Parse the packet ONCE: samples, valley (min) and zero-point check
        int nSamples = data.length / 2;
        if (samples.length < nSamples) samples = new int[nSamples];
        int minVal = Integer.MAX_VALUE;
        int maxVal = Integer.MIN_VALUE;
        boolean hasZeroPoint = false;
        for (int i = 0; i < data.length - 1; i += 2) {
            int signal_decimal = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
            samples[i / 2] = signal_decimal;
            if (signal_decimal < minVal) minVal = signal_decimal;
            if (signal_decimal > maxVal) maxVal = signal_decimal;
            if (signal_decimal <= 0) hasZeroPoint = true;
        }

        // 26.11.2026: ZERO mode triggers on ANY sample <= Zero level (one event per run of such
        // samples, a run continuing from the previous frame is not a new event). Normal mode keeps
        // the original rule: minimum below LNL + 3 non-decreasing samples (HexDump.returnCounts).
        int events = zeroOnly ? countZeroPulses(samples, nSamples, zeroLevel)
                              : HexDump.returnCounts(data, low_noise);

        // LAZY WAVEFORM LOGGER ROUTINE: Catches current event OR forced next tail buffer
        // Starts once the baseline is frozen: the first ~10 s of a session are usually unstable,
        // and the file name then carries the final LNL + Baseline
        // 24.11.2026 ZERO mode: only event packets whose minimum is <= zeroLevel (+ their tail packet)
        boolean wantPacket = zeroOnly
                ? ((events != 0 && minVal <= zeroLevel) || captureNextBuffer)
                : (events != 0 || captureNextBuffer);
        if (isLoggingWaveforms && baselineFrozen && wantPacket) {
            final byte[] dataCopy = data.clone();
            final long timestamp = now;
            final String fileSuffix = sessionSuffix + (zeroOnly ? "_ZEROle" + zeroLevel : "")
                    + (partNo > 1 ? "_part" + partNo : "");
            diskExecutor.execute(() -> writeWaveformToFile(timestamp, dataCopy, fileSuffix));
            captureNextBuffer = false;
        }

        // AUTO BASELINE: median of quiet samples during the first 10 s of the session
        if (!baselineFrozen) {
            if (baselineManual) {
                freezeBaseline(now);
            } else {
                if (measureStartMs == 0) measureStartMs = now;
                if (events == 0 && !skipNextQuiet) {
                    for (int k = 0; k < nSamples; k++) {
                        int v = samples[k];
                        if (v >= 0 && v < baseHist.length) { baseHist[v]++; baseTotal++; }
                    }
                }
                if (now - measureStartMs >= BASELINE_MEASURE_MS) freezeBaseline(now);
            }
        }
        skipNextQuiet = (events != 0);

        // 24.11.2026 SPECTRUM: amplitude = recovery peak - Baseline. The recovery peak often falls
        // into the packet after the event, so the peak is the max over the event packet AND the
        // next packet; the amplitude is committed when that next packet arrives.
        // Peaks clipped at 1023 go into the top channel (1023 - Baseline).
        if (pendingPeak >= 0) {
            int amplitude = Math.max(pendingPeak, maxVal) - baseline_val;
            if (amplitude >= 0 && amplitude < mca_bins.length) {
                mca_bins[amplitude]++;
                mcaDirty = true;
            }
            pendingPeak = -1;
        }
        if (events != 0 && baselineFrozen) pendingPeak = maxVal;

        // the packet after a drawn pulse: grey dashed continuation in the pulse's slot
        if (pendingCont) drawContinuation(samples, nSamples);

        // 24.11.2026: tail packets (after a zero hit) are ONLY recorded to the CSV (pulse shape
        // reconstruction); they are not drawn and do not take part in the count-speed window.

        if (events != 0) {
            // Arm the next-buffer flag (CSV tail) if a zero point was detected
            if (hasZeroPoint) captureNextBuffer = true;
            // ZERO mode: a near-zero pulse (min <= zeroLevel) also gets its tail packet recorded
            if (zeroOnly && minVal <= zeroLevel) captureNextBuffer = true;

            // To plot individual buffer data if detected.
            // In ZERO mode only near-zero pulses (min <= zeroLevel) are drawn.
            // Frames now only controls the waveform plot (not the count rate).
            boolean drawIt = !zeroOnly || minVal <= zeroLevel;
            if (drawIt) GraphicalOutput(samples, nSamples, 0);
            // count rate: events that passed the filter, counted from the frozen baseline on
            if (drawIt && baselineFrozen) accEvents += events;

            // events are counted after the data is displayed
            events_counter += events;
            session_events += events;
        }

        // 25.11.2026: the per-minute Data_*.txt file is no longer written
    }

    // ---------------- 22.11.2026 session / baseline / display helpers ----------------

    // ZERO-mode trigger: counts runs of samples <= z; zeroRunOpen = the previous frame ended
    // inside such a run, so a frame that starts there continues the same pulse (not counted again)
    private boolean zeroRunOpen = false;

    private int countZeroPulses(int[] s, int n, int z) {
        int pulses = 0;
        boolean inRun = zeroRunOpen;
        for (int k = 0; k < n; k++) {
            if (s[k] <= z) {
                if (!inRun) { pulses++; inRun = true; }
            } else {
                inRun = false;
            }
        }
        zeroRunOpen = inRun;
        return pulses;
    }

    // ---------------- 29.11.2026 watchdog, CSV parts, events log ----------------

    // Watchdog: no data for NO_DATA_MS while the session is running -> close the USB port only
    // (files stay open, the session and the baseline continue) and open it again; repeated every
    // RETRY_MS until data come back. The time without data is not counted in the count rate.
    private static final long NO_DATA_MS = 10000, RETRY_MS = 30000;
    private volatile long lastPacketMs = 0;
    private long lastReconnectMs = 0;
    private int reconnects = 0;
    private int lastVid = -1, lastPid = -1;

    private void watchdog(long now) {
        if (lastPacketMs == 0 || !isResumed()) return;              // nothing received yet in this run
        long silent = now - lastPacketMs;
        if (silent < NO_DATA_MS || now - lastReconnectMs < RETRY_MS) return;
        lastReconnectMs = now;
        reconnects++;
        status("no data " + (silent / 1000) + " s \u2192 reconnect #" + reconnects);
        if (connected) {
            connected = false;
            setConnStatus(false);
            stopCountSegment(Math.max(lastPacketMs, countSegStartMs)); // stop the clock at the last data
            if (usbIoManager != null) {
                usbIoManager.setListener(null);
                usbIoManager.stop();
            }
            usbIoManager = null;
            try {
                if (usbSerialPort != null) usbSerialPort.close();
            } catch (IOException ignored) {}
            usbSerialPort = null;
        }
        connect();
    }

    // Autosave: every PART_MS the CSV file is closed and the next frames go to "..._partN.csv";
    // the session, the baseline and the counting are not interrupted.
    private static final long PART_MS = 2L * 3600 * 1000;
    private int partNo = 1;
    private long partStartMs = 0;

    private void rotateFileIfDue(long now) {
        if (partStartMs == 0 || now - partStartMs < PART_MS) return;
        partStartMs = now;
        partNo++;
        diskExecutor.execute(() -> {
            try {
                if (waveforms_writer != null) {
                    waveforms_writer.flush();
                    waveforms_writer.close();
                    waveforms_writer = null;
                    if (getContext() != null && WaveformsDataFile != null)
                        MediaScannerConnection.scanFile(getContext(), new String[]{WaveformsDataFile.getAbsolutePath()}, null, null);
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
        status("autosave: file closed, next part " + partNo);
    }

    // Events log: every status message, with UTC time, in Events_<session start>.txt
    private void logEvent(String msg) {
        final File dir = CountsData;
        final String name = "Events_" + sessionStamp + ".txt";
        final long t = System.currentTimeMillis();
        if (dir == null || sessionStamp.isEmpty()) return;
        diskExecutor.execute(() -> {
            File f = new File(dir, name);
            boolean isNew = !f.exists();
            try (FileWriter w = new FileWriter(f, true)) {
                w.write(sdfDisk.format(new Date(t)) + "  " + msg + "\n");
            } catch (IOException e) {
                e.printStackTrace();
            }
            if (isNew && getContext() != null)
                MediaScannerConnection.scanFile(getContext(), new String[]{f.getAbsolutePath()}, null, null);
        });
    }

    private void startSession(long now) {
        partNo = 1;
        partStartMs = 0;
        reconnects = 0;
        zeroRunOpen = false;
        sessionStamp = stamp.format(new Date(now));
        sessionSuffix = "";
        baselineFrozen = false;
        baselineFrozenAt = "";
        measureStartMs = 0;
        java.util.Arrays.fill(baseHist, 0);
        baseTotal = 0;
        skipNextQuiet = false;
        session_events = 0;
        count_speed = 0.0;
        accEvents = 0;
        pendingPeak = -1;
        countAccMs = 0;
        countSegStartMs = 0;
        histHead = 0;
        histCount = 0;
        secHead = 0;
        secCount = 0;
        lastTickEvents = 0;
        lastTickMs = 0;
        winEvents = 0;
        winSec = 0;
        java.util.Arrays.fill(mca_bins, 0);
        mcaDirty = false;
        drawTimeline();
        drawSpectrum();
    }

    // 25.11.2026: USB packets per second, shown in the waveform title ("NO DATA" if connected
    // but nothing arrives) - tells at a glance whether the instrument is sending
    private int pktCount = 0;
    private long pktTickMs = 0;
    private TextView waveTitle;

    private void updatePacketRate(long now) {
        if (waveTitle == null) return;
        if (pktTickMs == 0) { pktTickMs = now; pktCount = 0; return; }
        long dt = now - pktTickMs;
        if (dt < 900) return;
        int rate = (int) Math.round(pktCount * 1000.0 / dt);
        pktCount = 0;
        pktTickMs = now;
        if (!connected) {
            waveTitle.setText("Signal waveform");
            waveTitle.setTextColor(getResources().getColor(R.color.ink));
        } else if (rate == 0) {
            waveTitle.setText("Signal waveform · NO DATA");
            waveTitle.setTextColor(0xFFB00020);
        } else {
            waveTitle.setText("Signal waveform · " + rate + " pkt/s"
                    + (reconnects > 0 ? " · " + reconnects + " reconnect" + (reconnects > 1 ? "s" : "") : ""));
            waveTitle.setTextColor(getResources().getColor(R.color.ink));
        }
    }

    private long countingMs(long now) {
        return countAccMs + (countSegStartMs != 0 ? now - countSegStartMs : 0);
    }

    private void stopCountSegment(long now) {
        if (countSegStartMs != 0) {
            countAccMs += now - countSegStartMs;
            countSegStartMs = 0;
        }
    }

    // every second: store this second's accepted events, compute the rate over the last
    // Range minutes (sliding window), add it to the scrolling plot, refresh header/spectrum
    private void onRateTick() {
        long now = System.currentTimeMillis();
        updatePacketRate(now);
        if (countSegStartMs != 0) {
            if (lastTickMs == 0 || lastTickMs < countSegStartMs) {   // first tick of a connected segment
                lastTickMs = Math.max(countSegStartMs, now - 1000);
            }
            int dt = (int) Math.max(1, now - lastTickMs);
            int de = (int) (accEvents - lastTickEvents);
            lastTickMs = now;
            lastTickEvents = accEvents;
            secEvents[secHead] = de;
            secMs[secHead] = dt;
            secHead = (secHead + 1) % HIST_CAP;
            if (secCount < HIST_CAP) secCount++;

            // sliding window = last Range minutes (or less at the start)
            long rangeMs = Math.max(60, time_range * 60) * 1000L;
            long ev = 0, ms = 0;
            for (int j = 1; j <= secCount && ms < rangeMs; j++) {
                int idx = (secHead - j + HIST_CAP) % HIST_CAP;
                ev += secEvents[idx];
                ms += secMs[idx];
            }
            winEvents = ev;
            winSec = ms / 1000.0;

            rateHist[histHead] = winSec > 0 ? (float) (winEvents / winSec) : 0f;
            histHead = (histHead + 1) % HIST_CAP;
            if (histCount < HIST_CAP) histCount++;
            drawTimeline();
        }
        clearWaveWindowByTime(now);
        watchdog(now);
        rotateFileIfDue(now);
        updateHeader();
        if (mcaDirty) drawSpectrum();
    }

    private void freezeBaseline(long now) {
        String mode;
        if (baselineManual) {
            baseline_val = baselineManualVal;
            mode = "man";
        } else if (baseTotal > 0) {
            long half = baseTotal / 2, acc = 0;
            int median = 0;
            for (int v = 0; v < baseHist.length; v++) {
                acc += baseHist[v];
                if (acc > half) { median = v; break; }
            }
            baseline_val = median;
            mode = "auto";
        } else {
            baseline_val = baselineManualVal;   // no quiet data: fall back to the default
            mode = "def";
        }
        if (measureStartMs == 0) measureStartMs = now;   // marks the session as started
        baselineFrozen = true;
        baselineFrozenAt = logTimeFormat.format(new Date(now));
        sessionSuffix = "_LNL" + low_noise + "_BL" + mode + baseline_val;

        if (connected && countSegStartMs == 0) countSegStartMs = now;   // counting starts now
        partStartMs = now;                                               // first CSV part starts
        // Baseline known: clear the waveform plot once (removes the "measuring" label and the
        // pulses of the unstable first seconds) and draw the lines with their values
        if (!isDrawingPaused) {
            clearPlot(sigCanvas);
            frame_count = 0;
            color_switch = 0;
            pendingCont = false;
            waveWinStartMs = now;
        }
        drawSignalGuides();
        status("Baseline = " + baseline_val + " (" + mode
                + (mode.equals("auto") ? ", median of " + baseTotal + " samples" : "") + ")");
    }

    private void updateHeader() {
        if (countsView == null) return;
        // header: rate over the sliding window (last Range minutes)
        if (winSec > 0) {
            countsView.setText(String.format(java.util.Locale.US, "%.3f", winEvents / winSec));
            speedUnitsView.setText(String.format(java.util.Locale.US, "\u00B1 %.3f cps", Math.sqrt((double) winEvents) / winSec));
        } else {
            countsView.setText("0.000");
            speedUnitsView.setText("cps");
        }
        sessionCountsView.setText("N = " + winEvents + " / " + time_range + " min");

        // 25.11.2026: session start time in the header title (info block removed)
        if (headerTitle != null && sessionStamp.length() >= 6)
            headerTitle.setText("NEUTRON COUNTER  ·  session " + sessionStamp.substring(0, 2) + ":"
                    + sessionStamp.substring(2, 4) + ":" + sessionStamp.substring(4, 6) + " UTC");
    }

    private void drawTimeline() {
        clearPlot(timeCanvas);
        int rangeSec = Math.max(60, time_range * 60);
        int n = Math.min(histCount, rangeSec);
        float maxRate = 0.001f;
        for (int j = 0; j < n; j++) {
            float v = rateHist[(histHead - n + j + HIST_CAP) % HIST_CAP];
            if (v > maxRate) maxRate = v;
        }
        int h = neutron_window_height;
        int k = 0;
        float px = 0, py = 0;
        for (int j = 0; j < n; j++) {
            float v = rateHist[(histHead - n + j + HIST_CAP) % HIST_CAP];
            float x = (float) j * width / rangeSec;
            float y = h - 2 - v * (h - 3) * 0.8f / maxRate;
            if (j > 0) {
                ratePts[k++] = px; ratePts[k++] = py;
                ratePts[k++] = x;  ratePts[k++] = y;
            }
            px = x; py = y;
        }
        if (n == 1) timeCanvas.drawPoint(px, py, timelinePaint);
        timeCanvas.drawLines(ratePts, 0, k, timelinePaint);
        if (axisRateMax != null) {
            axisRateMax.setText(n == 0 ? "" : String.format(java.util.Locale.US, "%.3f cps", maxRate / 0.8f));
        }
        if (neutronView != null) neutronView.invalidate();
    }

    // merge ADC bins into nCh channels of SPECTRUM_ADC / nCh ADC each; amplitudes beyond the
    // shown range (clipped peaks: 1023 - Baseline, e.g. 512) go into the LAST channel
    private static int[] rebinSpectrum(int[] bins, int nCh) {
        int w = SPECTRUM_ADC / nCh;
        int[] out = new int[nCh];
        for (int a = 0; a < bins.length; a++) out[Math.min(a, SPECTRUM_ADC - 1) / w] += bins[a];
        return out;
    }

    private void drawSpectrum() {
        clearPlot(mcaCanvas);
        // 24.11.2026: spectrum is collected at 1 ADC per bin (0..511 shown), displayed merged
        // into spectrumChannels channels of (512 / spectrumChannels) ADC each
        int[] binned = rebinSpectrum(mca_bins, spectrumChannels);
        int displayChannels = spectrumChannels;
        int maxCount = 1;
        for (int c : binned) if (c > maxCount) maxCount = c;

        float barW = Math.max(1f, (float) width / displayChannels);
        int bottom = neutron_window_height - 1;
        for (int channel = 0; channel < displayChannels; channel++) {
            int count = binned[channel];
            if (count > 0) {
                float x = (float) channel * width / displayChannels;
                int barHeight = count * (neutron_window_height - 1) / maxCount;
                if (barHeight >= neutron_window_height) barHeight = neutron_window_height - 1;
                // 1 px gap between wide bars so neighbouring channels stay distinguishable
                float w = barW >= 4 ? barW - 1 : barW;
                mcaCanvas.drawRect(x, bottom - barHeight, x + w, bottom + 1, mcaPaint);
            }
        }
        if (axisMcaMax != null) axisMcaMax.setText("max " + maxCount);
        if (axisMcaRight != null) axisMcaRight.setText("512 ADC, " + displayChannels + " ch × " + (SPECTRUM_ADC / displayChannels));
        if (mcaView != null) mcaView.invalidate();
        mcaDirty = false;
    }


    // 22.11.2026: takes the already parsed samples; reuses Canvas/Paint/Path objects
    // (no allocations per USB packet). Coordinates are exactly the original formulas.
    // forcedColor != 0 overrides the blue/orange alternation (used for the pulse tail)
    private void GraphicalOutput(int[] smp, int n, int forcedColor) {

        if (frame_count >= max_frames) {

            // Log the window completion event

            // Resetting for the NEXT batch (max_frame + 1)
            frame_count = 0;
            events_counter = 0;
            if (!isDrawingPaused) {
                clearPlot(sigCanvas);
            }
            color_switch = 0;
            waveWinStartMs = System.currentTimeMillis();

            // Start the timer for the NEW batch
            time_start = System.currentTimeMillis();

            // 3. VISUALS: LNL (dashed grey) and Baseline (green) lines for the new frame
            if (!isDrawingPaused) drawSignalGuides();
        }

        if (!isDrawingPaused) {
            int color = forcedColor != 0 ? forcedColor
                    : ((color_switch % 2 == 0) ? SIGNAL_A : SIGNAL_B);
            linePaint.setColor(color);
            markerPaint.setColor(color);
            float markerRadius = HALF_WIDTH == 0 ? 2.5f : (float) (HALF_WIDTH * 2);

            // 24.11.2026: one pulse = one slot of width / Frames holding TWO packets:
            // the event packet (colour, left half) + the next packet (grey dashed, right half,
            // drawn by drawContinuation()). Points are spread evenly -> fewer Frames = wider pulses.
            float slot = (float) width / max_frames;
            float step = slot / (2f * n);
            float x0 = frame_count * slot + step / 2f;

            linePath.reset();
            for (int k = 0; k < n; k++) {
                int y = (int) (((double) smp[k] - min) * resolution);
                float x = x0 + k * step;
                int yVal = window_height - 1 - y;
                if (k == 0) linePath.moveTo(x, yVal); else linePath.lineTo(x, yVal);
            }
            sigCanvas.drawPath(linePath, linePaint);

            for (int k = 0; k < n; k++) {
                int y = (int) (((double) smp[k] - min) * resolution);
                float x = x0 + k * step;
                sigCanvas.drawCircle(x, window_height - 1 - y, markerRadius, markerPaint);
            }
            localView.invalidate();

            // the next packet will be drawn right after this one, in the same slot
            contX0 = x0 + n * step;
            contStep = step;
            contPrevX = x0 + (n - 1) * step;
            contPrevY = window_height - 1 - (int) (((double) smp[n - 1] - min) * resolution);
            pendingCont = true;
        }
        frame_count++;
        color_switch++;
    }

    // 24.11.2026: the waveform plot is also cleared when Range time has passed since its last
    // clear (at low rates Frames pulses may take much longer than Range)
    private long waveWinStartMs = 0;

    private void clearWaveWindowByTime(long now) {
        if (waveWinStartMs == 0) { waveWinStartMs = now; return; }
        long rangeMs = Math.max(60, time_range * 60) * 1000L;
        if (now - waveWinStartMs < rangeMs) return;
        waveWinStartMs = now;
        if (frame_count == 0 || isDrawingPaused) return;   // nothing drawn / plot frozen by user
        frame_count = 0;
        color_switch = 0;
        pendingCont = false;
        clearPlot(sigCanvas);
        drawSignalGuides();
        status("Waveform window cleared (Range " + time_range + " min passed).");
    }

    // 24.11.2026: next packet after a drawn pulse (used for the recovery peak in the spectrum),
    // drawn as a grey dashed continuation in the same slot
    private boolean pendingCont = false;
    private float contX0, contStep, contPrevX, contPrevY;

    private void drawContinuation(int[] smp, int n) {
        pendingCont = false;
        if (isDrawingPaused) return;
        linePath.reset();
        linePath.moveTo(contPrevX, contPrevY);   // join to the last point of the pulse
        for (int k = 0; k < n; k++) {
            int y = (int) (((double) smp[k] - min) * resolution);
            linePath.lineTo(contX0 + k * contStep, window_height - 1 - y);
        }
        sigCanvas.drawPath(linePath, contPaint);
        for (int k = 0; k < n; k++) {
            int y = (int) (((double) smp[k] - min) * resolution);
            sigCanvas.drawCircle(contX0 + k * contStep, window_height - 1 - y, 1.8f, contMarkerPaint);
        }
        localView.invalidate();
    }

    // 24.11.2026: LNL (dashed grey) and Baseline (green, once known) on the waveform plot.
    // 25.11.2026: value labels at the right end of the lines (drawn only on clear, no cost);
    // the upper line gets its label above, the lower one below, so close lines don't overlap.
    private void drawSignalGuides() {
        if (resolution <= 0) return;
        float yL = (float) (window_height - 1 - (low_noise - min) * resolution);
        sigCanvas.drawLine(0, yL, width, yL, noisePaint);
        if (baselineFrozen || baselineManual) {
            int bl = baselineFrozen ? baseline_val : baselineManualVal;
            float yB = (float) (window_height - 1 - (bl - min) * resolution);
            sigCanvas.drawLine(0, yB, width, yB, baselinePaint);
            boolean blAbove = yB <= yL;
            drawGuideLabel("BL " + bl + (baselineManual ? " (man)" : ""), yB, blAbove, 0xFF2E7D32);
            drawGuideLabel("LNL " + low_noise, yL, !blAbove, 0xFF666666);
        } else {
            drawGuideLabel("LNL " + low_noise, yL, true, 0xFF666666);
            drawGuideLabel("Baseline: measuring…", 0, false, 0xFF2E7D32);   // top-right corner
        }
        if (localView != null) localView.invalidate();
    }

    private void drawGuideLabel(String text, float yLine, boolean above, int color) {
        if (yLine < -1 || yLine > window_height + 1) return;     // line outside the shown range
        float ts = guideLabelPaint.getTextSize();
        float pad = ts * 0.3f;
        float tw = guideLabelPaint.measureText(text);
        float x = width - tw - 2 * pad;
        float base = above ? yLine - pad : yLine + pad + ts;
        if (base < ts + pad) base = ts + pad;
        if (base > window_height - pad) base = window_height - pad;
        labelBgPaint.setColor(0xDDFFFFFF);
        sigCanvas.drawRect(x - pad, base - ts, x + tw + pad, base + pad * 0.8f, labelBgPaint);
        guideLabelPaint.setColor(color);
        sigCanvas.drawText(text, x, base, guideLabelPaint);
    }

    // White background + light grid (4 horizontal, 8 vertical divisions)
    private void clearPlot(android.graphics.Canvas c) {
        c.drawColor(PLOT_BG);
        int w = c.getWidth(), h = c.getHeight();
        for (int i = 1; i < 4; i++) {
            float y = h * i / 4f;
            c.drawLine(0, y, w, y, gridPaint);
        }
        for (int i = 1; i < 8; i++) {
            float x = w * i / 8f;
            c.drawLine(x, 0, x, h, gridPaint);
        }
    }

    private void setConnStatus(boolean on) {
        if (connStatusView == null) return;
        String label = (deviceLabel == null || deviceLabel.isEmpty()) ? "connected" : deviceLabel;
        connStatusView.setText(on ? "\u25CF " + label : "\u25CB disconnected");
        connStatusView.setTextColor(on ? 0xFF2E7D32 : 0xFF9E9E9E);
    }

    // 24.11.2026: "FT245R USB FIFO (FTDI)"; fallback "FTDI 0403:6001" if the device reports no name
    private String deviceLabel = "";

    private String describeDevice(UsbSerialDriver driver) {
        UsbDevice d = driver.getDevice();
        String chip = driver.getClass().getSimpleName().replace("SerialDriver", "");
        if (chip.equalsIgnoreCase("Ftdi")) chip = "FTDI";
        String product = null;
        try {
            product = d.getProductName();   // API 21+, needs USB permission (granted by now)
        } catch (Exception ignored) {}
        if (product != null && !product.trim().isEmpty()) {
            return product.trim() + " (" + chip + ")";
        }
        return String.format(java.util.Locale.US, "%s %04X:%04X", chip, d.getVendorId(), d.getProductId());
    }

    void status(String str) {
        String timestamp = logTimeFormat.format(new Date());
        String currentText = receiveText.getText().toString().trim();

        String previousLine = "";
        if (!currentText.isEmpty()) {
            String[] lines = currentText.split("\n");
            // Capture only the very last message shown on screen
            previousLine = lines[lines.length - 1];
        }

        String newLine = "[" + timestamp + " UTC] " + str;
        logEvent(str);

        if (previousLine.isEmpty()) {
            receiveText.setText(newLine);
        } else {
            receiveText.setText(previousLine + "\n" + newLine);
        }
    }


    // 25.11.2026: screenshot of the whole app window, re-rendered at 2x (text and lines sharp,
    // plot bitmaps scaled). Saved as Documents/NeutronMonitor/Screen_<time><session>.png.
    // The phone's own status bar is not included (that would need a system capture prompt).
    private void saveScreenshot() {
        try {
            View root = requireActivity().getWindow().getDecorView().getRootView();
            int w = root.getWidth(), h = root.getHeight();
            if (w <= 0 || h <= 0) return;
            final float scale = 2f;
            final Bitmap shot = Bitmap.createBitmap((int) (w * scale), (int) (h * scale), Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(shot);
            c.drawColor(Color.WHITE);
            c.scale(scale, scale);
            root.draw(c);
            final File f = new File(CountsData, "Screen_" + stamp.format(new Date()) + sessionSuffix + ".png");
            status("Screenshot: " + f.getName());
            diskExecutor.execute(() -> {
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                    shot.compress(Bitmap.CompressFormat.PNG, 100, out);
                    if (getContext() != null)
                        MediaScannerConnection.scanFile(getContext(), new String[]{f.getAbsolutePath()}, null, null);
                } catch (IOException e) {
                    e.printStackTrace();
                } finally {
                    shot.recycle();
                }
            });
        } catch (Throwable t) {   // e.g. OutOfMemoryError on a very small phone: never break logging
            status("Screenshot failed: " + t.getMessage());
        }
    }

    private enum UsbPermission {Unknown, Requested, Granted, Denied}

    // Runs on diskExecutor. fileSuffix = session suffix + recording mode (e.g. "_ZEROle5");
    // when the mode changes, the current file is closed and a new one is opened.
    private String openWaveSuffix = null;

    private void writeWaveformToFile(long timestamp, byte[] array, String fileSuffix) {
        try {
            if (waveforms_writer != null && !fileSuffix.equals(openWaveSuffix)) {
                waveforms_writer.flush();
                waveforms_writer.close();
                waveforms_writer = null;
                if (getContext() != null && WaveformsDataFile != null)
                    MediaScannerConnection.scanFile(getContext(), new String[]{WaveformsDataFile.getAbsolutePath()}, null, null);
            }
            // Lazy initialization: Only create the file when the first trigger is captured
            if (waveforms_writer == null) {
                openWaveSuffix = fileSuffix;
                String wave_file_name = "Waveforms_" + stampDisk.format(new Date(timestamp)) + fileSuffix + ".csv";
                WaveformsDataFile = new File(CountsData, wave_file_name);
                waveforms_writer = new BufferedWriter(new FileWriter(WaveformsDataFile, true), 64 * 1024);

                // Write CSV Column Header: Timestamp, P0, P1, ... P30
                StringBuilder header = new StringBuilder("Timestamp");
                for (int i = 0; i < 31; i++) {
                    header.append(",P").append(i);
                }
                header.append("\n");
                waveforms_writer.write(header.toString());
                waveforms_writer.flush();

                if (getContext() != null) {
                    MediaScannerConnection.scanFile(getContext(),
                            new String[]{WaveformsDataFile.getAbsolutePath()}, null, null);
                }
            }

            // Convert and format the 31 points as comma-separated values
            StringBuilder sb = new StringBuilder();
            sb.append(sdfDisk.format(new Date(timestamp))); // UTC formatted date (disk-thread formatter)
            for (int i = 0; i < array.length - 1; i += 2) {
                int highByte = array[i] & 0xFF;
                int lowByte = array[i + 1] & 0xFF;
                int val = (highByte << 8) | lowByte;
                sb.append(",").append(val);
            }
            sb.append("\n");

            waveforms_writer.write(sb.toString());
            // 22.11.2026: flush at most once per second instead of after every event
            long now = System.currentTimeMillis();
            if (now - lastWaveFlush >= 1000) {
                waveforms_writer.flush();
                lastWaveFlush = now;
            }

        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    // applySessionParams = true: also LNL, Baseline mode and Range (new session only)
    private boolean refreshParametersSafely(boolean applySessionParams) {
        View v = getView();
        if (v == null) return false;

        try {
            // Read UI values
            double t_min = Double.parseDouble(((EditText) v.findViewById(R.id.MinValue)).getText().toString());
            double t_max = Double.parseDouble(((EditText) v.findViewById(R.id.MaxValue)).getText().toString());
            int t_low = (int) Double.parseDouble(((EditText) v.findViewById(R.id.NoiseLowValue)).getText().toString());
            int t_range = time_range;   // set by the Range button

            // Frames = pulses per screen (each slot = pulse + next packet), 1..MAX_FRAMES;
            // empty field = default
            String fs = ((EditText) v.findViewById(R.id.FramesValue)).getText().toString().trim();
            int t_frames = fs.isEmpty() ? DEF_FRAMES : Integer.parseInt(fs);
            if (t_frames < 1 || t_frames > MAX_FRAMES) return false;

            // Baseline: empty or "auto" -> automatic (median), otherwise a manual value
            String bs = ((EditText) v.findViewById(R.id.BaselineValue)).getText().toString().trim();
            boolean t_manual = !(bs.isEmpty() || bs.equalsIgnoreCase("auto"));
            int t_base = t_manual ? (int) Double.parseDouble(bs) : baselineManualVal;

            // Unified Validation Pool
            // 24.11.2026: LNL may be below the display Min (ZERO mode sets LNL close to 0)
            if (t_max <= t_min || t_low < 0 || t_low > t_max) return false;
            if (t_manual && (t_base <= t_min || t_base > t_max)) return false;

            // ATOMIC COMMIT: Values are only applied if validation passes
            min = t_min; max = t_max;
            if (applySessionParams) {
                low_noise = t_low;
                time_range = t_range;
                baselineManual = t_manual;
                if (t_manual) baselineManualVal = t_base;
            }

            // Recalculate Geometry using the fixed HALF_WIDTH constant
            resolution = (double) window_height / (max - min);

            // Calculate the exact physical width of the 31-point frame
            frame_width = 30 * (HALF_WIDTH + 1);

            // Frames per window (display only, applied on resume and SAVE & RESTART)
            max_frames = t_frames;
            drawSignalGuides();

            // 22.11.2026 axis labels
            if (axisSigMax != null) {
                axisSigMax.setText(String.valueOf((int) max));
                axisSigMin.setText(String.valueOf((int) min));
                axisRateRange.setText("last " + time_range + " min");
                updateHeader();
            }

            return true;

        } catch (Exception e) {
            return false; // Abort refresh on any parsing error
        }
    }

}