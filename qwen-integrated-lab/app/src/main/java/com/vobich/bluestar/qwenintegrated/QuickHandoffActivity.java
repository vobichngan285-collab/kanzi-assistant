package com.vobich.bluestar.qwenintegrated;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

/** Brief, user-triggered photo-transfer status window. Never opens the camera or previews the image. */
public final class QuickHandoffActivity extends Activity {
    static final String EXTRA_TOKEN="quick_handoff_token";
    private final Handler main=new Handler(Looper.getMainLooper());
    private boolean attempted;
    private String token;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        token=getIntent().getStringExtra(EXTRA_TOKEN);
        QuickTrace.add(this,"HANDOFF_ACTIVITY_CREATED");
        TextView view=new TextView(this);
        view.setText("蓝星正在传图给千问");
        view.setTextSize(18);
        int p=(int)(20*getResources().getDisplayMetrics().density);
        view.setPadding(p,p,p,p);
        view.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentView(view);
        main.postDelayed(()->{if(!attempted){QuickTrace.add(this,"HANDOFF_ACTIVITY_FOCUS_TIMEOUT");finish();}},6000L);
    }
    @Override protected void onResume(){super.onResume();QuickTrace.add(this,"HANDOFF_ACTIVITY_RESUMED");tryShare();}
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus){QuickTrace.add(this,"HANDOFF_ACTIVITY_FOCUSED");tryShare();}
    }
    private void tryShare(){
        if(attempted||!hasWindowFocus()||isFinishing())return;
        attempted=true;
        QwenAutoSendService.performQuickHandoff(this,token);
        finish();
    }
    @Override protected void onDestroy(){main.removeCallbacksAndMessages(null);super.onDestroy();}
}
