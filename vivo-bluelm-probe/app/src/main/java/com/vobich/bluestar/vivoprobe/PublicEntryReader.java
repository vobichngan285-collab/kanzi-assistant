package com.vobich.bluestar.vivoprobe;

import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.Bundle;
import java.util.*;

/** Queries manifest/intent metadata only. No component invocation, data access or code loading. */
final class PublicEntryReader {
    private static final String VISION="com.vivo.visionaid.builtin";
    private static final String AI="com.vivo.aiservice";
    private static final String ENGINE="com.vivo.aiengine";
    private static final String AGENT="com.vivo.agent";
    private static final String COPILOT="com.vivo.ai.base.copilot";
    private static final String[] PACKAGES={VISION,AI,ENGINE,AGENT,COPILOT};
    private static final String[][] SERVICES={
        {VISION,"com.vivo.visionaid.main.transfer.EasyTransferManager"},
        {VISION,"androidx.appfunctions.service.PlatformAppFunctionService"},
        {VISION,"com.vivo.visionaid.processcore.ExpressAbilityService"},
        {VISION,"com.vivo.ai.gpt.kit.core.service.GptKitService"},
        {AI,"com.vivo.aiservice.nlp.NlpService"},
        {AI,"com.vivo.aiservice.llm.LLMService"},
        {AI,"com.vivo.aiservice.lvm.LVMService"},
        {ENGINE,"com.vivo.aiengine.apikit.core.SceneSysService"},
        {ENGINE,"com.vivo.intentionplus.server.IntentionPlusService"},
        {AGENT,"com.vivo.agent.business.chatmode.service.ChatInteractionService"}
    };
    private static final String[][] ACTIVITIES={
        {VISION,"com.vivo.visionaid.main.ImageDesTransitActivity"},
        {VISION,"com.vivo.visionaid.main.MainActivity"}
    };
    static String inspect(PackageManager pm,String caller){
        StringBuilder out=new StringBuilder("PACKAGE_MANAGER_ONLY; NO_BIND; NO_LAUNCH; NO_PAYLOAD; NO_PROVIDER_READ; NO_NETWORK\n");
        Set<String> verified=new HashSet<>();
        for(String pkg:PACKAGES){
            try{
                PackageInfo p=pm.getPackageInfo(pkg,0);
                ApplicationInfo app=p.applicationInfo;
                if(app==null||(app.flags&(ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0){
                    out.append("PACKAGE_NOT_OEM_SYSTEM ").append(pkg).append('\n');continue;
                }
                verified.add(pkg);
                out.append("PACKAGE ").append(pkg).append(" VERSION=").append(clean(p.versionName)).append(" ENABLED=").append(app.enabled).append('\n');
            }catch(Exception e){out.append("PACKAGE_UNAVAILABLE ").append(pkg).append(" ").append(e.getClass().getSimpleName()).append('\n');}
        }
        out.append("\nAPPFUNCTION_CALLER_PERMISSION_CHECK\n");
        for(String p:new String[]{"android.permission.EXECUTE_APP_FUNCTIONS","android.permission.EXECUTE_APP_FUNCTIONS_SYSTEM","android.permission.DISCOVER_APP_FUNCTIONS"})
            out.append(permission(pm,caller,p)).append('\n');
        out.append("\nSELECTED_COMPONENT_DECLARATIONS\n");
        for(String[] t:SERVICES){
            if(!verified.contains(t[0]))continue;
            try{
                ServiceInfo s=pm.getServiceInfo(new ComponentName(t[0],t[1]),PackageManager.MATCH_DISABLED_COMPONENTS|PackageManager.GET_META_DATA);
                out.append("SERVICE ").append(s.name).append(" EXPORTED=").append(s.exported).append(" ENABLED=").append(s.enabled&&s.applicationInfo.enabled)
                    .append(" ").append(permission(pm,caller,s.permission)).append('\n');
                // Only declared metadata key names; no values, no provider or app data.
                keys(out,s.metaData);
            }catch(Exception e){out.append("SERVICE_UNAVAILABLE ").append(t[1]).append(" ").append(e.getClass().getSimpleName()).append('\n');}
        }
        for(String[] t:ACTIVITIES){
            if(!verified.contains(t[0]))continue;
            try{
                ActivityInfo a=pm.getActivityInfo(new ComponentName(t[0],t[1]),PackageManager.MATCH_DISABLED_COMPONENTS|PackageManager.GET_META_DATA);
                out.append("ACTIVITY ").append(a.name).append(" EXPORTED=").append(a.exported).append(" ENABLED=").append(a.enabled&&a.applicationInfo.enabled)
                    .append(" ").append(permission(pm,caller,a.permission)).append('\n');
                keys(out,a.metaData);
            }catch(Exception e){out.append("ACTIVITY_UNAVAILABLE ").append(t[1]).append(" ").append(e.getClass().getSimpleName()).append('\n');}
        }
        // Standard Android intents: query resolution only, no real image URI or extras.
        // Synthetic URI is never opened, granted, sent, or dereferenced.
        out.append("\nSTANDARD_INTENT_RESOLUTION\n");
        for(String pkg:new String[]{VISION,COPILOT}){
            if(!verified.contains(pkg))continue;
            for(String action:new String[]{Intent.ACTION_SEND,Intent.ACTION_SEND_MULTIPLE,Intent.ACTION_VIEW,Intent.ACTION_EDIT,Intent.ACTION_PROCESS_TEXT}){
                for(String mime:action.equals(Intent.ACTION_PROCESS_TEXT)?new String[]{"text/plain"}:new String[]{"image/jpeg","image/png","image/*"}){
                    Intent i=new Intent(action).setPackage(pkg);
                    if(action.equals(Intent.ACTION_VIEW)||action.equals(Intent.ACTION_EDIT))
                        i.setDataAndType(Uri.parse("content://com.vobich.bluestar.vivoprobe.synthetic/no-image"),mime);
                    else i.setType(mime);
                    try{
                        List<ResolveInfo> matches=pm.queryIntentActivities(i,PackageManager.MATCH_DEFAULT_ONLY|PackageManager.GET_RESOLVED_FILTER);
                        int n=0;
                        for(ResolveInfo ri:matches){
                            ActivityInfo a=ri.activityInfo;
                            if(a==null||!pkg.equals(a.packageName)||!a.exported||!a.enabled||!a.applicationInfo.enabled)continue;
                            if(++n>20)break;
                            out.append("MATCH ").append(pkg).append(" ").append(action).append(" ").append(mime).append(" -> ").append(a.name)
                                .append(" ").append(permission(pm,caller,a.permission)).append('\n');
                        }
                        if(n==0)out.append("NO_MATCH ").append(pkg).append(" ").append(action).append(" ").append(mime).append('\n');
                    }catch(Exception e){out.append("QUERY_ERROR ").append(pkg).append(" ").append(action).append(" ").append(e.getClass().getSimpleName()).append('\n');}
                }
            }
        }
        return out.append("\nEND: Manifest resolution is not proof of a supported SDK, image understanding, background execution or offline inference. No component was invoked.\n").toString();
    }
    private static void keys(StringBuilder out,Bundle b){
        if(b==null)return;
        int n=0;
        for(String k:new TreeSet<>(b.keySet())){
            if(++n>32)break;
            if(k!=null&&k.matches("[A-Za-z0-9_.-]{1,120}"))out.append(" META_KEY ").append(k).append('\n');
        }
    }
    private static String permission(PackageManager pm,String caller,String p){
        if(p==null||p.isEmpty())return "PERMISSION=none-declared";
        String status=pm.checkPermission(p,caller)==PackageManager.PERMISSION_GRANTED?"GRANTED":"NOT_GRANTED";
        try{
            PermissionInfo x=pm.getPermissionInfo(p,0);
            return "PERMISSION="+clean(p)+" protection="+x.getProtection()+" flags=0x"+Integer.toHexString(x.getProtectionFlags())+" caller="+status;
        }catch(Exception e){return "PERMISSION="+clean(p)+" definition=unavailable caller="+status;}
    }
    private static String clean(String s){
        if(s==null)return "-";
        String t=s.replace('\n',' ').replace('\r',' ').replace('\t',' ');
        return t.substring(0,Math.min(160,t.length()));
    }
}
