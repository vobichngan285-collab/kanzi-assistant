package com.vobich.bluestar.qwenintegrated;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

/** Bounded metadata-only trace, shared by camera worker, UI and accessibility service. */
final class QuickTrace {
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("quick_trace_v016",Context.MODE_PRIVATE);}
    static synchronized void add(Context c,String status){
        SharedPreferences p=prefs(c);
        String line="wall="+System.currentTimeMillis()+" elapsed="+SystemClock.elapsedRealtime()+" "+status+"\n";
        String v=p.getString("trace","")+line;
        if(v.length()>24000){int cut=v.indexOf('\n',v.length()-24000);v=cut<0?line:v.substring(cut+1);}
        p.edit().putString("trace",v).apply();
    }
    static synchronized String read(Context c){return prefs(c).getString("trace","NO_QUICK_EVENTS\n");}
    static synchronized void clear(Context c){prefs(c).edit().clear().apply();}
}
