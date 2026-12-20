package io.masher.relay;

import android.graphics.*;
import android.util.SparseArray;
import android.view.*;
import java.io.*;
import java.util.*;

final class Pad extends View {
    static final String[] MODES={"On foot","Drive","Flight","Gamepad","Extra keys","Triggers","PC tools"};
    static final int ACCENT=Masha.BLUE, WHITE=Masha.TEXT;
    private final MainActivity app;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Glyph glyph=new Glyph();
    private final HashMap<String,Long> bits=new HashMap<>();
    private final ArrayList<Button> buttons=new ArrayList<>();
    private final SparseArray<Finger> fingers=new SparseArray<>();
    private float u,w,h,scale,alpha,look;
    private int mode;
    private long hardware, axes, last;
    private boolean edit,hidden,haptic;
    private float remainderX,remainderY;
    private boolean idle,picker;
    private int switchId=-1;
    private float switchStart;
    private final String[] trays={"user","navigation","send","grid","plus-square","sliders","command","settings"};
    boolean closePicker(){
        if(!picker)return false;
        picker=false;invalidate();return true;
    }
    private void switchTo(int index){
        closePicker();
        if(haptic)performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        if(index==7)app.deck();else select(index);
    }
    private void tray(Canvas c){
        float l=w/2-292;
        paint(0xf5141417,0);c.drawRoundRect(l,48,l+584,119,21,21,p);
        for(int i=0;i<8;i++){
            float x=l+40+72*i;
            if(i==mode){paint(ACCENT,0);c.drawRoundRect(x-34,53,x+34,114,16,16,p);}
            paint(WHITE,0);p.setTypeface(app.kit.feather);p.setTextSize(18);p.setTextAlign(Paint.Align.CENTER);
            c.drawText(app.kit.glyph(trays[i]),x,74-(p.ascent()+p.descent())/2,p);
            text(c,i<7?MODES[i]:"Settings",x,98,10.6f,WHITE);
        }
    }
    private final Runnable fade=()->{if(fingers.size()==0){idle=true;invalidate();}};
    private void wake(){
        idle=false;removeCallbacks(fade);postDelayed(fade,2200);
    }


    private static final class Button {
        String id, label;
        float x,y,r;
        Button(String id,String label,float x,float y,float r) {
            this.id=id;this.label=label;this.x=x;this.y=y;this.r=r;
        }
    }
    private static final class Finger {
        Button b;
        float x,y,dx,dy;
        long value;
        Finger(Button b,float x,float y) {this.b=b;this.x=x;this.y=y;}
    }

    Pad(MainActivity a){
        super(a);app=a;
        try(BufferedReader r=new BufferedReader(new InputStreamReader(a.getAssets().open("controls.txt")))){
            String line;
            while((line=r.readLine())!=null){
                if(line.startsWith("#")||line.isEmpty())continue;
                bits.put(line.split(" ")[0],1L<<bits.size());
            }
        }catch(IOException e){throw new IllegalStateException(e);}
        mode=a.prefs.getInt("mode",0); reload();
    }
    long bit(String key){return bits.getOrDefault(key,0L);}
    void reload(){
        scale=app.prefs.getInt("scale",90)/100f;
        alpha=app.prefs.getInt("alpha",54)/100f;
        look=app.prefs.getInt("look",115)/100f;
        haptic=app.prefs.getBoolean("haptic",true);
        if(w>0)layoutPad();
    }
    int mode(){return mode;}
    boolean editing(){return edit;}
    boolean hidden(){return hidden;}
    void setHidden(boolean value){hidden=value;clear();}
    void select(int index) {
        mode=index; hidden=false;
        app.prefs.edit().putInt("mode",index).apply(); layoutPad();
    }
    void editing(boolean active){edit=active;hidden=false;layoutPad();}
    private String key(Button b){return "pos."+mode+"."+b.id;}
    void reset(){
        for(Button b:buttons)app.prefs.edit().remove(key(b)+"x").remove(key(b)+"y").apply();
        layoutPad();
    }
    private void add(String id,String label,float x,float y,float radius){
        Button b=new Button(id,label,x,y,radius*scale);
        b.x=w*app.prefs.getFloat(key(b)+"x",x/w);
        b.y=h*app.prefs.getFloat(key(b)+"y",y/h);
        constrain(b);
        buttons.add(b);
    }
    private void constrain(Button b){
        b.x=Math.max(12+b.r,Math.min(w-12-b.r,b.x));
        b.y=Math.max(5+b.r,Math.min(h-5-b.r,b.y));
    }
    protected void onSizeChanged(int width,int height,int oldW,int oldH){
        if(height==0||width==0)return;
        u=Math.min(width/740f,height/400f); w=width/u; h=height/u;
        layoutPad();
    }
    private void layoutPad(){
        clear();buttons.clear();wake();
        add("View","@view",w/2-58,19,15);
        add("Menu","@menu",w/2+58,19,15);
        add("move","",92,h-135,50);
        if(mode!=2) add("dpad","",58,145,42);
        if(mode==0) {
            add("LT","@target",47,49,30);add("LB","@wheel",108,43,23);
            add("RT","@fire",w-50,55,33);add("RB","@shield",w-117,43,22);
            add("X","@jump",w-48,h-115,26);add("A","@run",w-66,h-49,28);
            add("B","@reload",w-46,h-178,23);add("Y","@car",w-106,h-149,22);
            add("LS","@duck",w-128,h-71,22);add("RS","@eye",180,h-58,20);
            add("focus","Focus",111,101,20);
        } else if(mode==1) {
            add("aim","@target",47,49,29); add("RT","@fire",w-48,50,29);
            add("lights","@light",107,43,23);add("horn","@horn",183,h-58,23);
            add("up","@gas",w-58,h-62,36);add("down","@stop",w-139,h-55,30);
            add("brake","@brake",w-49,h-149,28);add("Y","@exit",w-112,43,21);
            add("RS","@eye",w-119,h-138,22);
        } else if(mode==2) {
            add("yawL","Yaw L",63,52,28);add("yawR","Yaw R",w-63,52,28);
            add("gear","Gear",135,52,24);add("Y","@exit",w-135,52,23);
            add("RT","@fire",w-163,h-80,31);add("LT","@target",189,h-63,25);
            add("pitchF","Dive",w-70,h-157,31);add("pitchB","Climb",w-70,h-73,31);
            add("dpad","",58,145,42);
        } else if(mode==3) {
            add("LT","LT",61,48,28);add("LB","LB",133,48,24);
            add("RT","RT",w-61,48,28);add("RB","RB",w-133,48,24);
            add("LS","LS",190,h-54,21);add("RS","RS",w-207,h-53,21);
            add("look","",w-123,h-89,50);
            add("A","A",w-89,202,23);add("Y","Y",w-89,108,23);
            add("X","X",w-136,155,23);add("B","B",w-42,155,23);
            add("confirm","@check",w-209,150,21);add("cancel","@close",180,152,21);
        } else {
            String[][] actions;
            if(mode==4)actions=new String[][]{
                {"throw","Throw"},{"shoulder","Side"},{"dive","Dive"},{"focus","Focus"},
                {"prev","Prev"},{"next","Next"},{"sprint","Run"},{"Y","Use"},
                {"LT","@target"},{"RT","@fire"},{"confirm","OK"},{"cancel","Back"}};
            else if(mode==5)actions=new String[][]{
                {"halfL","½ LT"},{"lessL","LT −"},{"moreL","LT +"},{"LT","LT"},
                {"halfR","½ RT"},{"lessR","RT −"},{"moreR","RT +"},{"RT","RT"},
                {"modifier","Alt"},{"confirm","OK"},{"cancel","Back"}};
            else actions=new String[][]{
                {"foot","Foot"},{"cursor","Lock"},{"pov","POV"},{"center","Center"},
                {"performance","FPS"},{"settings","Setup"},{"slower","Aim −"},{"faster","Aim +"},
                {"reset","Del"},{"confirm","OK"},{"cancel","Back"},{"LB","Tab"}};
            for(int i=0;i<actions.length;i++)
                add(actions[i][0],actions[i][1],w-245+(i%4)*62,h-187+(i/4)*65,26);
        }
        invalidate();
    }

    private void paint(int color,float stroke){
        p.setColor(color);p.setStyle(stroke==0?Paint.Style.FILL:Paint.Style.STROKE);
        p.setStrokeWidth(stroke);p.setStrokeCap(Paint.Cap.ROUND);
    }
    private void text(Canvas c,String s,float x,float y,float size,int color){
        paint(color,0);p.setTextSize(size);p.setTypeface(app.kit.bold);p.setTextAlign(Paint.Align.CENTER);
        c.drawText(s,x,y-(p.ascent()+p.descent())/2,p);
    }
    private void disc(Canvas c,float x,float y,float r,int color,float stroke){
        paint(color,stroke);c.drawCircle(x,y,r,p);
    }
    private Finger owner(Button b){
        for(int i=0;i<fingers.size();i++)if(fingers.valueAt(i).b==b)return fingers.valueAt(i);
        return null;
    }
    private void drawButton(Canvas c,Button b) {
        Finger f=owner(b);
        boolean active=f!=null || (last&bit(b.id))!=0;
        float r=b.r;
        int ink=WHITE;
        c.save();c.translate(b.x,b.y);
        boolean system=b.id.equals("View")||b.id.equals("Menu");
        if(system&&!edit){
            paint(ink,0);p.setTypeface(app.kit.feather);p.setTextSize(14);p.setTextAlign(Paint.Align.CENTER);
            c.drawText(app.kit.glyph(b.id.equals("Menu")?"menu":"copy"),0,-(p.ascent()+p.descent())/2,p);
            c.restore();return;
        }
        if(active)c.scale(.96f,.96f);
        else if(!edit)c.scale(.90f,.90f);
        boolean stick=b.id.equals("move")||b.id.equals("look");
        boolean dpad=b.id.equals("dpad");
        disc(c,0,0,r,active?0xdf152a52:stick?0x4f1f2025:0x99141417,0);
        disc(c,0,0,r-.8f,active?ACCENT:edit?ACCENT:0x70f5f5f7,active?2:1.05f);
        if(stick) {
            for(int i=0;i<4;i++) {
                paint(0xb0f5f5f7,2);
                c.drawArc(-r+5,-r+5,r-5,r-5,-101,22,false,p);c.rotate(90);
            }
            float x=f==null?0:f.dx, y=f==null?0:f.dy;
            float k=Math.max(1,(float)Math.hypot(x,y)/(r*.66f));
            if(f!=null && mode==0&&b.id.equals("move")) {
                glyph.at(c,"up",0,-r-18,22,(f.value&bit("sprint"))!=0?ACCENT:WHITE);
                glyph.at(c,"up",0,-r-11,22,(f.value&bit("sprint"))!=0?ACCENT:WHITE);
            }
            disc(c,x/k,y/k,r*.44f,active?0xd93b82f6:0xa3f5f5f7,0);
            disc(c,x/k,y/k,r*.44f,ink,1.35f);
        } else if(dpad) {
            for(String id:new String[]{"north","east","south","west"}) {
                boolean down=(last&bit(id))!=0;
                if(down)disc(c,0,-r*.63f,r*.27f,0xbd3b82f6,0);
                glyph.at(c,"up",0,-r*.65f,r*.47f,down?ACCENT:WHITE);c.rotate(90);
            }
            disc(c,0,0,3,0x97eef4f8,0);
        } else {
            if(b.id.equals("RT") || b.id.equals("up")) {
                paint(active?ACCENT:0xc9ffffff,1.6f);
                c.drawArc(-r+4,-r+4,r-4,r-4,-65,131,false,p);
            }
            if(b.label.startsWith("@"))glyph.at(c,b.label.substring(1),0,0,r*1.22f,ink);
            else text(c,b.label,0,0,r*(b.label.length()==1?.85f:b.label.length()<3?.64f:.46f),ink);
        }
        c.restore();
    }

    protected void onDraw(Canvas c) {
        if(u<=0)return;
        c.save();c.scale(u,u);
        if(edit)c.drawColor(0x67051018);
        if(!hidden){
            if(!edit){
                paint(idle?0x80141417:0xb8141417,0);
                c.drawRoundRect(w/2-76,5,w/2+76,33,14,14,p);
            }
            // Keep the touch radius constant, dim only the artwork between gestures.
            int opacity=(int)(255*alpha*(idle?.55f:1f));
            for(Button b:buttons){
                if(edit||owner(b)!=null)drawButton(c,b);
                else{
                    float d=b.r+4;
                    c.saveLayerAlpha(b.x-d,b.y-d,b.x+d,b.y+d,opacity);
                    drawButton(c,b);c.restore();
                }
            }
        }
        Stream stream=app.stream;
        boolean focused=stream!=null&&(stream.flags&1)!=0;
        float mid=w/2;
        if(edit) {
            paint(0xf5141417,0);c.drawRoundRect(mid-119,56,mid+119,96,20,20,p);
            text(c,"Reset",mid-79,76,13,WHITE);text(c,"Drag to move",mid,76,11,Masha.MUTED);
            text(c,"Done",mid+79,76,13,ACCENT);
        } else if(!hidden) {
            disc(c,mid-34,19,2.4f,focused?ACCENT:0xffffbf74,0);
            text(c,MODES[mode],mid-1,19,10.5f,idle?0xcaffffff:WHITE);
            glyph.at(c,picker?"up":"down",mid+33,19,14,WHITE);
        }
        if(picker)tray(c);
        else if(!focused&&!edit) {
            paint(0xdf141417,0);c.drawRoundRect(mid-102,41,mid+102,65,12,12,p);
            text(c,"Focus the game window on your PC",mid,53,11,0xffffdba1);
        } else if(stream!=null && app.prefs.getBoolean("stats",false) && !edit) {
            paint(0xb8141417,0);c.drawRoundRect(mid-163,39,mid+163,64,13,13,p);
            String stats=stream.fps+" fps    "+stream.ping+" ms RTT    "+stream.decodeMs+" ms decode";
            if(stream.datagrams)stats+="    "+stream.captureMs+" ms host";
            text(c,stats,mid,51,11,WHITE);
        }
        c.restore();
    }
    private long direction(float x,float y,float dead,String left,String right,String top,String bottom){
        if(Math.hypot(x,y)<dead)return 0;
        long result=0;
        if(Math.abs(x)>Math.abs(y)*.42f)result|=bit(x<0?left:right);
        if(Math.abs(y)>Math.abs(x)*.42f)result|=bit(y<0?top:bottom);
        return result;
    }
    private void move(Finger f,float x,float y){
        float dx=x-f.x,dy=y-f.y;f.x=x;f.y=y;
        Button b=f.b;
        if(edit){
            if(b!=null){b.x+=dx;b.y+=dy;constrain(b);}
            return;
        }
        if(b==null || b.id.equals("RT") || b.id.equals("LT") || b.id.equals("aim")){
            float gain=look*2.8f*((last&bit("LT"))!=0?.56f:1f);
            remainderX+=dx*gain; remainderY+=dy*gain;
        }
        if(b==null)return;
        f.dx=x-b.x; f.dy=y-b.y;
        switch(b.id) {
            case "dpad":f.value=direction(f.dx,f.dy,7,"west","east","north","south");break;
            case "move":
                if(mode==1) f.value=Math.abs(f.dx)>10?bit(f.dx<0?"left":"right"):0;
                else f.value=direction(f.dx,f.dy,b.r*.18f,"left","right","up","down");
                if(mode==0 && f.dy<-b.r*1.05f)f.value|=bit("sprint");
                break;
            case "look":f.value=direction(f.dx,f.dy,b.r*.18f,"lookLeft","lookRight","lookUp","lookDown");break;
            default:f.value=bit(b.id);
        }
    }
    private void send(){
        long mask=hardware|axes;
        for(int i=0;i<fingers.size();i++)mask|=fingers.valueAt(i).value;
        int dx=(int)remainderX,dy=(int)remainderY;
        remainderX-=dx; remainderY-=dy;
        if(app.stream!=null && (mask!=last||dx!=0||dy!=0))app.stream.input(mask,dx,dy);
        last=mask;invalidate();
    }
    void clear() {
        fingers.clear();remainderX=remainderY=0;hardware=axes=0;send();
    }
    public boolean onTouchEvent(MotionEvent e) {
        int action=e.getActionMasked(),i=e.getActionIndex(),id=e.getPointerId(i);
        float x=e.getX(i)/u,y=e.getY(i)/u;
        wake();
        if(action==MotionEvent.ACTION_CANCEL){switchId=-1;closePicker();clear();return true;}
        if((action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_POINTER_UP)&&id==switchId){
            switchId=-1;
            if(Math.abs(x-switchStart)>23&&y<65)switchTo((mode+(x<switchStart?1:6))%7);
            else if(y>=48&&y<122&&Math.abs(x-w/2)<288)switchTo((int)((x-w/2+288)/72));
            else{picker=!picker;invalidate();}
            return true;
        }
        if(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_POINTER_DOWN){
            if((edit?y>52&&y<100:y<42)&&Math.abs(x-w/2)<(edit?120:39)){
                if(edit) {
                    if(x<w/2-45)reset();
                    if(x>w/2+45)editing(false);
                } else if(hidden)app.deck();
                else {switchId=id;switchStart=x;}
                return true;
            }
            if(picker){
                if(y>=48&&y<122&&Math.abs(x-w/2)<288)switchTo((int)((x-w/2+288)/72));
                else closePicker();
                return true;
            }
            if(hidden)return true;
            Button hit=null;float best=Float.MAX_VALUE;
            for(Button b:buttons) {
                float distance=(float)Math.hypot(b.x-x,b.y-y);
                if(distance<=b.r+10 && distance<best && owner(b)==null){hit=b;best=distance;}
            }
            if(hit!=null && haptic)performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if(action==MotionEvent.ACTION_DOWN)requestUnbufferedDispatch(e);
            Finger f=new Finger(hit,x,y);fingers.put(id,f);move(f,x,y);
        } else if(action==MotionEvent.ACTION_MOVE) {
            for(int j=0;j<e.getPointerCount();j++){
                Finger f=fingers.get(e.getPointerId(j));
                if(f!=null)move(f,e.getX(j)/u,e.getY(j)/u);
            }
        } else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_POINTER_UP){
            Finger f=fingers.get(id);
            if(edit&&f!=null&&f.b!=null) {
                Button b=f.b;
                if(b.y<42+b.r && Math.abs(b.x-w/2)<39+b.r)b.y=44+b.r;
                app.prefs.edit().putFloat(key(b)+"x",b.x/w).putFloat(key(b)+"y",b.y/h).apply();
            }
            fingers.remove(id);
        }
        send();return true;
    }

    boolean key(KeyEvent e) {
        String name;
        switch(e.getKeyCode()){
            case KeyEvent.KEYCODE_BUTTON_A:name="A";break;
            case KeyEvent.KEYCODE_BUTTON_B:name="B";break;
            case KeyEvent.KEYCODE_BUTTON_X:name="X";break;
            case KeyEvent.KEYCODE_BUTTON_Y:name="Y";break;
            case KeyEvent.KEYCODE_BUTTON_L1:name="LB";break;
            case KeyEvent.KEYCODE_BUTTON_R1:name="RB";break;
            case KeyEvent.KEYCODE_BUTTON_L2:name="LT";break;
            case KeyEvent.KEYCODE_BUTTON_R2:name="RT";break;
            case KeyEvent.KEYCODE_BUTTON_THUMBL:name="LS";break;
            case KeyEvent.KEYCODE_BUTTON_THUMBR:name="RS";break;
            case KeyEvent.KEYCODE_BUTTON_START:name="Menu";break;
            case KeyEvent.KEYCODE_BUTTON_SELECT:name="View";break;
            case KeyEvent.KEYCODE_DPAD_UP:name="north";break;
            case KeyEvent.KEYCODE_DPAD_DOWN:name="south";break;
            case KeyEvent.KEYCODE_DPAD_LEFT:name="west";break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:name="east";break;
            default:return false;
        }
        if(e.getAction()==KeyEvent.ACTION_DOWN)hardware|=bit(name);else hardware&=~bit(name);
        send();return true;
    }
    boolean joystick(MotionEvent e){
        if(!e.isFromSource(InputDevice.SOURCE_JOYSTICK))return false;
        axes=direction(e.getAxisValue(MotionEvent.AXIS_X),e.getAxisValue(MotionEvent.AXIS_Y),.23f,"left","right","up","down")
            |direction(e.getAxisValue(MotionEvent.AXIS_Z),e.getAxisValue(MotionEvent.AXIS_RZ),.23f,"lookLeft","lookRight","lookUp","lookDown")
            |direction(e.getAxisValue(MotionEvent.AXIS_HAT_X),e.getAxisValue(MotionEvent.AXIS_HAT_Y),.5f,"west","east","north","south");
        if(e.getAxisValue(MotionEvent.AXIS_LTRIGGER)>.25f)axes|=bit("LT");
        if(e.getAxisValue(MotionEvent.AXIS_RTRIGGER)>.25f)axes|=bit("RT");
        send();return true;
    }
}
