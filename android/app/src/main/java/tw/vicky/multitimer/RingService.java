package tw.vicky.multitimer;

import android.app.AlarmManager;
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
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import androidx.core.app.NotificationCompat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 計時中守護 + 響鈴，同一個前景服務。 */
public class RingService extends Service {
    static final Set<Integer> ringing = Collections.synchronizedSet(new LinkedHashSet<>());
    private static final String CH_RING = "timer_ring_v2";
    private static final String CH_WATCH = "timer_watch";

    private static class Watch { long at; String title; String sound; long interval; long ringMs; Runnable r; }
    private final Map<Integer, Watch> watches = new HashMap<>();
    private final Map<Integer, String> titles = new LinkedHashMap<>();

    private MediaPlayer mp;
    private Ringtone rt;
    private String curSound;
    private Vibrator vib;
    private PowerManager.WakeLock wl;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable autoStop = this::stopRinging;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : null;
        int id = intent != null ? intent.getIntExtra("id", 0) : 0;
        String title = intent != null ? intent.getStringExtra("title") : null;
        String sound = intent != null ? intent.getStringExtra("sound") : null;
        if (title == null) title = "計時器";
        if (sound == null || sound.isEmpty()) sound = "beep";

        long interval = intent != null ? intent.getLongExtra("interval", 0) : 0;
        long ringMs = intent != null ? intent.getLongExtra("ringMs", 0) : 0;
        if ("WATCH".equals(act)) {
            addWatch(id, intent.getLongExtra("at", 0), title, sound, interval, ringMs);
        } else if ("UNWATCH".equals(act)) {
            removeWatch(id);
        } else if ("STOP".equals(act) || "STOPRING".equals(act)) {
            stopRinging();
        } else {
            long at = intent != null ? intent.getLongExtra("at", 0) : 0;
            Watch cur = watches.get(id);
            if (at > 0 && cur != null && cur.at > at) {
                Diag.log(this, "系統鬧鐘 #" + id + " 已由 App 處理，略過");
            } else {
                if (at > 0) Diag.log(this, String.format(Locale.TAIWAN, "系統鬧鐘到 #%d（延遲 %.1f 秒）", id, (System.currentTimeMillis() - at) / 1000.0));
                fire(id, at, title, sound, interval, ringMs);
            }
        }
        updateOrStop();
        return START_NOT_STICKY;
    }

    // ---------- 計時中守護 ----------
    private void addWatch(int id, long at, String title, String sound, long interval, long ringMs) {
        removeWatch(id);
        Watch w = new Watch(); w.at = at; w.title = title; w.sound = sound; w.interval = interval; w.ringMs = ringMs;
        w.r = () -> {
            watches.remove(id);
            Diag.log(this, String.format(Locale.TAIWAN, "App 準時響 #%d（誤差 %.1f 秒）", id, (System.currentTimeMillis() - at) / 1000.0));
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            am.cancel(AlarmReceiver.pending(this, id, "", ""));
            fire(id, at, title, sound, interval, ringMs);
            updateOrStop();
        };
        watches.put(id, w);
        h.postDelayed(w.r, Math.max(0, at - System.currentTimeMillis()));
    }

    /** 時間到：響鈴；重複的話排下一輪。 */
    private void fire(int id, long at, String title, String sound, long interval, long ringMs) {
        ring(id, title, sound, ringMs);
        if (interval > 0) {
            long next = (at > 0 ? at : System.currentTimeMillis()) + interval;
            long now = System.currentTimeMillis();
            while (next <= now) next += interval;
            TimerPlugin.setAlarm(this, id, next, title, sound, interval, ringMs);
            addWatch(id, next, title, sound, interval, ringMs);
            Diag.log(this, "下一輪 #" + id + " " + new SimpleDateFormat("HH:mm:ss", Locale.TAIWAN).format(new Date(next)));
        }
    }

    private void removeWatch(int id) {
        Watch w = watches.remove(id);
        if (w != null) h.removeCallbacks(w.r);
    }

    // ---------- 響鈴 ----------
    private void ring(int id, String title, String sound, long ringMs) {
        removeWatch(id);
        ringing.add(id);
        titles.put(id, title);
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            Diag.log(this, "開始響鈴 #" + id + "，鬧鐘音量 " + am.getStreamVolume(AudioManager.STREAM_ALARM) + "/" + am.getStreamMaxVolume(AudioManager.STREAM_ALARM));
        } catch (Throwable e) { }
        startSound(sound);
        h.removeCallbacks(autoStop);
        h.postDelayed(autoStop, ringMs > 0 ? ringMs : 2 * 60 * 1000L);
    }

    private void stopRinging() {
        h.removeCallbacks(autoStop);
        if (mp != null) { try { mp.stop(); mp.release(); } catch (Throwable e) { } mp = null; }
        if (rt != null) { try { rt.stop(); } catch (Throwable e) { } rt = null; }
        if (vib != null) { vib.cancel(); vib = null; }
        curSound = null;
        ringing.clear();
        titles.clear();
        updateOrStop();
    }

    private void updateOrStop() {
        boolean isRinging = !ringing.isEmpty();
        if (!isRinging && watches.isEmpty()) {
            releaseWake();
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true);
            stopSelf();
            return;
        }
        holdWake();
        try {
            Notification n = isRinging ? ringNotification() : watchNotification();
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK | ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else if (Build.VERSION.SDK_INT >= 29)
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(1, n);
        } catch (Throwable e) {
            Diag.log(this, "前景通知失敗：" + e);
            if (isRinging) {
                for (Map.Entry<Integer, String> en : titles.entrySet()) AlarmReceiver.fallback(this, en.getKey(), en.getValue());
            }
        }
    }

    private void holdWake() {
        long until = 3 * 60 * 1000L;
        for (Watch w : watches.values()) until = Math.max(until, w.at - System.currentTimeMillis() + 3 * 60 * 1000L);
        try {
            if (wl == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "multitimer:watch");
                wl.setReferenceCounted(false);
            }
            wl.acquire(until);
        } catch (Throwable e) { }
    }

    private void releaseWake() {
        try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable e) { }
    }

    private void ensureChannels() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(CH_RING) == null) {
            NotificationChannel ch = new NotificationChannel(CH_RING, "計時器響鈴", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("計時器時間到（鈴聲由 App 以鬧鐘音量播放）");
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }
        if (nm.getNotificationChannel(CH_WATCH) == null) {
            NotificationChannel ch = new NotificationChannel(CH_WATCH, "計時中", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("有計時器在跑時顯示，讓時間到能準時響");
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    private PendingIntent openPi() {
        Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification ringNotification() {
        ensureChannels();
        PendingIntent stopPi = PendingIntent.getService(this, 1, new Intent(this, RingService.class).setAction("STOP"), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String body = String.join("、", new ArrayList<>(titles.values()));
        return new NotificationCompat.Builder(this, CH_RING)
                .setSmallIcon(R.drawable.ic_stat_notify)
                .setColor(0xFFFF8F86)
                .setContentTitle("⏰ 時間到")
                .setContentText(body)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setContentIntent(openPi())
                .setFullScreenIntent(openPi(), true)
                .addAction(0, "停止響鈴", stopPi)
                .build();
    }

    private Notification watchNotification() {
        ensureChannels();
        List<Watch> list = new ArrayList<>(watches.values());
        Collections.sort(list, (a, b) -> Long.compare(a.at, b.at));
        SimpleDateFormat f = new SimpleDateFormat("HH:mm:ss", Locale.TAIWAN);
        StringBuilder sb = new StringBuilder();
        for (Watch w : list) { if (sb.length() > 0) sb.append("、"); sb.append(w.title).append(" ").append(f.format(new Date(w.at))); }
        Watch first = list.get(0);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CH_WATCH)
                .setSmallIcon(R.drawable.ic_stat_notify)
                .setColor(0xFFFF8F86)
                .setContentTitle("計時中 · " + list.size() + " 個")
                .setContentText(sb.toString())
                .setStyle(new NotificationCompat.BigTextStyle().bigText(sb.toString()))
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPi())
                .setWhen(first.at)
                .setShowWhen(true);
        if (Build.VERSION.SDK_INT >= 24) b.setUsesChronometer(true).setChronometerCountDown(true);
        return b.build();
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
            try { mp.stop(); mp.release(); } catch (Throwable e) { }
            mp = null;
        }
        curSound = sound;
        if (mp == null && rt == null) {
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
        h.removeCallbacksAndMessages(null);
        if (mp != null) { try { mp.stop(); mp.release(); } catch (Throwable e) { } mp = null; }
        if (rt != null) { try { rt.stop(); } catch (Throwable e) { } rt = null; }
        if (vib != null) { vib.cancel(); vib = null; }
        releaseWake();
        ringing.clear();
        titles.clear();
        watches.clear();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
