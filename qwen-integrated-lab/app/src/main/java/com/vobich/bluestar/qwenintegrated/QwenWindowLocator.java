package com.vobich.bluestar.qwenintegrated;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.List;

/** Reuses the v0.1.3 HiddenWindowProbe.getWindows/getRoot approach.
 * Active Qwen root retains precedence. Otherwise require exactly one visible
 * Qwen application window; never choose arbitrarily between multiple matches.
 * Only metadata is logged; no screen capture, no window resizing or focus action.
 */
final class QwenWindowLocator {
    private static final String TARGET="com.aliyun.tongyi";
    private long lastTrace;
    private String previous="";
    private static boolean target(AccessibilityNodeInfo n){
        return n!=null&&n.getPackageName()!=null&&TARGET.contentEquals(n.getPackageName());
    }
    private void trace(AccessibilityService s,String state){
        long now=SystemClock.elapsedRealtime();
        if(!state.equals(previous)||now-lastTrace>=2000L){
            QuickTrace.add(s,"WINDOW "+state);previous=state;lastTrace=now;
        }
    }
    AccessibilityNodeInfo locate(AccessibilityService service){
        KeyguardManager km=service.getSystemService(KeyguardManager.class);
        if(km!=null&&km.isKeyguardLocked()){trace(service,"LOCKED");return null;}
        AccessibilityNodeInfo active=null,match=null;
        String activeKind="NONE",detail="";
        int total=0,qwen=0,visible=0,errors=0;
        List<AccessibilityWindowInfo> windows=null;
        try{
            active=service.getRootInActiveWindow();
            if(target(active)){
                Rect r=new Rect();active.getBoundsInScreen(r);
                trace(service,"ACTIVE_QWEN root="+r.width()+"x"+r.height());
                AccessibilityNodeInfo result=active;active=null;return result;
            }
            if(active!=null)activeKind=service.getPackageName().contentEquals(active.getPackageName()==null?"":active.getPackageName())?"BLUESTAR":"OTHER";
            windows=service.getWindows();
            if(windows!=null){
                total=windows.size();
                for(AccessibilityWindowInfo w:windows){
                    AccessibilityNodeInfo r=null;
                    try{
                        if(w.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION)continue;
                        r=w.getRoot();
                        if(!target(r))continue;
                        qwen++;
                        Rect bounds=new Rect();w.getBoundsInScreen(bounds);
                        boolean usable=r.isVisibleToUser()&&bounds.width()>0&&bounds.height()>0;
                        detail+=" id="+w.getId()+" size="+bounds.width()+"x"+bounds.height()
                            +" active="+w.isActive()+" focused="+w.isFocused()+" visible="+usable;
                        if(usable){visible++;if(match==null)match=AccessibilityNodeInfo.obtain(r);}
                    }catch(Exception e){errors++;}
                    finally{if(r!=null)r.recycle();}
                }
            }
            trace(service,"FALLBACK active="+activeKind+" total="+total+" qwen="+qwen+" visible="+visible+" errors="+errors+detail);
            if(qwen==1&&visible==1&&errors==0){
                AccessibilityNodeInfo result=match;match=null;return result;
            }
            return null;
        }catch(Exception e){trace(service,"ERROR_"+e.getClass().getSimpleName());return null;}
        finally{
            if(active!=null)active.recycle();
            if(match!=null)match.recycle();
            if(windows!=null)for(AccessibilityWindowInfo w:windows)if(w!=null)w.recycle();
        }
    }
}
