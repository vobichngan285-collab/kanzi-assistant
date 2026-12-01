package com.vobich.bluestar.qwenintegrated;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;

/**
 * Speech output exclusively for the latest user-authorized photo response.
 * Text stays on the device. Never moves accessibility focus or invokes UI clicks.
 * Only speech-ready complete sentences are queued; the committed offset is
 * monotonically increasing to avoid repeating previously enqueued text.
 */
final class QwenStreamingSpeaker {
    private final SharedPreferences prefs;
    private TextToSpeech tts;
    private boolean ready=false;
    private long activeSession=-1L;
    private String committedText="";
    private int nextIndex=0;
    private int sequence=0;
    private String lastCandidate="";
    private long lastChangeMs=0L;
    private boolean pausedForRewrite=false;
    private static final int MAX_SPEAK_CHARS=180;
    private static final long FINAL_TAIL_IDLE_MS=3000L;

    QwenStreamingSpeaker(Context context,SharedPreferences preferences){
        prefs=preferences;
        tts=new TextToSpeech(context.getApplicationContext(),result->{
            ready=result==TextToSpeech.SUCCESS;
            if(ready){
                int lang=tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
                ready=lang!=TextToSpeech.LANG_MISSING_DATA && lang!=TextToSpeech.LANG_NOT_SUPPORTED;
            }
            prefs.edit().putString("stream_tts_status",ready?"READY":"TTS_UNAVAILABLE").apply();
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){
            @Override public void onStart(String id){
                if(prefs.getLong("stream_first_start_ms",-1)<0L)
                    prefs.edit().putLong("stream_first_start_ms",
                        SystemClock.elapsedRealtime()-prefs.getLong("observe_start_elapsed",SystemClock.elapsedRealtime())).apply();
                prefs.edit().putInt("stream_started",prefs.getInt("stream_started",0)+1).apply();
            }
            @Override public void onDone(String id){
                prefs.edit().putInt("stream_done",prefs.getInt("stream_done",0)+1).apply();
            }
            @Override public void onError(String id){
                prefs.edit().putString("stream_tts_status","TTS_UTTERANCE_ERROR").apply();
            }
        });
    }

    private static boolean isBoundary(char c){
        return c=='。'||c=='！'||c=='？'||c=='!'||c=='?'||c=='；'||c==';'
            ||c=='\n'||c=='\r';
    }
    private static int nextBoundary(String s,int from,int limit){
        int end=Math.min(s.length(),from+limit);
        for(int i=from;i<end;i++)if(isBoundary(s.charAt(i)))return i+1;
        if(end-from>=limit){
            for(int i=end-1;i>from+limit/2;i--)
                if(s.charAt(i)=='，'||s.charAt(i)==','||s.charAt(i)==' '||s.charAt(i)=='、')
                    return i+1;
            return end;
        }
        return -1;
    }
    void tick(long session){
        if(session<=0L || System.currentTimeMillis()>prefs.getLong("observe_until_wall",0L))return;
        if(session!=activeSession){
            if(tts!=null)tts.stop();
            activeSession=session;
            committedText="";
            nextIndex=0;
            sequence=0;
            lastCandidate="";
            lastChangeMs=SystemClock.elapsedRealtime();
            pausedForRewrite=false;
            prefs.edit().putString("stream_tts_status","WAITING_FOR_ANSWER")
                .putInt("stream_queued",0).putInt("stream_started",0)
                .putInt("stream_done",0).putLong("stream_first_start_ms",-1L)
                .putInt("stream_queued_chars",0).apply();
        }
        if(prefs.getBoolean("stream_muted",false)){
            if(tts!=null)tts.stop();
            prefs.edit().putString("stream_tts_status","STOPPED_BY_USER").apply();
            return;
        }
        String candidate=prefs.getString("answer_candidate","");
        if(candidate.isEmpty())return;
        long now=SystemClock.elapsedRealtime();
        if(!candidate.equals(lastCandidate)){
            lastChangeMs=now;
            lastCandidate=candidate;
        }
        if(!candidate.startsWith(committedText)){
            pausedForRewrite=true;
            if(tts!=null)tts.stop();
            prefs.edit().putString("stream_tts_status","PAUSED_CONTENT_REWRITE_NO_REPLAY").apply();
        }
        if(pausedForRewrite)return;
        if(!ready || tts==null)return;
        if(candidate.length()<=nextIndex)return;
        int guard=0;
        while(nextIndex<candidate.length() && guard++<50){
            int end=nextBoundary(candidate,nextIndex,MAX_SPEAK_CHARS);
            if(end<0){
                // No complete sentence yet. Only release the remaining tail
                // after it has stayed unchanged for 3 seconds.
                if(now-lastChangeMs<FINAL_TAIL_IDLE_MS)return;
                end=Math.min(candidate.length(),nextIndex+MAX_SPEAK_CHARS);
            }
            String chunk=candidate.substring(nextIndex,end);
            int result=tts.speak(chunk,TextToSpeech.QUEUE_ADD,null,
                "bluestar-stream-"+session+"-"+sequence);
            if(result!=TextToSpeech.SUCCESS){
                prefs.edit().putString("stream_tts_status","ENQUEUE_FAILED").apply();
                return;
            }
            sequence++;
            nextIndex=end;
            committedText=candidate.substring(0,nextIndex);
            prefs.edit().putInt("stream_queued",sequence)
                .putInt("stream_queued_chars",nextIndex)
                .putString("stream_tts_status","READING_INCREMENTALLY")
                .apply();
        }
    }
    void close(){if(tts!=null){tts.stop();tts.shutdown();tts=null;}}
}
