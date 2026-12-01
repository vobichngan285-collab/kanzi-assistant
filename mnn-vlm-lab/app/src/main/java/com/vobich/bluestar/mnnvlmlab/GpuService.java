package com.vobich.bluestar.mnnvlmlab;
import android.app.Service;
import android.content.Intent;
import android.os.*;
import java.util.concurrent.atomic.AtomicBoolean;

// A normal application child process created by Android, not execve of an ELF.
// The application ClassLoader native namespace receives uses-native-library.
public final class GpuService extends Service {
    static final String TOKEN="com.vobich.bluestar.mnnvlmlab.GpuService";
    static final int START=IBinder.FIRST_CALL_TRANSACTION, STOP=START+1;
    final AtomicBoolean started=new AtomicBoolean();
    private static native int nativeRun(String config,int mode,int inputFd,int outputFd);
    final Binder endpoint=new Binder(){
        @Override protected boolean onTransact(int code,Parcel data,Parcel reply,int flags)throws RemoteException{
            if(code==START){
                data.enforceInterface(TOKEN);
                String config=data.readString();
                int mode=data.readInt();
                ParcelFileDescriptor input=data.readFileDescriptor(), output=data.readFileDescriptor();
                if(config==null||input==null||output==null||(mode!=2&&mode!=3)||!started.compareAndSet(false,true)){
                    close(input);close(output);throw new IllegalStateException("invalid or duplicate GPU worker start");
                }
                Thread t=new Thread(()->{
                    try{
                        System.loadLibrary("mnnvlm_worker");
                        nativeRun(config,mode,input.getFd(),output.getFd());
                    }catch(Throwable e){
                        try(java.io.OutputStream stream=new ParcelFileDescriptor.AutoCloseOutputStream(output)){
                            stream.write(("BD_ERROR JNI_WORKER "+e+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                            stream.flush();
                        }catch(Exception ignored){}
                    }finally{
                        close(input);close(output);
                        android.os.Process.killProcess(android.os.Process.myPid());
                    }
                },"BlueStar-MNN-GPU");
                reply.writeNoException();reply.writeInt(android.os.Process.myPid());
                t.start();return true;
            }
            if(code==STOP){
                data.enforceInterface(TOKEN);
                android.os.Process.killProcess(android.os.Process.myPid());
                return true;
            }
            return super.onTransact(code,data,reply,flags);
        }
    };
    static void close(ParcelFileDescriptor p){if(p!=null)try{p.close();}catch(Exception ignored){}}
    @Override public IBinder onBind(Intent i){return endpoint;}
    @Override public void onDestroy(){super.onDestroy();android.os.Process.killProcess(android.os.Process.myPid());}
}
