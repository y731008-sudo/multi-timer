package tw.vicky.multitimer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

public class AlarmReceiver extends BroadcastReceiver {
    static PendingIntent pending(Context c, int id, String title, String sound) { return pending(c, id, title, sound, 0, 0, 0); }

    static PendingIntent pending(Context c, int id, String title, String sound, long at, long interval, long ringMs) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction("tw.vicky.multitimer.ALARM");
        i.setData(Uri.parse("timer://" + id));
        i.putExtra("id", id);
        i.putExtra("title", title);
        i.putExtra("sound", sound);
        i.putExtra("at", at);
        i.putExtra("interval", interval);
        i.putExtra("ringMs", ringMs);
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        int id = intent.getIntExtra("id", 0);
        String title = intent.getStringExtra("title");
                Intent s = new Intent(c, RingService.class);
        s.putExtra("id", id);
        s.putExtra("title", title);
        s.putExtra("sound", intent.getStringExtra("sound"));
        s.putExtra("at", intent.getLongExtra("at", 0));
        s.putExtra("interval", intent.getLongExtra("interval", 0));
        s.putExtra("ringMs", intent.getLongExtra("ringMs", 0));
        try {
            ContextCompat.startForegroundService(c, s);
        } catch (Throwable e) {
            Diag.log(c, "啟動響鈴服務失敗：" + e);
            fallback(c, id, title);
        }
    }

    static void fallback(Context c, int id, String title) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            Uri alarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (alarm == null) alarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("timer_fallback") == null) {
                NotificationChannel ch = new NotificationChannel("timer_fallback", "計時器響鈴（備用）", NotificationManager.IMPORTANCE_HIGH);
                ch.setSound(alarm, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
                ch.enableVibration(true);
                ch.setVibrationPattern(new long[]{0, 600, 400, 600, 400, 600});
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            NotificationCompat.Builder b = new NotificationCompat.Builder(c, "timer_fallback")
                    .setSmallIcon(R.drawable.ic_stat_notify)
                    .setContentTitle("⏰ 時間到")
                    .setContentText(title == null ? "計時器" : title)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setSound(alarm)
                    .setContentIntent(pi)
                    .setFullScreenIntent(pi, true)
                    .setAutoCancel(true);
            Notification n = b.build();
            n.flags |= Notification.FLAG_INSISTENT;
            nm.notify(10000 + id, n);
            Diag.log(c, "已改用備用通知鈴聲");
        } catch (Throwable e) {
            Diag.log(c, "備用通知也失敗：" + e);
        }
    }
}
