package tw.vicky.multitimer;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import androidx.core.content.ContextCompat;

public class AlarmReceiver extends BroadcastReceiver {
    static PendingIntent pending(Context c, int id, String title, String sound) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction("tw.vicky.multitimer.ALARM");
        i.setData(Uri.parse("timer://" + id));
        i.putExtra("id", id);
        i.putExtra("title", title);
        i.putExtra("sound", sound);
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        Intent s = new Intent(c, RingService.class);
        s.putExtra("id", intent.getIntExtra("id", 0));
        s.putExtra("title", intent.getStringExtra("title"));
        s.putExtra("sound", intent.getStringExtra("sound"));
        ContextCompat.startForegroundService(c, s);
    }
}
