package com.diabloglory.mobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class BackendService extends Service {
    private static final String TAG = "DIABLO";
    private static final String CHANNEL_ID = "diablo_backend_status";
    private static final int NOTIFICATION_ID = 4401;
    public static final String ACTION_STOP = "com.diabloglory.mobile.STOP_BACKEND";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean backendStarted = false;
    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopEverything();
            return START_NOT_STICKY;
        }

        try {
            Notification notification = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Throwable error) {
            Log.e(TAG, "Unable to enter foreground state", error);
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        if (!backendStarted) {
            backendStarted = true;
            acquireWakeLock();
            executor.execute(this::startPythonBackend);
        }
        return START_STICKY;
    }

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DIABLO:Backend");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        } catch (Throwable error) {
            Log.w(TAG, "Wake lock unavailable", error);
        }
    }

    private void startPythonBackend() {
        try {
            File backendDir = new File(getFilesDir(), "diablo_backend");
            installBackendAssets(backendDir);
            if (!Python.isStarted()) Python.start(new AndroidPlatform(getApplicationContext()));
            Python.getInstance().getModule("embedded_runner").callAttr("run", backendDir.getAbsolutePath());
        } catch (Throwable error) {
            Log.e(TAG, "Local Python backend failed", error);
            String message = error.getMessage();
            if (message == null || message.trim().isEmpty()) message = error.getClass().getSimpleName();
            final String errorMessage = message;
            mainHandler.post(() -> {
                NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                manager.notify(NOTIFICATION_ID, buildErrorNotification(errorMessage));
            });
        }
    }

    private void installBackendAssets(File destination) throws Exception {
        if (!destination.exists() && !destination.mkdirs()) {
            throw new IllegalStateException("Cannot create private backend directory");
        }
        File marker = new File(destination, ".bundle_version");
        String version = String.valueOf(BuildConfig.VERSION_CODE);
        if (marker.isFile() && version.equals(readText(marker))) return;

        File archive = new File(getCacheDir(), "backend-install.zip");
        try (ZipInputStream input = new ZipInputStream(getAssets().open("backend.zip"))) {
            ZipEntry entry;
            String root = destination.getCanonicalPath() + File.separator;
            while ((entry = input.getNextEntry()) != null) {
                File output = new File(destination, entry.getName());
                if (!output.getCanonicalPath().startsWith(root)) {
                    throw new SecurityException("Invalid backend asset path");
                }
                if (entry.isDirectory()) {
                    if (!output.exists() && !output.mkdirs()) throw new IllegalStateException("Cannot create backend folder");
                } else {
                    File parent = output.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw new IllegalStateException("Cannot create backend folder");
                    }
                    try (FileOutputStream stream = new FileOutputStream(output)) {
                        byte[] buffer = new byte[16384];
                        int count;
                        while ((count = input.read(buffer)) != -1) stream.write(buffer, 0, count);
                    }
                }
                input.closeEntry();
            }
        }
        try (FileOutputStream output = new FileOutputStream(marker)) {
            output.write(version.getBytes("UTF-8"));
        }
    }

    private String readText(File file) throws Exception {
        byte[] data = new byte[(int) file.length()];
        try (java.io.FileInputStream input = new java.io.FileInputStream(file)) {
            int offset = 0, count;
            while (offset < data.length && (count = input.read(data, offset, data.length - offset)) > 0) offset += count;
        }
        return new String(data, "UTF-8");
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "DIABLO GLORY Backend", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Shows when the local DIABLO GLORY backend is running");
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        PendingIntent openIntent = PendingIntent.getActivity(
            this, 1, new Intent(this, MainActivity.class),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stopIntent = PendingIntent.getService(
            this, 2, new Intent(this, BackendService.class).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("DIABLO GLORY IS RUNNING")
            .setContentText("Phone backend active • Tap STOP to shut down")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, "STOP", stopIntent)
            .build();
    }

    private Notification buildErrorNotification(String message) {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("DIABLO GLORY backend error")
            .setContentText(message.length() > 100 ? message.substring(0, 100) : message)
            .setOngoing(false)
            .build();
    }

    private void stopEverything() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        mainHandler.postDelayed(() -> Process.killProcess(Process.myPid()), 250);
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) { }
        executor.shutdownNow();
        super.onDestroy();
    }
}
