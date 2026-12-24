package org.sailinguk.racecam.acceptance20261224;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.*;
import android.os.*;
import android.util.Size;
import android.view.Surface;
import java.util.Collections;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Local-only camera sensor/H.264 acceptance; no frame data saved or transmitted. */
public final class HardwareCameraProbe {
    private HardwareCameraProbe(){}
    public static String run(Context context)throws Exception{
        if(context.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
            throw new SecurityException("Test camera permission required");
        CameraManager manager=(CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
        String selected=null;Size size=null;
        for(String id:manager.getCameraIdList()){
            CameraCharacteristics characteristics=manager.getCameraCharacteristics(id);
            Integer facing=characteristics.get(CameraCharacteristics.LENS_FACING);
            if(facing==null||facing!=CameraCharacteristics.LENS_FACING_BACK)continue;
            StreamConfigurationMap map=characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(map==null)continue;
            Size[] outputs=map.getOutputSizes(MediaCodec.class);
            if(outputs==null)continue;
            for(Size s:outputs)if(s.getWidth()==1280&&s.getHeight()==720){selected=id;size=s;break;}
            if(selected==null)for(Size s:outputs)if(s.getWidth()==640&&s.getHeight()==480){selected=id;size=s;break;}
            if(selected!=null)break;
        }
        if(selected==null)throw new IllegalStateException("No supported rear camera test size");
        HandlerThread callbacks=new HandlerThread("racecam-camera-acceptance");
        callbacks.start(); Handler handler=new Handler(callbacks.getLooper());
        AtomicReference<CameraDevice> camera=new AtomicReference<>();
        AtomicReference<CameraCaptureSession> session=new AtomicReference<>();
        AtomicReference<String> error=new AtomicReference<>();
        AtomicBoolean closed=new AtomicBoolean(false);
        CountDownLatch ready=new CountDownLatch(1);
        MediaCodec encoder=null; Surface surface=null;
        try{
            MediaFormat format=MediaFormat.createVideoFormat("video/avc",size.getWidth(),size.getHeight());
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE,1000000);
            format.setInteger(MediaFormat.KEY_FRAME_RATE,15);format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
            encoder=MediaCodec.createEncoderByType("video/avc");
            encoder.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface=encoder.createInputSurface();encoder.start();
            final Surface target=surface;
            manager.openCamera(selected,new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice device){
                    if(closed.get()){device.close();return;}
                    camera.set(device);
                    try{
                        device.createCaptureSession(Collections.singletonList(target),new CameraCaptureSession.StateCallback(){
                            public void onConfigured(CameraCaptureSession s){
                                if(closed.get()){s.close();return;}session.set(s);
                                try{
                                    CaptureRequest.Builder request=device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                                    request.addTarget(target);
                                    s.setRepeatingRequest(request.build(),null,handler);
                                }catch(Exception ex){error.set("Capture request failed");}
                                finally{ready.countDown();}
                            }
                            public void onConfigureFailed(CameraCaptureSession s){error.set("Camera configuration failed");ready.countDown();}
                        },handler);
                    }catch(Exception ex){error.set("Camera session failed");ready.countDown();}
                }
                public void onDisconnected(CameraDevice d){d.close();error.set("Camera disconnected");ready.countDown();}
                public void onError(CameraDevice d,int code){d.close();error.set("Camera error "+code);ready.countDown();}
            },handler);
            if(!ready.await(12,TimeUnit.SECONDS)||error.get()!=null)throw new IllegalStateException("Camera not ready: "+error.get());
            long end=SystemClock.elapsedRealtime()+10000;int frames=0,keys=0;MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            while(SystemClock.elapsedRealtime()<end&&frames<30){
                if(Thread.interrupted())throw new InterruptedException();
                if(error.get()!=null)throw new IllegalStateException(error.get());
                int index=encoder.dequeueOutputBuffer(info,100000);
                if(index>=0){
                    try{
                        if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                            frames++;if((info.flags&MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0)keys++;
                        }
                    }finally{encoder.releaseOutputBuffer(index,false);}
                }
            }
            if(frames<30||keys<1)throw new IllegalStateException("Insufficient encoded frames");
            return "PASS physical rear camera H264 "+size.getWidth()+"x"+size.getHeight()+" frames="+frames+" keyframes="+keys+" encoder="+encoder.getName()+"; no frame data saved";
        }finally{
            closed.set(true);
            CameraCaptureSession live=session.getAndSet(null);if(live!=null)try{live.stopRepeating();}catch(Exception ignored){}finally{live.close();}
            CameraDevice device=camera.getAndSet(null);if(device!=null)device.close();
            if(encoder!=null){try{encoder.stop();}catch(Exception ignored){}encoder.release();}
            if(surface!=null)surface.release();
            callbacks.quitSafely();callbacks.join(2000);
        }
    }
}
