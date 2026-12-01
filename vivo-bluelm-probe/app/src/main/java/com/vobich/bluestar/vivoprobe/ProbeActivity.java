package com.vobich.bluestar.vivoprobe;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.*;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.ViewGroup;
import android.widget.*;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local, read-only OEM manifest metadata inventory. No binding, invocation or network. */
public final class ProbeActivity extends Activity {
    private static final int SAVE=1001;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private TextView output;
    private Button scan,save;
    private String report="",exportSnapshot="";
    private static final String[] WORDS={"bluelm","blueai","blue_lm","blueheart","jovi","aiassistant","aiservice","aiengine","aicore","aikit","aivision","vision","multimodal","intelligence","smartassistant","smartvision","aiagent","vivoai","vcap","蓝心","小v","看见","智慧识屏","视觉","人工智能","智能助手","大模型"};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);body.setPadding(pad,pad,pad,pad);
        scroll.addView(body);setContentView(scroll);
        TextView title=new TextView(this);title.setText("蓝星 vivo AI 只读接口探测 0.0.1");title.setTextSize(22);body.addView(title);
        TextView help=new TextView(this);help.setText("扫描手机公开的 vivo 系统 AI 组件及声明的权限。不会调用模型、联网、读取相册、打开其他 App 或要求无障碍。仅导出匹配的厂商系统组件元数据；未匹配的应用不记录。扫描不能证明某组件可用或已开放模型。");help.setTextSize(16);body.addView(help);
        scan=new Button(this);scan.setText("开始本机探测");body.addView(scan);
        save=new Button(this);save.setText("导出诊断日志");save.setEnabled(false);body.addView(save);
        output=new TextView(this);output.setText("尚未探测");output.setTextIsSelectable(true);output.setTextSize(14);body.addView(output);
        scan.setOnClickListener(v->startScan());
        save.setOnClickListener(v->{exportSnapshot=report;Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"BlueStar_Vivo_BlueLM_Probe_0.0.1.txt");startActivityForResult(i,SAVE);});
    }
    private void startScan(){
        scan.setEnabled(false);save.setEnabled(false);output.setText("正在读取系统组件声明…");
        worker.execute(()->{
            String result;
            try{result=inventory();}catch(Exception e){result="SCAN_FAILED "+e.getClass().getSimpleName();}
            final String value=result;
            runOnUiThread(()->{if(isDestroyed())return;report=value;output.setText(value);scan.setEnabled(true);save.setEnabled(true);});
        });
    }
    private static boolean containsWord(String s){
        String x=s.toLowerCase(Locale.ROOT);
        for(String w:WORDS)if(x.contains(w))return true;
        return false;
    }
    private static boolean vendor(String p){
        return p.startsWith("com.vivo.")||p.startsWith("com.bbk.")||p.startsWith("com.iqoo.")||p.startsWith("com.vivoglobal.")||p.startsWith("com.vivomobile.");
    }
    private static String clean(CharSequence v){
        if(v==null)return "-";
        String s=v.toString().replace('\n',' ').replace('\r',' ').replace('\t',' ');
        return s.length()>240?s.substring(0,240):s;
    }
    private String permission(PackageManager pm,String p){
        if(p==null||p.isEmpty())return "none-declared";
        try{
            PermissionInfo info=pm.getPermissionInfo(p,0);
            return clean(p)+" protection="+info.getProtection()+" flags=0x"+Integer.toHexString(info.getProtectionFlags())+" caller="+(pm.checkPermission(p,getPackageName())==PackageManager.PERMISSION_GRANTED?"GRANTED":"NOT_GRANTED");
        }catch(Exception e){return clean(p)+" definition=unavailable";}
    }
    private String inventory(){
        long start=SystemClock.elapsedRealtime();
        PackageManager pm=getPackageManager();
        StringBuilder b=new StringBuilder("BLUESTAR_VIVO_BLUELM_PROBE=0.0.1\n");
        b.append("MANUFACTURER=").append(clean(Build.MANUFACTURER)).append(" MODEL=").append(clean(Build.MODEL)).append(" ANDROID=").append(clean(Build.VERSION.RELEASE)).append(" SDK=").append(Build.VERSION.SDK_INT).append("\n");
        b.append("READ_ONLY_METADATA; NO_MODEL_CALL; NO_NETWORK; NO_NONMATCHING_APPS_EXPORTED\n");
        List<ApplicationInfo> apps=pm.getInstalledApplications(0);
        apps.sort(Comparator.comparing(a->a.packageName));
        int matches=0,errors=0;
        for(ApplicationInfo a:apps){
            if((a.flags&(ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0||!vendor(a.packageName))continue;
            try{
                String label=clean(pm.getApplicationLabel(a));
                PackageInfo p=pm.getPackageInfo(a.packageName,PackageManager.GET_ACTIVITIES|PackageManager.GET_SERVICES|PackageManager.GET_PROVIDERS|PackageManager.GET_RECEIVERS|PackageManager.MATCH_DISABLED_COMPONENTS);
                boolean match=containsWord(a.packageName+" "+label);
                if(!match&&p.services!=null)for(ServiceInfo c:p.services)if(containsWord(c.name)){match=true;break;}
                if(!match&&p.providers!=null)for(ProviderInfo c:p.providers)if(containsWord(c.name)){match=true;break;}
                if(!match)continue;
                matches++;
                b.append("\nPACKAGE ").append(a.packageName).append(" label=").append(label).append(" version=").append(clean(p.versionName)).append(" code=").append(p.getLongVersionCode()).append(" enabled=").append(a.enabled).append("\n");
                int publicCount=0;
                if(p.services!=null)for(ServiceInfo c:p.services){
                    if(!c.exported)continue;publicCount++;
                    b.append(" SERVICE ").append(clean(c.name)).append(" enabled=").append(c.enabled).append(" permission=").append(permission(pm,c.permission)).append("\n");
                }
                if(p.activities!=null)for(ActivityInfo c:p.activities){
                    if(!c.exported)continue;publicCount++;
                    b.append(" ACTIVITY ").append(clean(c.name)).append(" enabled=").append(c.enabled).append(" permission=").append(permission(pm,c.permission)).append("\n");
                }
                if(p.providers!=null)for(ProviderInfo c:p.providers){
                    if(!c.exported)continue;publicCount++;
                    b.append(" PROVIDER ").append(clean(c.name)).append(" enabled=").append(c.enabled).append(" read=").append(permission(pm,c.readPermission)).append(" write=").append(permission(pm,c.writePermission)).append("\n");
                }
                b.append(" EXPORTED_ACTIVITY_SERVICE_PROVIDER_COUNT=").append(publicCount).append("\n");
            }catch(Exception e){errors++;}
        }
        b.append("\nMATCHED_OEM_PACKAGES=").append(matches).append(" OEM_SCAN_ERRORS=").append(errors).append(" ELAPSED_MS=").append(SystemClock.elapsedRealtime()-start).append("\n");
        b.append("NOTE: Exported is not equivalent to callable; runtime checks, signatures, SDK contract, model availability remain unknown. Zero matches is not proof of absence. No components were started or bound.\n");
        return b.toString();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==SAVE&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            try(OutputStream out=getContentResolver().openOutputStream(data.getData())){
                if(out==null)throw new java.io.IOException("no stream");
                out.write(exportSnapshot.getBytes(StandardCharsets.UTF_8));
                Toast.makeText(this,"诊断日志已保存",Toast.LENGTH_SHORT).show();
            }catch(Exception e){Toast.makeText(this,"保存失败："+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}
        }
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
