package com.vobich.bluestar.qwenintegrated;

import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.List;

/**
 * Diagnostic-only answer observer. Only scans the Qwen foreground accessibility
 * tree after a photo send was explicitly authorized. No speech, no sharing,
 * no clipboard, no gestures and no network.
 *
 * The last visible Qwen user image (iv_single) serves as a dynamic anchor.
 * Extract subsequent TextView nodes in the same conversation branch. This is
 * a candidate answer, NOT yet a verified extraction of only the assistant.
 */
final class QwenAnswerObserver {
    private static final int MAX_VISIT = 650;
    private static final int MAX_CHARS = 12000;

    private static final class Candidate {
        final String path, value;
        Candidate(String p, String v){path=p;value=v;}
    }
    private static final class Scan {
        int visited;
        String lastImagePath="";
        final List<Candidate> texts=new ArrayList<>();
    }
    private static String nodeId(AccessibilityNodeInfo node) {
        String x=node.getViewIdResourceName();
        return x==null?"":x;
    }
    private static String shortClass(AccessibilityNodeInfo n) {
        CharSequence c=n.getClassName();
        if(c==null)return "";
        String s=c.toString();
        return s.substring(s.lastIndexOf('.')+1);
    }
    private static void walk(AccessibilityNodeInfo n,String path,Scan scan,int depth){
        if(n==null||scan.visited++>=MAX_VISIT||depth>24)return;
        try {
            if("iv_single".equals(nodeId(n).substring(nodeId(n).lastIndexOf('/')+1)))
                scan.lastImagePath=path;
            if("TextView".equals(shortClass(n)) && !n.isEditable()){
                CharSequence v=n.getText();
                if(v!=null && v.length()>=8 && v.length()<=MAX_CHARS
                    && !n.isPassword())
                    scan.texts.add(new Candidate(path,v.toString()));
            }
            int count=Math.min(n.getChildCount(),100);
            for(int i=0;i<count && scan.visited<MAX_VISIT;i++){
                AccessibilityNodeInfo c=n.getChild(i);
                if(c!=null) {
                    try{walk(c,path+"."+i,scan,depth+1);}
                    finally{c.recycle();}
                }
            }
        }catch(Exception ignored){}
    }
    private static String conversationPrefix(String path) {
        // Matches the conversation root .11 in previous logs but does not
        // hard-code the outer sibling index.
        String[] bits=path.split("\\.");
        if(bits.length<4)return "";
        return bits[0]+"."+bits[1]+"."+bits[2]+"."+bits[3]+".";
    }
    static String sample(AccessibilityNodeInfo root,SharedPreferences prefs) {
        if(System.currentTimeMillis()>prefs.getLong("observe_until_wall",0L))return null;
        Scan s=new Scan();
        walk(root,"0",s,0);
        if(s.lastImagePath.isEmpty()){
            prefs.edit().putString("answer_observer_status","WAITING_LAST_USER_IMAGE")
                .apply();
            return null;
        }
        String prefix=conversationPrefix(s.lastImagePath);
        StringBuilder body=new StringBuilder();
        int count=0;
        for(Candidate c:s.texts){
            if(!prefix.isEmpty() && c.path.startsWith(prefix)
                    && c.path.compareTo(s.lastImagePath)>0){
                if(body.length()+c.value.length()+1>MAX_CHARS)break;
                if(body.length()>0)body.append('\n');
                body.append(c.value);
                count++;
            }
        }
        if(count==0) {
            prefs.edit().putString("answer_observer_status","WAITING_ASSISTANT_TEXT_AFTER_IMAGE")
                .putString("answer_anchor_path",s.lastImagePath).apply();
            return null;
        }
        String text=body.toString();
        String previous=prefs.getString("answer_candidate","");
        if(text.equals(previous))return text;
        long elapsed=SystemClock.elapsedRealtime()-prefs.getLong("observe_start_elapsed",SystemClock.elapsedRealtime());
        int events=prefs.getInt("answer_change_count",0)+1;
        String type=text.startsWith(previous)?"APPEND":previous.isEmpty()?"FIRST":"REWRITE_OR_REORDER";
        int delta=type.equals("APPEND")?text.length()-previous.length():text.length();
        String line="t_ms="+elapsed+" change="+events+" kind="+type+" chars="+text.length()
                +" delta="+delta+" nodes="+count+" anchor="+s.lastImagePath+"\n";
        String history=prefs.getString("answer_trace","");
        if(history.length()>14000)history=history.substring(history.length()-10000);
        prefs.edit().putString("answer_candidate",text)
            .putString("answer_observer_status","TEXT_CANDIDATE_AVAILABLE_UNVERIFIED")
            .putInt("answer_change_count",events)
            .putString("answer_trace",history+line)
            .putLong("answer_latest_elapsed_ms",elapsed)
            .apply();
        return text;
    }
}
