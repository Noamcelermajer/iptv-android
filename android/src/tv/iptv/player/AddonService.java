package tv.iptv.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/** Keeps the addon server up while another app plays from it. Off until it is turned on in Settings. */
public class AddonService extends Service {
    private static final String CHANNEL = "addon";
    private AddonServer server;

    static boolean enabled() { return App.prefs.getBoolean("addon", false); }

    static void setEnabled(Context c, boolean on) {
        App.prefs.edit().putBoolean("addon", on).apply();
        if (on) startIfEnabled(c);
        else c.stopService(new Intent(c, AddonService.class));
    }

    static void startIfEnabled(Context c) {
        App.init(c);
        if (!enabled()) return;
        try {
            c.startForegroundService(new Intent(c, AddonService.class));
        } catch (RuntimeException e) {
            Log.w(Xtream.TAG, "addon service not started: " + e.getClass().getSimpleName());
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        App.init(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Stremio addon", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("IPTV addon is on")
                .setContentText("Players on this device can show your channels, movies and series.")
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, n);
        server = new AddonServer();
        server.start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) { return START_STICKY; }

    @Override
    public void onDestroy() {
        if (server != null) server.stop();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    /** After a restart of the device or an update of the app. */
    public static class Starter extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) startIfEnabled(c);
        }
    }
}
