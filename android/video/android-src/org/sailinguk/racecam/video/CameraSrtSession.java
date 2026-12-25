package org.sailinguk.racecam.video;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.*;
import android.os.*;
import android.util.Size;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Worker invoked only by an explicitly started, camera-permitted foreground session.
 * No images are stored, no audio is captured, and no unsigned transport is available.
 * A network/encoder error ends the session. Caller must obtain a fresh grant, create
 * a fresh encoder and new muxer before reconnecting. Camera framing is explicitly
 * Annex B; an incompatible encoder fails closed pending hardware qualification.
 */
public final class CameraSrtSession {
    private CameraSrtSession(){}
    public static int run(Context context,NativeSrtPublisher publisher,AtomicBoolean stop)throws Exception{
        if(publisher==null||stop==null||context.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
            throw new SecurityException("Explicit camera permission and publisher required");
        if(stop.get())return 0;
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
        if(selected==null)throw new IllegalStateException("No supported rear camera");
        HandlerThread callbacks=new HandlerThread("racecam-srt-camera");callbacks.start();
        Handler handler=new Handler(callbacks.getLooper());
        AtomicReference<CameraDevice> camera=new AtomicReference<>();
        AtomicReference<CameraCaptureSession> capture=new AtomicReference<>();
        AtomicReference<String> error=new AtomicReference<>();
        AtomicBoolean closed=new AtomicBoolean(false);
        CountDownLatch ready=new CountDownLatch(1);
        MediaCodec encoder=null;Surface surface=null;MpegTsMuxer mux=new MpegTsMuxer();
        try{
            MediaFormat format=MediaFormat.createVideoFormat("video/avc",size.getWidth(),size.getHeight());
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_PROFILE,MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            format.setInteger(MediaFormat.KEY_BIT_RATE,1000000);
            format.setInteger(MediaFormat.KEY_FRAME_RATE,15);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
            if(Build.VERSION.SDK_INT>=29)format.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
            encoder=MediaCodec.createEncoderByType("video/avc");
            encoder.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface=encoder.createInputSurface();encoder.start();
            final Surface target=surface;
            manager.openCamera(selected,new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice d){
                    camera.set(d);
                    if(closed.get()||stop.get()){d.close();ready.countDown();return;}
                    try{
                        d.createCaptureSession(Collections.singletonList(target),new CameraCaptureSession.StateCallback(){
                            public void onConfigured(CameraCaptureSession s){
                                capture.set(s);
                                if(closed.get()||stop.get()){s.close();ready.countDown();return;}
                                try{
                                    CaptureRequest.Builder request=d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                                    request.addTarget(target);s.setRepeatingRequest(request.build(),null,handler);
                                }catch(Exception e){error.set("Capture start failed");}
                                finally{ready.countDown();}
                            }
                            public void onConfigureFailed(CameraCaptureSession s){s.close();error.set("Camera configuration failed");ready.countDown();}
                        },handler);
                    }catch(Exception e){error.set("Camera session failed");ready.countDown();}
                }
                public void onDisconnected(CameraDevice d){d.close();error.set("Camera disconnected");ready.countDown();}
                public void onError(CameraDevice d,int code){d.close();error.set("Camera unavailable");ready.countDown();}
            },handler);
            long start=SystemClock.elapsedRealtime();
            while(!ready.await(100,TimeUnit.MILLISECONDS)){
                if(stop.get())return 0;
                if(SystemClock.elapsedRealtime()-start>12000)throw new IllegalStateException("Camera startup timed out");
            }
            if(stop.get())return 0;
            if(error.get()!=null)throw new IllegalStateException(error.get());
            int frames=0;MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            long last=SystemClock.elapsedRealtime();
            while(!stop.get()){
                if(Thread.interrupted())throw new InterruptedException();
                if(error.get()!=null)throw new IllegalStateException(error.get());
                if(SystemClock.elapsedRealtime()-last>5000)throw new IllegalStateException("Camera encoder stalled");
                int i=encoder.dequeueOutputBuffer(info,100000);
                if(i==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    MediaFormat result=encoder.getOutputFormat();
                    for(String key:new String[]{"csd-0","csd-1"}){
                        ByteBuffer b=result.getByteBuffer(key);
                        if(b!=null){ByteBuffer copy=b.duplicate();byte[] bytes=new byte[copy.remaining()];copy.get(bytes);mux.codecConfig(bytes);}
                    }
                }else if(i>=0){
                    try{
                        if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)throw new IllegalStateException("Unexpected encoder EOF");
                        if(info.size<=0)continue;
                        ByteBuffer data=encoder.getOutputBuffer(i);
                        if(data==null||info.offset<0||info.size>4*1024*1024||info.offset>data.capacity()-info.size)
                            throw new IllegalStateException("Invalid encoded video buffer");
                        ByteBuffer copy=data.duplicate();copy.clear();copy.position(info.offset);copy.limit(info.offset+info.size);
                        byte[] bytes=new byte[info.size];copy.get(bytes);
                        if((info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0)mux.codecConfig(bytes);
                        else{
                            byte[] ts=mux.mux(bytes,info.presentationTimeUs);
                            if(ts.length>0){publisher.send(ts);frames++;last=SystemClock.elapsedRealtime();}
                        }
                    }finally{encoder.releaseOutputBuffer(i,false);}
                }
            }
            return frames;
        }finally{
            closed.set(true);
            CameraCaptureSession live=capture.getAndSet(null);if(live!=null)try{live.stopRepeating();}catch(Exception ignored){}finally{live.close();}
            CameraDevice device=camera.getAndSet(null);if(device!=null)device.close();
            if(encoder!=null){try{encoder.stop();}catch(Exception ignored){}encoder.release();}
            if(surface!=null)surface.release();
            publisher.close();
            callbacks.quitSafely();callbacks.join(2000);
        }
    }
}
