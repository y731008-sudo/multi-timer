package tw.vicky.multitimer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.media.AudioManager;
import android.os.Build;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import androidx.core.app.NotificationCompat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class RingService extends Service {
    static final Set<Integer> ringing = Collections.synchronizedSet(new LinkedHashSet<>());
    private final Map<Integer, String> titles = new LinkedHashMap<>();
    private static final String CH = "timer_ring_v2";
    private MediaPlayer mp;
    private Ringtone rt;
    private String curSound;
    private Vibrator vib;
    private PowerManager.WakeLock wl;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable autoStop = this::stopSelf;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "STOP".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        int id = intent != null ? intent.getIntExtra("id", 0) : 0;
        String title = intent != null ? intent.getStringExtra("title") : null;
        if (title == null) title = "計時器";
        ringing.add(id);
        titles.put(id, title);

        Diag.log(this, "響鈴服務開始 #" + id);
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(1, n);
            Diag.log(this, "前景通知 OK");
        } catch (Throwable e) {
            Diag.log(this, "前景通知失敗：" + e);
            AlarmReceiver.fallback(this, id, title);
        }
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            Diag.log(this, "鬧鐘音量 " + am.getStreamVolume(AudioManager.STREAM_ALARM) + "/" + am.getStreamMaxVolume(AudioManager.STREAM_ALARM));
        } catch (Throwable e) { }

        if (wl == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "multitimer:ring");
            wl.acquire(3 * 60 * 1000L);
        }
        String sound = intent != null ? intent.getStringExtra("sound") : null;
        startSound(sound == null ? "beep" : sound);
        h.removeCallbacks(autoStop);
        h.postDelayed(autoStop, 2 * 60 * 1000L);
        return START_NOT_STICKY;
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
            NotificationChannel ch = new NotificationChannel(CH, "計時器響鈴", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("計時器時間到（鈴聲由 App 以鬧鐘音量播放）");
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            ch.setBypassDnd(true);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stopPi = PendingIntent.getService(this, 1, new Intent(this, RingService.class).setAction("STOP"), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String body = String.join("、", new ArrayList<>(titles.values()));
        return new NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat_notify)
                .setColor(0xFFC8371E)
                .setContentTitle("⏰ 時間到")
                .setContentText(body)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setContentIntent(openPi)
                .setFullScreenIntent(openPi, true)
                .addAction(0, "停止響鈴", stopPi)
                .build();
    }

    private int soundRes(String name) {
        if (!"beep".equals(name)) {
            int r = getResources().getIdentifier("snd_" + name, "raw", getPackageName());
            if (r != 0) return r;
        }
        return R.raw.timer_alarm;
    }

    private void startSound(String sound) {
        if (mp != null && !sound.equals(curSound)) {
            try { mp.stop(); mp.release(); } catch (Exception e) { }
            mp = null;
        }
        curSound = sound;
        if (mp == null) {
            try {
                mp = new MediaPlayer();
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
                AssetFileDescriptor afd = getResources().openRawResourceFd(soundRes(sound));
                mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                afd.close();
                mp.setLooping(true);
                mp.prepare();
                mp.start();
                Diag.log(this, "鈴聲播放中（" + sound + "）");
            } catch (Throwable e) {
                Diag.log(this, "鈴聲檔播放失敗：" + e + "，改用系統鬧鈴");
                try { if (mp != null) mp.release(); } catch (Throwable x) { }
                mp = null;
                try {
                    Uri u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
                    if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
                    rt = RingtoneManager.getRingtone(this, u);
                    rt.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
                    if (Build.VERSION.SDK_INT >= 28) rt.setLooping(true);
                    rt.play();
                    Diag.log(this, "系統鬧鈴播放中");
                } catch (Throwable x) { Diag.log(this, "系統鬧鈴也失敗：" + x); }
            }
        }
        if (vib == null) {
            vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null && vib.hasVibrator()) {
                long[] p = {0, 600, 400, 600, 400, 600, 1200};
                AudioAttributes aa = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build();
                if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createWaveform(p, 0), aa);
                else vib.vibrate(p, 0, aa);
            }
        }
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(autoStop);
        if (mp != null) { try { mp.stop(); mp.release(); } catch (Exception e) { } mp = null; }
        if (rt != null) { try { rt.stop(); } catch (Throwable e) { } rt = null; }
        if (vib != null) { vib.cancel(); vib = null; }
        if (wl != null && wl.isHeld()) wl.release();
        ringing.clear();
        titles.clear();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
