package dev.connex.pad;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;

/** Session state and commands are accessed on the app's main thread. */
public final class SessionService extends Service {
    private static final String CHANNEL = "controller_session";
    private static final String STOP = "dev.connex.pad.STOP";
    static Link link;
    static String failure;
    static boolean focused;
    private Notification.Builder notice;
    private String lastText;
    private Link owned;
    private final ControllerMotion motion = new ControllerMotion();
    private final Handler handler = new Handler();

    static void start(Context context, Link next) {
        if (link != null) return;
        context.startForegroundService(new Intent(context, SessionService.class));
        failure = null;
        link = next;
        next.start();
    }

    static void end(Context context) {
        failure = null;
        if (link != null) {
            link.finish();
            link = null;
            GamepadAccess.sync();
        }
        context.stopService(new Intent(context, SessionService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Conexão ao PC",
                NotificationManager.IMPORTANCE_LOW));
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, SessionService.class).setAction(STOP), flags);
        notice = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("ConneX · sessão com o PC")
                .setContentText("Abra o ConneX para enviar comandos do controle.")
                .setContentIntent(open).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Encerrar conexão", stop).build());
        startForeground(1, notice.build());
    }

    private String captureStatus() {
        if (GamepadAccess.armed()) return GamepadAccess.status();
        return focused ? "Controle disponível na janela do ConneX." : "Captura pausada. Abra o ConneX para enviar comandos.";
    }

    private final Runnable check = new Runnable() {
        @Override public void run() {
            if (owned == null || owned != link) return;
            if (owned.isAlive()) {
                motion.refresh();
                String text = captureStatus() + " Movimento: " + motion.status + ".";
                if (!text.equals(lastText)) {
                    lastText = text;
                    getSystemService(NotificationManager.class).notify(1, notice.setContentText(text).build());
                }
                handler.postDelayed(this, 1000);
            }
            else {
                failure = owned.status;
                link = null;
            GamepadAccess.sync();
                stopSelf();
            }
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        handler.removeCallbacks(check);
        owned = link;
        if (intent != null && STOP.equals(intent.getAction())) end(this);
        else if (owned == null) stopSelf(startId);
        else handler.post(check);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(check);
        if (owned != null && owned == link) {
            owned.finish();
            link = null;
            GamepadAccess.sync();
        }
        motion.close();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}