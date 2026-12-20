package io.masher.relay;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import org.json.JSONObject;

// Native pieces of Masha's theme and UI kit. The video SurfaceView remains
// independent of the menu's drawing and animation lifecycle.
final class Masha {
    static final int BG=0xff0a0a0c, SURFACE=0xff141417, INSET=0xff1f2025, LINE=0xff26272d;
    static final int TEXT=0xfff5f5f7, MUTED=0xff9a9ca6, FAINT=0xff5f616b, BLUE=0xff3b82f6;
    static final int INK=0xff172542, INK_MUTED=0xffa9b7d6, CHIP=0x1affffff, RED=0xfff0564a;
    final Typeface medium,semi,bold,extra,feather;
    final JSONObject map;
    final Context ctx;
    final float dp;

    Masha(Context c){
        ctx=c; dp=c.getResources().getDisplayMetrics().density;
        medium=font("manrope_medium");semi=font("manrope_semibold");
        bold=font("manrope_bold");extra=font("manrope_extrabold");feather=font("feather");
        try(InputStream in=c.getAssets().open("fonts/Feather.json")){
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            byte[] data=new byte[4096];
            for(int n;(n=in.read(data))>0;)bytes.write(data,0,n);
            map=new JSONObject(bytes.toString("UTF-8"));
        }catch(Exception e){throw new IllegalStateException(e);}
    }

    Typeface font(String name){return Typeface.createFromAsset(ctx.getAssets(),"fonts/"+name+".ttf");}
    String glyph(String name){return Character.toString((char)map.optInt(name,0));}
    int d(float value){return Math.round(dp*value);}
    GradientDrawable shape(int color,int radius){
        GradientDrawable g=new GradientDrawable();
        g.setColor(color);g.setCornerRadius(d(radius));return g;
    }

    TextView type(String text,float size,int color,Typeface font){
        TextView v=new TextView(ctx);
        v.setTypeface(font);v.setTextSize(size);v.setTextColor(color);v.setText(text);
        v.setIncludeFontPadding(false);v.setGravity(Gravity.CENTER_VERTICAL);
        if(size>=22)v.setLetterSpacing(-.017f);
        return v;
    }
    TextView icon(String name,int size,int color){
        TextView v=type(glyph(name),size,color,feather);
        v.setGravity(Gravity.CENTER);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }
    void fill(View v,int color,int radius){
        v.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x25ffffff),shape(color,radius),null));
    }
    void press(View v,int color,int radius,Runnable click){
        fill(v,color,radius);
        v.setOnClickListener(t->{t.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);click.run();});
        v.setOnTouchListener(new Press(v));
    }

    // Masha modules/liquid-glass/Spring.kt, reduced to the press spring.
    // The license is included in assets/licenses/liquid-glass.txt.
    static final class Press implements View.OnTouchListener,Runnable {
        final View view;
        float position,velocity,target;
        long previous;
        Press(View view){this.view=view;}
        public boolean onTouch(View v,MotionEvent e){
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:target=1;break;
                case MotionEvent.ACTION_UP:case MotionEvent.ACTION_CANCEL:target=0;break;
                default:return false;
            }
            previous=System.nanoTime();
            v.removeCallbacks(this);v.postOnAnimation(this);
            return false;
        }
        public void run(){
            if(!view.isAttachedToWindow())return;
            long now=System.nanoTime();
            float dt=Math.min(.04f,(now-previous)*1e-9f);
            previous=now;
            float offset=position-target,omega=16f,zeta=.6f,wd=12.8f;
            float b=(velocity+zeta*omega*offset)/wd;
            float decay=(float)Math.exp(-zeta*omega*dt);
            float c=(float)Math.cos(wd*dt),s=(float)Math.sin(wd*dt);
            float next=(offset*c+b*s)*decay;
            position=target+next;
            velocity=decay*wd*(b*c-offset*s)-zeta*omega*next;
            if(Math.abs(next)<.0005f&&Math.abs(velocity)<.005f){position=target;velocity=0;}
            else view.postOnAnimation(this);
            float scale=1+position*Math.min(.08f,12f/Math.max(1,view.getWidth()));
            view.setScaleX(scale);view.setScaleY(scale);
        }
    }
}
