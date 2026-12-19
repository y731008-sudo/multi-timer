package tw.vicky.multitimer;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class Diag {
    public static synchronized void log(Context c, String msg) {
        try {
            SharedPreferences p = c.getSharedPreferences("diag", Context.MODE_PRIVATE);
            String old = p.getString("log", "");
            String line = new SimpleDateFormat("MM/dd HH:mm:ss", Locale.TAIWAN).format(new Date()) + "  " + msg;
            String all = line + "\n" + old;
            String[] parts = all.split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(40, parts.length); i++) sb.append(parts[i]).append("\n");
            p.edit().putString("log", sb.toString()).apply();
        } catch (Exception e) { }
    }
    public static String get(Context c) { return c.getSharedPreferences("diag", Context.MODE_PRIVATE).getString("log", ""); }
    public static void clear(Context c) { c.getSharedPreferences("diag", Context.MODE_PRIVATE).edit().clear().apply(); }
}
