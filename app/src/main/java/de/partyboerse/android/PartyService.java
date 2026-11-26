package de.partyboerse.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import de.partyboerse.R;
import de.partyboerse.core.Hub;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;

/**
 * Läuft im Vordergrund und hält den Spielserver am Leben – auch bei ausgeschaltetem Bildschirm.
 */
public class PartyService extends Service {
  public static final String ACTION_STOP = "de.partyboerse.STOP";
  private static final String CHANNEL = "partyboerse";
  private static final int NOTIFICATION_ID = 1;

  /** Laufender Server (für die Activity) */
  public static volatile Hub hub;
  public static volatile String startError;

  private PowerManager.WakeLock wakeLock;
  private WifiManager.WifiLock wifiLock;

  @Override
  public void onCreate() {
    super.onCreate();
    createChannel();
    startInForeground();
    acquireLocks();
    new Thread(this::startHub, "pb-start").start();
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent != null && ACTION_STOP.equals(intent.getAction())) {
      stopForeground(true);
      stopSelf();
      return START_NOT_STICKY;
    }
    return START_STICKY;
  }

  private void startHub() {
    if (hub != null) return;
    try {
      final Context ctx = getApplicationContext();
      Hub h = new Hub(path -> readAsset(ctx, path), new File(getFilesDir(), "partyboerse"));
      h.start();
      hub = h;
      startError = null;
    } catch (IOException e) {
      startError = "Server konnte nicht starten: " + e.getMessage();
    }
  }

  private static byte[] readAsset(Context ctx, String path) throws IOException {
    try (InputStream in = ctx.getAssets().open(path)) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[16384];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      return out.toByteArray();
    }
  }

  private void createChannel() {
    NotificationManager nm = getSystemService(NotificationManager.class);
    if (nm == null) return;
    NotificationChannel ch = new NotificationChannel(CHANNEL, "Partybörse-Server", NotificationManager.IMPORTANCE_LOW);
    ch.setDescription("Zeigt an, dass die Party läuft");
    ch.setShowBadge(false);
    nm.createNotificationChannel(ch);
  }

  private void startInForeground() {
    Intent open = new Intent(this, MainActivity.class);
    open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    PendingIntent openPi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    Intent stop = new Intent(this, PartyService.class).setAction(ACTION_STOP);
    PendingIntent stopPi = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    Notification n = new Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat)
        .setContentTitle("Partybörse läuft")
        .setContentText("Die Börse ist offen – tippen zum Öffnen")
        .setContentIntent(openPi)
        .setOngoing(true)
        .addAction(new Notification.Action.Builder(null, "Party beenden", stopPi).build())
        .build();
    if (Build.VERSION.SDK_INT >= 34) {
      startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
    } else {
      startForeground(NOTIFICATION_ID, n);
    }
  }

  @SuppressWarnings("deprecation")
  private void acquireLocks() {
    PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
    if (pm != null) {
      wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "partyboerse:server");
      wakeLock.setReferenceCounted(false);
      wakeLock.acquire(12 * 60 * 60 * 1000L);
    }
    WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    if (wm != null) {
      wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "partyboerse:wifi");
      wifiLock.setReferenceCounted(false);
      wifiLock.acquire();
    }
  }

  @Override
  public void onDestroy() {
    Hub h = hub;
    hub = null;
    if (h != null) h.stop();
    if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
    if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
    super.onDestroy();
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }
}
