package com.vobich.bluestar.vivoprobe;
import android.content.pm.*;
import java.util.*;
import java.util.zip.*;
import java.io.*;

final class VisionInventory {
    static final String[] PACKAGES={"com.vivo.visionaid","com.vivo.visionaid.builtin"};
    static final String[] ASSETS={"assets/det_model.vaimlite","assets/rec_model.vaimlite","lib/arm64-v8a/libocr.so","lib/arm64-v8a/libvcap_core.so","lib/arm64-v8a/libvcap_opencl.so","lib/arm64-v8a/libImageCaptionSDK_VAG_v0.4.7_20240505.so","assets/configmtk.json","assets/configsnap.json","assets/vocab.txt"};
    static String inspect(PackageManager pm,String caller){
        StringBuilder out=new StringBuilder("INSTALLED_PUBLIC_APK_INVENTORY; NO_MODEL_CALL\n");
        for(String pkg:PACKAGES){
            try {
                PackageInfo pi=pm.getPackageInfo(pkg,PackageManager.GET_SERVICES|PackageManager.MATCH_DISABLED_COMPONENTS);
                ApplicationInfo ai=pi.applicationInfo;
                if(ai==null){out.append(pkg+" NO_APPLICATION_INFO\n");continue;}
                out.append("PACKAGE "+pkg+" VERSION="+pi.versionName+" ENABLED="+ai.enabled+"\n");
                if(pi.services!=null)for(ServiceInfo s:pi.services){
                    if(s.name.contains("ExpressAbility")||s.name.contains("GptKit")||s.name.contains("ModelDownload")){
                        out.append("SERVICE "+s.name+" EXPORTED="+s.exported+" PERMISSION="+s.permission);
                        if(s.permission!=null)out.append(" CALLER_GRANTED="+(pm.checkPermission(s.permission,caller)==PackageManager.PERMISSION_GRANTED));
                        out.append('\n');
                    }
                }
                List<String> paths=new ArrayList<>();if(ai.publicSourceDir!=null)paths.add(ai.publicSourceDir);
                if(ai.splitPublicSourceDirs!=null)Collections.addAll(paths,ai.splitPublicSourceDirs);
                Map<String,Long> present=new TreeMap<>(); Set<String> extra=new TreeSet<>();
                for(String path:paths.subList(0,Math.min(paths.size(),16))){
                    try(ZipFile z=new ZipFile(path)){
                        for(String key:ASSETS){ZipEntry e=z.getEntry(key);if(e!=null)present.put(key,e.getSize());}
                        Enumeration<? extends ZipEntry> en=z.entries();int scanned=0;
                        while(en.hasMoreElements()&&++scanned<=50000&&extra.size()<24){
                            ZipEntry e=en.nextElement();String name=e.getName(), low=name.toLowerCase(Locale.ROOT);
                            if((name.startsWith("assets/")||name.startsWith("lib/"))&&(low.endsWith("configmtk.json")||low.endsWith("configsnap.json")||low.endsWith("vocab.txt")||low.contains("imagecaption")||low.contains("encoder")||low.contains("decoder")))extra.add(name+" SIZE="+e.getSize());
                        }
                    }catch(Exception e){out.append("PUBLIC_APK_UNREADABLE "+e.getClass().getSimpleName()+"\n");}
                }
                for(String key:ASSETS)out.append(key+" "+(present.containsKey(key)?"FOUND SIZE="+present.get(key):"NOT_FOUND_IN_READABLE_APK")+"\n");
                for(String e:extra)out.append("CAPTION_CANDIDATE "+e+"\n");
                boolean all=true;for(int i=0;i<5;i++)all&=present.containsKey(ASSETS[i]);
                out.append("OCR_RESOURCE_SET_PRESENT="+all+" (not proof of runnable SDK)\n");
            }catch(Exception e){out.append("PACKAGE_UNAVAILABLE "+pkg+" "+e.getClass().getSimpleName()+"\n");}
        }
        return out.toString();
    }
}
