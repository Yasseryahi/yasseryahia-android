package com.yasseryahia.coach;

import android.annotation.SuppressLint;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Locale;

/**
 * بيسجّل الـ GPS (كل ثانية) والحسّاسات (تسارع + دوران، حوالي ٢٠ مرة في الثانية) في ملفين CSV
 * بنفس ساعة الفيديو (t_ms من أول التسجيل) — علشان نعرف السرعة والفرامل في كل لحظة من الحصة.
 */
public class SensorLogger implements SensorEventListener, LocationListener {
    private final Context ctx;
    private BufferedWriter gps, imu;
    private long t0;
    private HandlerThread thread;
    private Handler handler;
    private long lastAcc, lastGyr;
    private volatile Location last;
    private int gpsCount;

    public SensorLogger(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    public Location lastLocation() { return last; }
    public int gpsCount() { return gpsCount; }

    @SuppressLint("MissingPermission")
    public void start(File dir, String base) throws IOException {
        t0 = SystemClock.elapsedRealtime();
        gpsCount = 0;
        gps = new BufferedWriter(new FileWriter(new File(dir, base + "_gps.csv")));
        gps.write("t_ms,wall_ms,lat,lng,speed_kmh,bearing,accuracy_m\n");
        imu = new BufferedWriter(new FileWriter(new File(dir, base + "_imu.csv")));
        imu.write("t_ms,type,x,y,z\n");
        thread = new HandlerThread("sensors");
        thread.start();
        handler = new Handler(thread.getLooper());
        SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        Sensor acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        Sensor gyr = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (acc != null) sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME, handler);
        if (gyr != null) sm.registerListener(this, gyr, SensorManager.SENSOR_DELAY_GAME, handler);
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, thread.getLooper());
        } catch (Exception ignored) { }
    }

    public void stop() {
        try { ((SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE)).unregisterListener(this); } catch (Exception ignored) { }
        try { ((LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE)).removeUpdates(this); } catch (Exception ignored) { }
        if (handler != null) {
            handler.post(() -> {
                try { if (gps != null) gps.close(); } catch (IOException ignored) { }
                try { if (imu != null) imu.close(); } catch (IOException ignored) { }
                gps = null; imu = null;
                thread.quitSafely();
            });
        }
    }

    @Override public void onSensorChanged(SensorEvent e) {
        long t = SystemClock.elapsedRealtime() - t0;
        boolean isAcc = e.sensor.getType() == Sensor.TYPE_ACCELEROMETER;
        if (isAcc) { if (t - lastAcc < 50) return; lastAcc = t; } else { if (t - lastGyr < 50) return; lastGyr = t; }
        try {
            if (imu != null) imu.write(String.format(Locale.US, "%d,%s,%.3f,%.3f,%.3f\n", t, isAcc ? "a" : "g", e.values[0], e.values[1], e.values[2]));
        } catch (IOException ignored) { }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    @Override public void onLocationChanged(Location l) {
        last = l;
        gpsCount++;
        long t = SystemClock.elapsedRealtime() - t0;
        try {
            if (gps != null) gps.write(String.format(Locale.US, "%d,%d,%.7f,%.7f,%.1f,%.0f,%.0f\n", t, System.currentTimeMillis(),
                    l.getLatitude(), l.getLongitude(), l.getSpeed() * 3.6f, l.getBearing(), l.getAccuracy()));
        } catch (IOException ignored) { }
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }
}
