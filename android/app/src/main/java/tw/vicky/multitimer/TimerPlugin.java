package tw.vicky.multitimer;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "TimerNative")
public class TimerPlugin extends Plugin {

    static boolean setAlarm(Context c, int id, long at, String title, String sound, long interval, long ringMs) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = AlarmReceiver.pending(c, id, title, sound, at, interval, ringMs);
        Intent open = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent show = PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        if (exact) am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        return exact;
    }

    private static long num(PluginCall call, String k) {
        Object o = call.getData().opt(k);
        return o instanceof Number ? ((Number) o).longValue() : 0;
    }

    @PluginMethod
    public void schedule(PluginCall call) {
        Context c = getContext();
        int id = call.getInt("id", 0);
        long at = num(call, "at");
        if (at <= 0) { Diag.log(c, "排程失敗：沒有收到時間"); call.reject("no time"); return; }
        long interval = num(call, "interval");
        long ringMs = num(call, "ringMs");
        String title = call.getString("title", "計時器");
        String sound = call.getString("sound", "beep");
        boolean exact = setAlarm(c, id, at, title, sound, interval, ringMs);
        Diag.log(c, "已排定 #" + id + "「" + title + "」 " + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.TAIWAN).format(new java.util.Date(at)) + (exact ? "（精準）" : "（非精準）") + (interval > 0 ? " 重複" : ""));
        Intent w = new Intent(c, RingService.class).setAction("WATCH");
        w.putExtra("id", id); w.putExtra("at", at); w.putExtra("title", title); w.putExtra("sound", sound);
        w.putExtra("interval", interval); w.putExtra("ringMs", ringMs);
        try { androidx.core.content.ContextCompat.startForegroundService(c, w); }
        catch (Throwable e) { Diag.log(c, "計時中守護啟動失敗：" + e); }
        JSObject r = new JSObject(); r.put("exact", exact); call.resolve(r);
    }

    @PluginMethod
    public void cancel(PluginCall call) {
        Context c = getContext();
        int id = call.getInt("id", 0);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(AlarmReceiver.pending(c, id, "", ""));
        send(c, new Intent(c, RingService.class).setAction("UNWATCH").putExtra("id", id));
        call.resolve();
    }

    @PluginMethod
    public void stopRing(PluginCall call) {
        Context c = getContext();
        send(c, new Intent(c, RingService.class).setAction("STOPRING"));
        call.resolve();
    }

    private static void send(Context c, Intent i) {
        try { c.startService(i); }
        catch (Throwable e) {
            try { androidx.core.content.ContextCompat.startForegroundService(c, i); } catch (Throwable x) { }
        }
    }

    @PluginMethod
    public void getRinging(PluginCall call) {
        JSArray a = new JSArray();
        synchronized (RingService.ringing) { for (Integer i : RingService.ringing) a.put(i); }
        JSObject r = new JSObject(); r.put("ids", a); call.resolve(r);
    }

    @PluginMethod
    public void testRing(PluginCall call) {
        Context c = getContext();
        Diag.log(c, "按下測試鈴聲");
        Intent s = new Intent(c, RingService.class);
        s.putExtra("id", -1);
        s.putExtra("title", "測試鈴聲");
        s.putExtra("sound", call.getString("sound", "beep"));
        try { androidx.core.content.ContextCompat.startForegroundService(c, s); }
        catch (Throwable e) { Diag.log(c, "測試啟動失敗：" + e); AlarmReceiver.fallback(c, -1, "測試鈴聲"); }
        call.resolve();
    }

    @PluginMethod
    public void diag(PluginCall call) {
        Context c = getContext();
        JSObject r = new JSObject();
        r.put("log", Diag.get(c));
        try {
            android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            r.put("alarmVol", am.getStreamVolume(android.media.AudioManager.STREAM_ALARM));
            r.put("alarmMax", am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM));
        } catch (Throwable e) { }
        AlarmManager al = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        AlarmManager.AlarmClockInfo n = al.getNextAlarmClock();
        r.put("next", n == null ? 0 : n.getTriggerTime());
        r.put("sdk", Build.VERSION.SDK_INT);
        r.put("model", Build.MANUFACTURER + " " + Build.MODEL);
        r.put("version", BuildConfig.VERSION_NAME);
        call.resolve(r);
    }

    @PluginMethod
    public void clearLog(PluginCall call) { Diag.clear(getContext()); call.resolve(); }

    @PluginMethod
    public void canExact(PluginCall call) {
        AlarmManager am = (AlarmManager) getContext().getSystemService(Context.ALARM_SERVICE);
        JSObject r = new JSObject();
        r.put("granted", Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms());
        call.resolve(r);
    }

    @PluginMethod
    public void openExactSettings(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 31) {
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { getContext().startActivity(i); } catch (Exception e) { }
        }
        call.resolve();
    }

    @PluginMethod
    public void openBatterySettings(PluginCall call) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getContext().getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { getContext().startActivity(i); } catch (Exception e) { }
        call.resolve();
    }
}
