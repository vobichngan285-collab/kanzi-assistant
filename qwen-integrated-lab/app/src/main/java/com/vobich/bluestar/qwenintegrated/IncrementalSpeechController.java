package com.vobich.bluestar.qwenintegrated;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;

/**
 * Per-photo Qwen voice experiment, invoked only by the verified observer.
 * Monotonic prefix cursor prevents replay; rewritten already queued material
 * pauses rather than generating duplicate or mismatched narration.
 */
final class IncrementalSpeechController {
    private final SharedPreferences prefs;
    private TextToSpeech engine;
    private final StringBuilder queuedPrefix=new StringBuilder();
    private String lastCandidate="";
    private long lastChangeMs;
    private boolean ready,closed,paused;
    private int utteranceSerial,attempts;

    IncrementalSpeechController(Context context,SharedPreferences p) {
        prefs=p;
        lastChangeMs=SystemClock.elapsedRealtime();
        prefs.edit().putString("speech_status","TTS_INITIALIZING")
            .putInt("speech_chunks",0).putInt("speech_queued_chars",0)
            .putInt("speech_rewrite_pauses",0).putLong("speech_first_start_ms",-1L)
            .apply();
        engine=new TextToSpeech(context,status->{
            if(closed || engine==null)return;
            if(status!=TextToSpeech.SUCCESS){
                paused=true;
                prefs.edit().putString("speech_status","TTS_INIT_ERROR_"+status).apply();
                return;
            }
            int language=engine.setLanguage(Locale.SIMPLIFIED_CHINESE);
            if(language==TextToSpeech.LANG_MISSING_DATA || language==TextToSpeech.LANG_NOT_SUPPORTED){
                paused=true;
                prefs.edit().putString("speech_status","TTS_CHINESE_UNSUPPORTED").apply();
                return;
            }
            ready=true;
            prefs.edit().putString("speech_status","READY_FOR_INCREMENTAL_TEXT").apply();
        });
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener(){
            @Override public void onStart(String id){
                SharedPreferences.Editor e=prefs.edit();
                if(prefs.getLong("speech_first_start_ms",-1L)<0L){
                    long ms=SystemClock.elapsedRealtime()-prefs.getLong("observe_start_elapsed",SystemClock.elapsedRealtime());
                    e.putLong("speech_first_start_ms",ms);
                }
                e.putString("speech_status","SPEAKING").apply();
            }
            @Override public void onDone(String id){prefs.edit().putString("speech_status","SPOKEN_CHUNK").apply();}
            @Override public void onError(String id){prefs.edit().putString("speech_status","TTS_UTTERANCE_FAILED").apply();}
        });
    }
    private static int boundary(String s,int start){
        int end=Math.min(s.length(),start+130);
        // Prefer terminal punctuation so a partially generated phrase is not read.
        for(int i=start;i<end;i++){
            char c=s.charAt(i);
            if("。！？!?；;\n".indexOf(c)>=0 && i-start>=5)return i+1;
        }
        if(end-start>=110){
            for(int i=end-1;i>=start+65;i--){
                if("，、,:： ".indexOf(s.charAt(i))>=0)return i+1;
            }
        }
        return -1;
    }
    void onCandidate(String candidate){
        if(closed||paused||!ready||candidate==null||!prefs.getBoolean("voice_enabled",true))return;
        long now=SystemClock.elapsedRealtime();
        if(!candidate.equals(lastCandidate)){lastCandidate=candidate;lastChangeMs=now;}
        if(!candidate.startsWith(queuedPrefix.toString())){
            paused=true;
            engine.stop();
            prefs.edit().putInt("speech_rewrite_pauses",prefs.getInt("speech_rewrite_pauses",0)+1)
                .putString("speech_status","PAUSED_ALREADY_QUEUED_PREFIX_REWRITTEN").apply();
            return;
        }
        int emitted=0;
        while(queuedPrefix.length()<candidate.length() && emitted<3 && attempts<80){
            int pos=queuedPrefix.length();
            int end=boundary(candidate,pos);
            if(end<0){
                // Final unpunctuated tail: read only when the candidate settles.
                if(now-lastChangeMs<1800L || candidate.length()-pos<6)break;
                end=Math.min(candidate.length(),pos+130);
            }
            String chunk=candidate.substring(pos,end);
            if(chunk.trim().isEmpty()){queuedPrefix.append(chunk);continue;}
            String id="qwen-incremental-"+(++utteranceSerial);
            int accepted=engine.speak(chunk,TextToSpeech.QUEUE_ADD,null,id);
            attempts++;
            if(accepted!=TextToSpeech.SUCCESS){
                paused=true;
                prefs.edit().putString("speech_status","TTS_QUEUE_REJECTED").apply();
                break;
            }
            queuedPrefix.append(chunk);
            emitted++;
            prefs.edit().putInt("speech_chunks",prefs.getInt("speech_chunks",0)+1)
                .putInt("speech_queued_chars",queuedPrefix.length())
                .putString("speech_status","QUEUED_NEW_TEXT_ONLY").apply();
        }
    }
    void stop(){
        if(closed)return;
        paused=true;
        engine.stop();
        prefs.edit().putString("speech_status","STOPPED_BY_USER").apply();
    }
    void shutdown(){
        if(closed)return;
        closed=true;
        engine.stop();
        engine.shutdown();
    }
}
