package com.vobich.bluestar.qwenbridge;
import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.content.Intent;
import android.view.View;
import android.widget.*;
import android.view.accessibility.AccessibilityManager;
import android.accessibilityservice.AccessibilityServiceInfo;
import java.io.*;
import java.nio.charset.StandardCharsets;

public class ReaderCheckActivity extends Activity {
    LinearLayout root;
    TextView status;
    final StringBuilder controlHistory=new StringBuilder();
    boolean visitedLab=false;
    int resumeCount=0;
    void record(String stage){
        AccessibilityManager a=(AccessibilityManager)getSystemService(ACCESSIBILITY_SERVICE);
        controlHistory.append("A11Y_COLD stage=").append(stage)
            .append(" wall=").append(System.currentTimeMillis())
            .append(" elapsed=").append(SystemClock.elapsedRealtime())
            .append(" visited_lab=").append(visitedLab)
            .append(" resume_count=").append(resumeCount)
            .append(" enabled=").append(a!=null&&a.isEnabled())
            .append(" touch_exploration=").append(a!=null&&a.isTouchExplorationEnabled())
            .append(" spoken_services=").append(a==null?0:a.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN).size())
            .append(" window_focus=").append(hasWindowFocus()).append("\n");
    }
    @Override protected void onResume(){
        super.onResume();
        resumeCount++;
        if(visitedLab&&status!=null)status.setText("已从千问主界面返回。请再次测试本页读屏。");
        record("RESUME");
    }
    @Override protected void onPause(){record("PAUSE");super.onPause();}
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        record(focus?"WINDOW_FOCUS_TRUE":"WINDOW_FOCUS_FALSE");
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int p=(int)(24*getResources().getDisplayMetrics().density);root.setPadding(p,p,p,p);
        TextView title=new TextView(this);title.setTextSize(22);title.setText("蓝星读屏对照页面");root.addView(title);
        TextView body=new TextView(this);body.setText("冷启动第一阶段：这是纯原生读屏对照页。此时尚未打开蓝星千问主界面，也没有创建网页组件或语音引擎。请先检查标题与下面的按钮。");root.addView(body);
        status=new TextView(this);status.setText("测试按钮尚未点击");root.addView(status);
        Button button=new Button(this);button.setAllCaps(false);button.setText("读屏测试按钮");button.setOnClickListener(v->{status.setText("测试按钮已点击");record("BUTTON_CLICK");});root.addView(button);
        Button share=new Button(this);share.setAllCaps(false);share.setText("分享本页及主程序诊断日志");share.setOnClickListener(v->shareDiagnostics());root.addView(share);
        Button main=new Button(this);main.setAllCaps(false);main.setText("打开蓝星千问主界面");main.setOnClickListener(v->{record("OPEN_LAB");visitedLab=true;startActivity(new Intent(this,LabActivity.class));});root.addView(main);
        setContentView(root);
        record("CREATE_NATIVE_ONLY");
    }
    void shareDiagnostics(){
        record("SHARE_DIAGNOSTICS");
        StringBuilder out=new StringBuilder();
        out.append("BlueStar v0.1.13 native cold-start control\n");
        out.append(controlHistory);
        AccessibilityManager m=(AccessibilityManager)getSystemService(ACCESSIBILITY_SERVICE);
        out.append("A11Y_CONTROL enabled=").append(m!=null&&m.isEnabled()).append(" touch_exploration=").append(m!=null&&m.isTouchExplorationEnabled()).append(" window_focus=").append(hasWindowFocus()).append(" spoken_services=").append(m==null?0:m.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN).size()).append("\n");
        for(int i=0;i<root.getChildCount();i++){
            View v=root.getChildAt(i);android.view.accessibility.AccessibilityNodeInfo n=v.createAccessibilityNodeInfo();
            if(n!=null){try{out.append("A11Y_CONTROL_NODE index=").append(i).append(" class=").append(n.getClassName()).append(" visible=").append(n.isVisibleToUser()).append(" clickable=").append(n.isClickable()).append(" text_len=").append(n.getText()==null?0:n.getText().length()).append("\n");}finally{n.recycle();}}
        }
        try(InputStream in=openFileInput("diagnostics.txt")){out.append(LabActivity.readText(in,1000000));}catch(IOException ignored){}
        Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,out.toString());
        startActivity(Intent.createChooser(send,"分享诊断日志"));
    }
}
