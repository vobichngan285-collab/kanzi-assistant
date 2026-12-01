package com.vobich.bluestar.qwenintegrated;
import android.app.Activity;
import android.os.Bundle;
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
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int p=(int)(24*getResources().getDisplayMetrics().density);root.setPadding(p,p,p,p);
        TextView title=new TextView(this);title.setTextSize(22);title.setText("蓝星读屏对照页面");root.addView(title);
        TextView body=new TextView(this);body.setText("这是同一安装包中的原生测试页，没有网页，没有应用朗读引擎。请使用你的手机读屏检查这段文字和下面的按钮。");root.addView(body);
        status=new TextView(this);status.setText("测试按钮尚未点击");root.addView(status);
        Button button=new Button(this);button.setAllCaps(false);button.setText("读屏测试按钮");button.setOnClickListener(v->status.setText("测试按钮已点击"));root.addView(button);
        Button share=new Button(this);share.setAllCaps(false);share.setText("分享本页及主程序诊断日志");share.setOnClickListener(v->shareDiagnostics());root.addView(share);
        Button main=new Button(this);main.setAllCaps(false);main.setText("打开蓝星千问主界面");main.setOnClickListener(v->startActivity(new Intent(this,LabActivity.class)));root.addView(main);
        setContentView(root);
    }
    void shareDiagnostics(){
        StringBuilder out=new StringBuilder();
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
