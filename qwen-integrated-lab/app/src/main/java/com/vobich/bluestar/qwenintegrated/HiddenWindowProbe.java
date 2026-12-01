package com.vobich.bluestar.qwenintegrated;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.content.Intent;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.List;

/** Bounded per-photo diagnostic. No captures, clicks, gestures, or exported chat text. */
final class HiddenWindowProbe {
    static void returnToBlueStar(AccessibilityService service,SharedPreferences p) {
        if(!p.getBoolean("hidden_probe_requested",false)
            ||System.currentTimeMillis()>p.getLong("hidden_probe_until_wall",0L))return;
        p.edit().putBoolean("hidden_probe_return_launched",true)
            .putString("hidden_probe_status","RETURN_START_REQUESTED").commit();
        try {
            Intent i=new Intent(service,LabActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            service.startActivity(i);
            p.edit().putString("hidden_probe_status","RETURN_START_ACCEPTED_VERIFY_FOREGROUND").apply();
        }catch(Exception e){
            p.edit().putBoolean("hidden_probe_return_launched",false)
                .putString("hidden_probe_status","RETURN_BLOCKED_"+e.getClass().getSimpleName()).apply();
        }
    }
    static AccessibilityNodeInfo qwenWindow(AccessibilityService service,SharedPreferences p) {
        List<AccessibilityWindowInfo> windows=service.getWindows();
        int total=windows==null?0:windows.size(),matched=0;
        AccessibilityNodeInfo matchedRoot=null;
        if(windows!=null)for(AccessibilityWindowInfo window:windows){
            AccessibilityNodeInfo root=null;
            try{
                root=window.getRoot();
                if(root!=null && root.getPackageName()!=null
                    &&"com.aliyun.tongyi".contentEquals(root.getPackageName())){
                    matched++;
                    if(matchedRoot==null)matchedRoot=AccessibilityNodeInfo.obtain(root);
                }
            }catch(Exception ignored){}
            finally{if(root!=null)root.recycle();}
        }
        boolean front=p.getBoolean("hidden_probe_bluestar_foreground",false);
        if(front && matched>0)
            p.edit().putInt("hidden_probe_qwen_seen_after_return",
                p.getInt("hidden_probe_qwen_seen_after_return",0)+1).apply();
        long now=SystemClock.elapsedRealtime();
        long last=p.getLong("hidden_probe_last_sample_elapsed",0L);
        if(now-last>1500L){
            String status=front?(matched>0?"QWEN_WINDOW_ACCESSIBLE_AFTER_RETURN":"NO_QWEN_WINDOW_AFTER_RETURN")
                :"WAITING_FOR_BLUESTAR_FOREGROUND";
            String trace=p.getString("hidden_probe_trace","");
            if(trace.length()>10000)trace=trace.substring(trace.length()-7000);
            String line="elapsed_ms="+(now-p.getLong("observe_start_elapsed",now))
                +" stage="+status+" interactive_windows="+total+" qwen_windows="+matched
                +" blueStar_foreground="+front+" answer_changes="+p.getInt("answer_change_count",0)+"\\n";
            p.edit().putLong("hidden_probe_last_sample_elapsed",now)
                .putString("hidden_probe_trace",trace+line)
                .putString("hidden_probe_status",status).apply();
        }
        return matchedRoot;
    }
}
