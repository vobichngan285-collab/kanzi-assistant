package com.vobich.bluestar.mnnvlmlab;
import android.content.*;
import android.os.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

// Process-shaped transport preserves the v0.1.6 streaming protocol and lifecycle.
final class RemoteRunner extends java.lang.Process {
    final Context context;
    final CountDownLatch connected=new CountDownLatch(1), exited=new CountDownLatch(1);
    final AtomicBoolean bound=new AtomicBoolean();
    volatile IBinder binder;
    volatile boolean stopping;
    InputStream input;OutputStream output;
    final IBinder.DeathRecipient death=this::ended;
    final ServiceConnection connection=new ServiceConnection(){
        public void onServiceConnected(ComponentName n,IBinder b){binder=b;try{b.linkToDeath(death,0);}catch(RemoteException e){ended();}connected.countDown();}
        public void onServiceDisconnected(ComponentName n){ended();}
        public void onBindingDied(ComponentName n){ended();}
        public void onNullBinding(ComponentName n){ended();}
    };
    RemoteRunner(Context c){context=c.getApplicationContext();}
    void unbind(){if(bound.compareAndSet(true,false))try{context.unbindService(connection);}catch(Exception ignored){}}
    void ended(){connected.countDown();unbind();exited.countDown();}
    static RemoteRunner start(Context c,String config,int mode,BooleanSupplier canceled)throws Exception{
        RemoteRunner p=new RemoteRunner(c);
        ParcelFileDescriptor[] commands=null,events=null;
        boolean success=false;
        try{
            commands=ParcelFileDescriptor.createPipe();
            events=ParcelFileDescriptor.createPipe();
            p.input=new ParcelFileDescriptor.AutoCloseInputStream(events[0]);events[0]=null;
            p.output=new ParcelFileDescriptor.AutoCloseOutputStream(commands[1]);commands[1]=null;
            p.bound.set(true);
            if(!p.context.bindService(new Intent(p.context,GpuService.class),p.connection,Context.BIND_AUTO_CREATE)){
                p.bound.set(false);throw new IOException("GPU service bind failed");
            }
            long deadline=SystemClock.elapsedRealtime()+15000;
            while(!p.connected.await(100,TimeUnit.MILLISECONDS)){
                if(canceled.getAsBoolean()||SystemClock.elapsedRealtime()>deadline)throw new IOException("GPU service bind canceled or timeout");
            }
            if(canceled.getAsBoolean()||p.binder==null||!p.binder.isBinderAlive())throw new IOException("GPU service not alive");
            Parcel data=Parcel.obtain(),reply=Parcel.obtain();
            try{
                data.writeInterfaceToken(GpuService.TOKEN);data.writeString(config);data.writeInt(mode);
                data.writeFileDescriptor(commands[0].getFileDescriptor());data.writeFileDescriptor(events[1].getFileDescriptor());
                if(!p.binder.transact(GpuService.START,data,reply,0))throw new IOException("GPU service START rejected");
                reply.readException();int pid=reply.readInt();
                if(pid<=0)throw new IOException("GPU service invalid pid");
            }finally{data.recycle();reply.recycle();}
            if(canceled.getAsBoolean())throw new InterruptedIOException("GPU start canceled");
            success=true;return p;
        }finally{
            if(commands!=null)for(ParcelFileDescriptor fd:commands)GpuService.close(fd);
            if(events!=null)for(ParcelFileDescriptor fd:events)GpuService.close(fd);
            if(!success){p.destroy();p.unbind();p.closeStreams();}
        }
    }
    void closeStreams(){try{if(input!=null)input.close();}catch(IOException ignored){}try{if(output!=null)output.close();}catch(IOException ignored){}}
    @Override public InputStream getInputStream(){return input;}
    @Override public OutputStream getOutputStream(){return output;}
    @Override public InputStream getErrorStream(){return new ByteArrayInputStream(new byte[0]);}
    @Override public boolean isAlive(){return exited.getCount()!=0;}
    @Override public int waitFor()throws InterruptedException{exited.await();return exitValue();}
    @Override public boolean waitFor(long time,TimeUnit unit)throws InterruptedException{return exited.await(time,unit);}
    @Override public int exitValue(){if(isAlive())throw new IllegalThreadStateException();return stopping?143:137;}
    @Override public void destroy(){
        stopping=true;IBinder b=binder;
        if(b==null||!b.isBinderAlive()){ended();return;}
        Parcel data=Parcel.obtain();
        try{data.writeInterfaceToken(GpuService.TOKEN);if(!b.transact(GpuService.STOP,data,null,IBinder.FLAG_ONEWAY))ended();}
        catch(RemoteException e){ended();}finally{data.recycle();}
    }
    @Override public java.lang.Process destroyForcibly(){destroy();return this;}
}
