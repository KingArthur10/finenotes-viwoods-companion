package com.finenotes.viwoods;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/**
 * Keeps the engine and FineNotes' line to it running while Obsidian is in
 * front: a foreground service, so Android leaves it be.
 */
public final class CompanionService extends Service {
    /** The app's version, as its manifest gives it. */
    static String version(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }
    private static final String CHANNEL = "companion";

    /** The running service, for the status screen; null when stopped. */
    static volatile CompanionService running;

    PreviewInk ink;
    private ControlServer server;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, CompanionService.class));
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, CompanionService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Fast ink for FineNotes", NotificationManager.IMPORTANCE_MIN));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle("FineNotes Viwoods Companion")
                .setContentText("Fast ink ready for FineNotes")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        startForeground(1, n);
        // The engine starts on FineNotes' first request (PreviewInk.setState).
        ink = new PreviewInk(this);
        server = new ControlServer(ink, version(this));
        server.start();
        running = this;
        handler.post(tick);
        Log.i(PreviewInk.TAG, "companion started");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    private void tick() {
        ink.tick();
        handler.postDelayed(tick, ink.tickDelay());
    }

    @Override
    public void onDestroy() {
        running = null;
        handler.removeCallbacks(tick);
        server.stop();
        ink.stop();
        Log.i(PreviewInk.TAG, "companion stopped");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
