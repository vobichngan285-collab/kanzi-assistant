package com.vobich.bluestar.openocrlab;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import static android.content.Context.MODE_PRIVATE;
import static android.content.Context.VIBRATOR_SERVICE;

/** Capture sound and vibration from production MainActivity.java at 5ea64f3a73ee07b11ef4a59a0017a55e65692adf. */
final class CaptureFeedback {
    private static final String TAG="CaptureFeedback";
    private static final String PREFS="kanzi_settings";
    private static final String PREF_SOUND="shutter_feedback_sound";
    private static final String PREF_HAPTIC="shutter_feedback_vibration";
    private final Context context;
    private boolean feedbackSound=true,feedbackVibration=true;
    private SoundPool clickPool;
    private int metalClickSample;
    private final java.util.Set<Integer> soundLoaded=java.util.Collections.synchronizedSet(new java.util.HashSet<Integer>());
    CaptureFeedback(Context context){this.context=context;initMetalClick();}
    private void initMetalClick(){
        try{
            AudioAttributes attributes=new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
            clickPool=new SoundPool.Builder().setMaxStreams(2)
                .setAudioAttributes(attributes).build();
            clickPool.setOnLoadCompleteListener((pool,id,status)->{
                if(status==0)soundLoaded.add(id);
                else Log.w(TAG,"Feedback sound loading failed: sampleId="+id);
            });
            metalClickSample=clickPool.load(context,R.raw.c_metal_clack_ding,1);
        }catch(RuntimeException error){
            Log.w(TAG,"Feedback sound loading failed",error);
        }
    }

    private void playSound(int sample){
        if(clickPool!=null&&sample>0&&soundLoaded.contains(sample)){
            int stream=clickPool.play(sample,1f,1f,2,0,1f);
            if(stream==0)Log.w(TAG,"SoundPool declined sound sample "+sample);
        }else Log.w(TAG,"Sound not yet loaded: sampleId="+sample);
    }
    void signalCapture(){
        SharedPreferences prefs=context.getSharedPreferences(PREFS,MODE_PRIVATE);
        feedbackSound=prefs.getBoolean(PREF_SOUND,true);
        feedbackVibration=prefs.getBoolean(PREF_HAPTIC,true);
        if(feedbackSound)playSound(metalClickSample);
        if(feedbackVibration)vibrateClick(false);
    }

    private void vibrateClick(boolean strong){
        if(!context.getSharedPreferences(PREFS,MODE_PRIVATE).getBoolean(PREF_HAPTIC,true))return;
        try{
            Vibrator vib=(Vibrator)context.getSystemService(VIBRATOR_SERVICE);
            if(vib==null||!vib.hasVibrator())return;
            if(android.os.Build.VERSION.SDK_INT>=29)
                vib.vibrate(VibrationEffect.createPredefined(strong?
                    VibrationEffect.EFFECT_HEAVY_CLICK:VibrationEffect.EFFECT_CLICK));
            else vib.vibrate(VibrationEffect.createOneShot(strong?24:12,
                    strong?235:210));
        }catch(RuntimeException error){
            Log.w(TAG,"Haptic click unavailable",error);
        }
    }

    void signalAutoSpeech(){
        if(context.getSharedPreferences(PREFS,MODE_PRIVATE).getBoolean(PREF_SOUND,true))
            playSound(metalClickSample);
    }
    void release(){if(clickPool!=null){clickPool.release();clickPool=null;}soundLoaded.clear();}
}
