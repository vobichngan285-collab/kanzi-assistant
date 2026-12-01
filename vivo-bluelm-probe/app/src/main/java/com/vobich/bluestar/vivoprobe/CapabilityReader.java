package com.vobich.bluestar.vivoprobe;

import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import dalvik.system.PathClassLoader;
import java.io.File;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Narrow experiment using only the installed OEM's generated public proxy.
 * No raw Binder transaction construction, private reflection, privilege changes,
 * third-party package context, image/model payload or copied code. */
final class CapabilityReader {
    private static final String CV="com.vivo.aiservice.jovikit.cv.ICVRequest";
    private static final String NLP="com.vivo.aiservice.jovikit.nlp.INLPRequest";
    static String query(ApplicationInfo app,IBinder binder,String expected,BooleanSupplier active){
        if(!CV.equals(expected)&&!NLP.equals(expected))return "UNEXPECTED_INTERFACE";
        if(app==null||!"com.vivo.aiservice".equals(app.packageName)
            ||(app.flags&(ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0)
            return "REJECT_NOT_SYSTEM_PACKAGE";
        String stage="APK_PATH";
        StringBuilder details=new StringBuilder();
        try{
            List<String> files=new ArrayList<>();
            if(app.publicSourceDir!=null)files.add(app.publicSourceDir);
            if(app.splitPublicSourceDirs!=null)Collections.addAll(files,app.splitPublicSourceDirs);
            if(files.isEmpty()||files.size()>12)return "NO_SUPPORTED_APK_PATH";
            for(String p:files){
                File f=new File(p);
                if(!f.isFile()||!f.canRead()||f.canWrite())return "APK_NOT_READABLE_READONLY_STOP";
            }
            if(!active.getAsBoolean())return "CANCELLED";
            // The installed system APK is already readable, read-only and version-checked.
            // Resolve ONLY the two observed interfaces and their standard generated Stub.
            ClassLoader loader=new PathClassLoader(String.join(File.pathSeparator,files),CapabilityReader.class.getClassLoader());
            stage="LOAD_INTERFACE";
            Class<?> iface=Class.forName(expected,false,loader);
            stage="LOAD_STUB";
            Class<?> stub=Class.forName(expected+"$Stub",false,loader);
            if(iface.getClassLoader()!=loader||stub.getClassLoader()!=loader||!iface.isInterface()
                ||!Modifier.isPublic(iface.getModifiers())||!Modifier.isPublic(stub.getModifiers())
                ||!IInterface.class.isAssignableFrom(iface)||!android.os.Binder.class.isAssignableFrom(stub)
                ||!iface.isAssignableFrom(stub))return "UNEXPECTED_PROXY_DECLARATION";
            stage="LOOKUP_GET_SERVICE_INFO";
            Method info=iface.getMethod("getServiceInfo");
            stage="INSPECT_PUBLIC_STUB";
            Method[] declared=stub.getDeclaredMethods();
            Arrays.sort(declared,Comparator.comparing(Method::getName).thenComparing(Method::toGenericString));
            int listed=0;
            for(Method m:declared){
                if(!Modifier.isPublic(m.getModifiers())||++listed>64)continue;
                details.append("\nSTUB_PUBLIC ").append(Modifier.toString(m.getModifiers())).append(" ")
                    .append(m.getReturnType().getName()).append(" ").append(m.getName()).append("(");
                for(int i=0;i<m.getParameterCount();i++){
                    if(i>0)details.append(",");
                    details.append(m.getParameterTypes()[i].getName());
                }
                details.append(")");
            }
            stage="SELECT_PUBLIC_FACTORY";
            Method factory=PublicFactorySelector.select(stub,iface,IBinder.class);
            if(factory==null)return "OEM_PUBLIC_FACTORY_MISSING_OR_AMBIGUOUS"+details;
            details.append("\nFACTORY=").append(factory.getName());

            if(factory.getReturnType()!=iface||!Modifier.isStatic(factory.getModifiers())
                ||info.getReturnType()!=Bundle.class||Modifier.isStatic(info.getModifiers()))
                return "UNEXPECTED_METHOD_SIGNATURE"+details;
            if(!active.getAsBoolean())return "CANCELLED";
            stage="INVOKE_FACTORY";
            Object client=factory.invoke(null,binder);
            if(client==null||!iface.isInstance(client)||client.getClass().getClassLoader()!=loader
                ||((IInterface)client).asBinder()!=binder)return "UNEXPECTED_PROXY_INSTANCE"+details;
            if(!active.getAsBoolean())return "CANCELLED";
            // Exactly one no-argument metadata call per service. Remote side checks our real UID.
            stage="CALL_GET_SERVICE_INFO";
            Bundle result=(Bundle)info.invoke(client);
            if(result==null)return "GET_SERVICE_INFO_RETURNED_NULL"+details;
            if(!active.getAsBoolean())return "CANCELLED";
            try{return "GET_SERVICE_INFO_RETURNED_BUNDLE"+details+"\n"+summarize(result);}
            catch(RuntimeException e){return "GET_SERVICE_INFO_RETURNED_BUNDLE; CONTENT_UNREADABLE "+e.getClass().getSimpleName()+details;}
        }catch(InvocationTargetException e){
            Throwable cause=e.getCause();
            if(cause instanceof SecurityException)return "SECURITY_DENIED stage="+stage+details;
            return "OEM_CALL_FAILED stage="+stage+" "+(cause==null?"unknown":cause.getClass().getSimpleName())+details;
        }catch(SecurityException e){return "SECURITY_DENIED stage="+stage+details;}
        catch(ClassNotFoundException|NoSuchMethodException e){return "OEM_PUBLIC_PROXY_UNAVAILABLE stage="+stage+" "+e.getClass().getSimpleName()+details;}
        catch(ReflectiveOperationException|RuntimeException|LinkageError e){return "QUERY_FAILED stage="+stage+" "+e.getClass().getSimpleName()+details;}
    }
    // Keep only bounded capability metadata, not arbitrary object strings or identity fields.
    private static String summarize(Bundle b){
        b.setClassLoader(Bundle.class.getClassLoader());
        StringBuilder out=new StringBuilder("BUNDLE_KEYS=").append(b.size()).append('\n');
        int i=0;
        for(String key:new TreeSet<>(b.keySet())){
            if(++i>64||out.length()>12000){out.append("TRUNCATED\n");break;}
            if(key==null||!key.matches("[A-Za-z0-9_.-]{1,100}"))continue;
            String lower=key.toLowerCase(Locale.ROOT);
            if(lower.matches(".*(token|secret|password|account|uid|imei|imsi|serial|deviceid|device_id|user|package|appid|app_id|auth|credential|key|path|uri|url|email|phone|cookie).*"))continue;
            out.append(" KEY ").append(key);
            if(!lower.matches(".*(capab|support|algorithm|model|feature|ability|version|status|result|type|mode|error|code|service|engine|task|function|name|list).*")){
                out.append(" VALUE_OMITTED\n");continue;
            }
            Object v=b.get(key);
            out.append(" = ");
            if(v==null)out.append("null");
            else if(v instanceof Boolean||v instanceof Integer||v instanceof Long||v instanceof Float||v instanceof Double)out.append(v);
            else if(v instanceof String)out.append(safe((String)v));
            else if(v instanceof String[]){String[] a=(String[])v;out.append("String[").append(a.length).append("] ");for(int k=0;k<Math.min(a.length,32);k++)out.append(safe(a[k])).append("; ");}
            else if(v instanceof ArrayList<?>){ArrayList<?> a=(ArrayList<?>)v;out.append("List[").append(a.size()).append("] ");for(int k=0;k<Math.min(a.size(),32);k++){Object item=a.get(k);if(item instanceof String)out.append(safe((String)item)).append("; ");else if(item instanceof Integer||item instanceof Boolean)out.append(item).append("; ");else out.append("[omitted]; ");}}
            else out.append("VALUE_TYPE_OMITTED");
            out.append('\n');
        }
        return out.toString();
    }
    private static String safe(String s){
        if(s==null)return "null";
        // Keep short plain capability identifiers/labels. Suppress URLs, paths, free-form payloads and possible credentials.
        if(s.length()>180||!s.matches("[\\p{L}\\p{N} _.,;:()\\[\\]\\-]{1,180}")||s.matches(".*[0-9a-fA-F]{24,}.*"))return "[value omitted]";
        return s;
    }
}
