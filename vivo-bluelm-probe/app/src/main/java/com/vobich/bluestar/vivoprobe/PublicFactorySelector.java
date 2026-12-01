package com.vobich.bluestar.vivoprobe;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Only a public static factory declared by the validated OEM Stub, with the exact
 * interface return and exact binder argument. No invocation during selection.
 * An ambiguous signature is not a reason to try several methods. */
final class PublicFactorySelector {
    static Method select(Class<?> stub,Class<?> iface,Class<?> binder){
        Method only=null,standard=null;
        int count=0;
        for(Method m:stub.getDeclaredMethods()){
            int f=m.getModifiers();
            if(!Modifier.isPublic(f)||!Modifier.isStatic(f)||m.isBridge()||m.isSynthetic()
                ||m.getReturnType()!=iface||m.getParameterCount()!=1||m.getParameterTypes()[0]!=binder)continue;
            count++;
            only=m;
            if("asInterface".equals(m.getName()))standard=m;
        }
        return standard!=null?standard:count==1?only:null;
    }
}
