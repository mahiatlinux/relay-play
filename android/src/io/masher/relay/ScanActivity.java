package io.masher.relay;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.Camera;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.concurrent.*;
import static io.masher.relay.Masha.*;

/** Local, one-shot QR scan. Preview frames are never saved or transmitted. */
@SuppressWarnings("deprecation")
public final class ScanActivity extends Activity implements SurfaceHolder.Callback {
    private Camera camera;
    private SurfaceHolder holder;
    private boolean resumed;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private TextView note;
    private Masha kit;
    private FrameLayout window;
    private static final int CENTER=Gravity.CENTER;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        kit=new Masha(this);
        getWindow().getDecorView().setSystemUiVisibility(5894);
        LinearLayout main=new LinearLayout(this);
        main.setOrientation(LinearLayout.HORIZONTAL);main.setGravity(CENTER);
        main.setBackgroundColor(BG);
        main.setPadding(kit.d(36),kit.d(12),kit.d(36),kit.d(12));
        setContentView(main);
        int width=getResources().getDisplayMetrics().widthPixels;
        int height=getResources().getDisplayMetrics().heightPixels;
        int edge=Math.min(kit.d(334),Math.min(height-kit.d(48),Math.round(width*.43f)));
        window=new FrameLayout(this);
        window.setBackground(kit.shape(SURFACE,24));window.setClipToOutline(true);
        main.addView(window,new LinearLayout.LayoutParams(edge,edge));
        SurfaceView preview=new SurfaceView(this);
        window.addView(preview,new FrameLayout.LayoutParams(edge*4/3,edge,CENTER));
        preview.getHolder().addCallback(this);
        LinearLayout copy=new LinearLayout(this);copy.setOrientation(LinearLayout.VERTICAL);copy.setGravity(CENTER);
        LinearLayout.LayoutParams col=new LinearLayout.LayoutParams(0,-2,1);
        col.leftMargin=kit.d(28);main.addView(copy,col);
        TextView title=kit.type("Scan PC code",25,TEXT,kit.extra);
        copy.addView(title);
        note=kit.type("Point the camera at the QR code in Relay Host.",15,MUTED,kit.medium);
        note.setGravity(CENTER);note.setPadding(0,kit.d(10),0,kit.d(24));copy.addView(note);
        TextView back=kit.type("Back to pairing",16,TEXT,kit.bold);back.setGravity(CENTER);
        kit.press(back,INSET,40,this::finish);
        copy.addView(back,new LinearLayout.LayoutParams(-1,kit.d(52)));
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA},1);
    }
    public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(request,permissions,grants);
        if(grants.length==0||grants[0]!=PackageManager.PERMISSION_GRANTED)
            note.setText("Camera access is off. Go back and choose Enter code manually.");
        else start();
    }
    public void surfaceCreated(SurfaceHolder h){holder=h;start();}
    public void surfaceChanged(SurfaceHolder h,int f,int w,int d){}
    public void surfaceDestroyed(SurfaceHolder h){holder=null;stop();}
    protected void onResume(){super.onResume();resumed=true;start();}
    protected void onPause(){resumed=false;stop();super.onPause();}
    protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
    private void stop(){
        if(camera!=null){camera.setPreviewCallback(null);camera.release();camera=null;}
    }
    private void start(){
        if(!resumed||holder==null||camera!=null||checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)return;
        try{
            int index=0;
            Camera.CameraInfo info=new Camera.CameraInfo();
            for(int i=0;i<Camera.getNumberOfCameras();i++){
                Camera.getCameraInfo(i,info);
                if(info.facing==Camera.CameraInfo.CAMERA_FACING_BACK){index=i;break;}
            }
            Camera.getCameraInfo(index,info);
            camera=Camera.open(index);
            Camera.Parameters p=camera.getParameters();
            Camera.Size best=null;
            for(Camera.Size size:p.getSupportedPreviewSizes()){
                if(size.width*3!=size.height*4)continue;
                if(best==null||Math.abs(size.width-960)<Math.abs(best.width-960))best=size;
            }
            if(best!=null)p.setPreviewSize(best.width,best.height);
            p.setPreviewFormat(ImageFormat.NV21);
            if(p.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            camera.setParameters(p);
            int degrees=getWindowManager().getDefaultDisplay().getRotation()*90;
            int angle=(info.orientation-degrees+360)%360;
            if(info.facing==Camera.CameraInfo.CAMERA_FACING_FRONT)angle=(720-info.orientation-degrees)%360;
            camera.setDisplayOrientation(angle);
            Camera.Size actual=camera.getParameters().getPreviewSize();
            int edge=window.getLayoutParams().width;
            int wide=Math.round(edge*(float)actual.width/actual.height);
            window.getChildAt(0).setLayoutParams(new FrameLayout.LayoutParams(
                angle%180==0?wide:edge,angle%180==0?edge:wide,CENTER));
            camera.setPreviewDisplay(holder);camera.startPreview();capture(camera);
        }catch(Exception e){stop();note.setText("Camera unavailable. Go back and enter the code manually.");}
    }
    private void capture(Camera active){
        if(camera!=active||!resumed||isFinishing())return;
        Camera.Size size=active.getParameters().getPreviewSize();
        active.setOneShotPreviewCallback((bytes,src)->{
            if(camera!=src||bytes==null||worker.isShutdown())return;
            worker.execute(()->{
                String payload=null;
                try{
                    int w=size.width,h=size.height;
                    int side=Math.min(w,h);
                    LuminanceSource luma=new PlanarYUVLuminanceSource(bytes,w,h,(w-side)/2,(h-side)/2,side,side,false);
                    payload=new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(luma))).getText();
                }catch(Exception ignored){}
                final String code=payload;
                runOnUiThread(()->{
                    if(camera!=src||!resumed)return;
                    if(code!=null && code.matches("RELAY1[|][0-9.]{7,15}[|][0-9a-f]{32}")){
                        setResult(RESULT_OK,new Intent().putExtra("qr",code));finish();
                    }else{
                        if(code!=null)note.setText("That code is for another app. Scan the code in Relay Host.");
                        window.postDelayed(()->capture(src),110);
                    }
                });
            });
        });
    }
}
