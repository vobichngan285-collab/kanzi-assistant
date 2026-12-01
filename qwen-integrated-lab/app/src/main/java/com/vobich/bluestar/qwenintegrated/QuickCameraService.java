package com.vobich.bluestar.qwenintegrated;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.ImageFormat;
import android.hardware.camera2.*;
import android.media.*;
import android.os.*;
import android.util.Size;
import android.view.*;
import java.io.*;
import java.nio.ByteBuffer;

/** Explicitly enabled camera FGS. No Activity, preview window, or automatic capture. */
public final class QuickCameraService extends Service {
    static final String STOP="com.vobich.bluestar.qwenintegrated.STOP_QUICK_CAMERA";
    static QuickCameraService ready;
    private HandlerThread worker;
    private Handler cameraHandler;
    private final Handler main=new Handler(Looper.getMainLooper());
    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader jpeg, meter;
    private boolean busy;
    private int generation;
    private Callback callback;
    private final Runnable expiry=()->stopSelf();
    interface Callback { void complete(File image,String status); }
    private void status(String value){
        getSharedPreferences("probe",MODE_PRIVATE).edit().putString("quick_camera_status",value).apply();
        QuickTrace.add(this,"CAMERA "+value);
    }
    @Override public void onCreate(){
        super.onCreate();
        worker=new HandlerThread("QuickCamera2");
        worker.start();
        cameraHandler=new Handler(worker.getLooper());
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null||STOP.equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        try{
            if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)throw new SecurityException("CAMERA");
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("quick_capture","蓝星快捷拍照",NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop=PendingIntent.getService(this,501,new Intent(this,QuickCameraService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n=new Notification.Builder(this,"quick_capture")
                .setSmallIcon(android.R.drawable.ic_menu_camera).setContentTitle("蓝星快捷拍照已启用")
                .setContentText("仅点击悬浮拍照按钮时使用摄像头").setOngoing(true)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel,"停止快捷拍照",stop).build();
            if(Build.VERSION.SDK_INT>=29)startForeground(501,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
            else startForeground(501,n);
            ready=this;status("READY");
            main.removeCallbacks(expiry);main.postDelayed(expiry,15*60*1000L);
            QwenAutoSendService.refreshQuickOverlay();
        }catch(Exception e){status("FGS_FAILED_"+e.getClass().getSimpleName());stopSelf();}
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent i){return null;}
    void capture(Callback cb){
        if(ready!=this){cb.complete(null,"NOT_READY");return;}
        cameraHandler.post(()->{
            if(busy){main.post(()->cb.complete(null,"BUSY"));return;}
            busy=true;callback=cb;int g=++generation;status("CAPTURE_REQUESTED");
            cameraHandler.postDelayed(()->{if(busy&&g==generation)finish(g,null,"CAMERA_TIMEOUT");},10000L);
            try{
                CameraManager cm=getSystemService(CameraManager.class);
                String selected=null;CameraCharacteristics cc=null;
                for(String id:cm.getCameraIdList()){
                    CameraCharacteristics candidate=cm.getCameraCharacteristics(id);
                    Integer facing=candidate.get(CameraCharacteristics.LENS_FACING);
                    if(facing!=null&&facing==CameraCharacteristics.LENS_FACING_BACK){selected=id;cc=candidate;break;}
                }
                if(selected==null||cc==null)throw new IOException("NO_BACK_CAMERA");
                android.hardware.camera2.params.StreamConfigurationMap map=cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if(map==null)throw new IOException("NO_STREAM_MAP");
                Size chosen=null;
                for(Size size:map.getOutputSizes(ImageFormat.JPEG)){
                    if(Math.max(size.getWidth(),size.getHeight())<=3264&&(chosen==null||area(size)>area(chosen)))chosen=size;
                }
                if(chosen==null)for(Size size:map.getOutputSizes(ImageFormat.JPEG))if(chosen==null||area(size)<area(chosen))chosen=size;
                if(chosen==null)throw new IOException("NO_JPEG");
                Size metering=null;
                for(Size size:map.getOutputSizes(ImageFormat.YUV_420_888)){
                    if(size.getWidth()<=1280&&size.getHeight()<=960&&(metering==null||area(size)>area(metering)))metering=size;
                }
                if(metering==null)throw new IOException("NO_METERING_STREAM");
                Integer sensor=cc.get(CameraCharacteristics.SENSOR_ORIENTATION);
                int rotation=getSystemService(WindowManager.class).getDefaultDisplay().getRotation();
                int deg=rotation==Surface.ROTATION_90?90:rotation==Surface.ROTATION_180?180:rotation==Surface.ROTATION_270?270:0;
                final int orientation=((sensor==null?90:sensor)-deg+360)%360;
                final boolean continuous=contains(cc.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES),CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                jpeg=ImageReader.newInstance(chosen.getWidth(),chosen.getHeight(),ImageFormat.JPEG,2);
                meter=ImageReader.newInstance(metering.getWidth(),metering.getHeight(),ImageFormat.YUV_420_888,2);
                meter.setOnImageAvailableListener(r->{try(Image image=r.acquireLatestImage()){}catch(Exception ignored){}},cameraHandler);
                jpeg.setOnImageAvailableListener(r->{
                    if(!busy||g!=generation)return;
                    File file=null;
                    try(Image image=r.acquireNextImage()){
                        if(image==null)return;
                        ByteBuffer data=image.getPlanes()[0].getBuffer();
                        byte[] bytes=new byte[data.remaining()];data.get(bytes);
                        file=File.createTempFile("quick-raw-",".jpg",getCacheDir());
                        try(FileOutputStream out=new FileOutputStream(file)){out.write(bytes);}
                        if(bytes.length==0)throw new IOException("EMPTY_JPEG");
                        finish(g,file,"CAPTURE_OK bytes="+bytes.length);
                    }catch(Exception e){if(file!=null)file.delete();finish(g,null,"JPEG_FAILED_"+e.getClass().getSimpleName());}
                },cameraHandler);
                cm.openCamera(selected,new CameraDevice.StateCallback(){
                    @Override public void onOpened(CameraDevice camera){
                        if(!busy||g!=generation){camera.close();return;}device=camera;
                        try{
                            camera.createCaptureSession(java.util.Arrays.asList(meter.getSurface(),jpeg.getSurface()),new CameraCaptureSession.StateCallback(){
                                @Override public void onConfigured(CameraCaptureSession cs){
                                    if(!busy||g!=generation){cs.close();return;}session=cs;
                                    try{
                                        CaptureRequest.Builder warm=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                        warm.addTarget(meter.getSurface());
                                        warm.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO);
                                        if(continuous)warm.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                                        cs.setRepeatingRequest(warm.build(),null,cameraHandler);
                                        status("METERING");
                                        cameraHandler.postDelayed(()->{
                                            if(!busy||g!=generation)return;
                                            try{
                                                CaptureRequest.Builder shot=camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                                                shot.addTarget(jpeg.getSurface());
                                                shot.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO);
                                                if(continuous)shot.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                                                shot.set(CaptureRequest.JPEG_ORIENTATION,orientation);
                                                shot.set(CaptureRequest.JPEG_QUALITY,(byte)96);
                                                cs.stopRepeating();
                                                cs.capture(shot.build(),new CameraCaptureSession.CaptureCallback(){
                                                    @Override public void onCaptureFailed(CameraCaptureSession ss,CaptureRequest req,CaptureFailure failure){finish(g,null,"CAPTURE_FAILED_"+failure.getReason());}
                                                },cameraHandler);
                                            }catch(Exception e){finish(g,null,"STILL_FAILED_"+e.getClass().getSimpleName());}
                                        },1200L);
                                    }catch(Exception e){finish(g,null,"METERING_FAILED_"+e.getClass().getSimpleName());}
                                }
                                @Override public void onConfigureFailed(CameraCaptureSession cs){cs.close();finish(g,null,"SESSION_CONFIG_FAILED");}
                            },cameraHandler);
                        }catch(Exception e){finish(g,null,"SESSION_FAILED_"+e.getClass().getSimpleName());}
                    }
                    @Override public void onDisconnected(CameraDevice camera){camera.close();finish(g,null,"CAMERA_DISCONNECTED");}
                    @Override public void onError(CameraDevice camera,int error){camera.close();finish(g,null,"CAMERA_ERROR_"+error);}
                },cameraHandler);
            }catch(Exception e){finish(g,null,"CAMERA_OPEN_FAILED_"+e.getClass().getSimpleName());}
        });
    }
    private static long area(Size size){return (long)size.getWidth()*size.getHeight();}
    private static boolean contains(int[] values,int value){if(values!=null)for(int v:values)if(v==value)return true;return false;}
    private void closeCamera(){
        if(session!=null){session.close();session=null;}
        if(device!=null){device.close();device=null;}
        if(jpeg!=null){jpeg.close();jpeg=null;}
        if(meter!=null){meter.close();meter=null;}
    }
    private void finish(int g,File file,String result){
        if(!busy||g!=generation){if(file!=null)file.delete();return;}
        busy=false;closeCamera();status(result);Callback cb=callback;callback=null;
        main.post(()->{if(ready==this&&cb!=null)cb.complete(file,result);else if(file!=null)file.delete();});
    }
    @Override public void onDestroy(){
        if(ready==this)ready=null;
        main.removeCallbacks(expiry);
        status("STOPPED");QwenAutoSendService.refreshQuickOverlay();
        cameraHandler.post(()->{generation++;busy=false;callback=null;closeCamera();worker.quitSafely();});
        stopForeground(true);super.onDestroy();
    }
}
