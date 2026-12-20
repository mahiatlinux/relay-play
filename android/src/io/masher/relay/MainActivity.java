package io.masher.relay;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.net.wifi.WifiManager;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.Locale;
import static io.masher.relay.Masha.*;

public final class MainActivity extends Activity implements SurfaceHolder.Callback {
    Masha kit;
    private int tab;
    private View dialog;
    private int sessionGeneration;
    private TextView frameStat,roundTrip,hostStat;
    SharedPreferences prefs;
    Stream stream;
    private FrameLayout root;
    private SurfaceView screen;
    private WifiManager.WifiLock wifiLock;
    private static final String[] FRAMING={"Fit","Zoom"};
    private int framing;
    private Pad pad;
    private View sheet;
    private TextView message, readings;
    private String pendingHost, pendingCode;
    private boolean playing, resumed, ready, online, pairing;
    private int quality;
    private float density;
    private int dp(float v){return Math.round(v*density);}
    private static final int FULL=-1, FIT=-2;
    private static final int CENTER=Gravity.CENTER;

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        kit=new Masha(this);
        density=getResources().getDisplayMetrics().density;
        prefs=getSharedPreferences("relay",MODE_PRIVATE);
        if(!prefs.contains("nativeVideo")){
            prefs.edit().putInt("quality",4).putInt("framing",0).putBoolean("nativeVideo",true).apply();
        }
        quality=prefs.getInt("quality",4);
        framing=prefs.getInt("framing",0);
        if(!prefs.contains("wirelessV2")){
            prefs.edit().putBoolean("wifi",true).putBoolean("wirelessV2",true).apply();
        }
        WindowManager.LayoutParams attrs=getWindow().getAttributes();
        attrs.preferredRefreshRate=120;
        getWindow().setAttributes(attrs);
        WifiManager wifi=getApplicationContext().getSystemService(WifiManager.class);
        if(wifi!=null)wifiLock=wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY,"Relay:play");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        root=new FrameLayout(this);
        root.setBackgroundColor(BG);
        setContentView(root);
        immersive();
        pendingHost=getIntent().getStringExtra("host");
        pendingCode=getIntent().getStringExtra("code");
        getIntent().removeExtra("code");
        if(pendingHost!=null && pendingCode!=null && pendingCode.matches("[a-f0-9]{32}")
                && pendingHost.matches("[0-9.]{7,15}") && getIntent().getBooleanExtra("play",false)){
            play();
        }else if(getIntent().getBooleanExtra("play",false)&&prefs.contains("key")){
            pendingHost=pendingCode=null;
            play();
        }else{
            pendingHost=pendingCode=null;
            home(null);
        }
    }

    private void immersive(){
        getWindow().getDecorView().setSystemUiVisibility(5894);
        if(android.os.Build.VERSION.SDK_INT>=30){
            WindowInsetsController bars=getWindow().getInsetsController();
            if(bars!=null){
                bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                bars.hide(WindowInsets.Type.systemBars());
            }
        }
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus)immersive();else if(pad!=null)pad.clear();
    }
    @Override protected void onResume(){super.onResume();resumed=true;startLink();}
    @Override protected void onPause(){resumed=false;stopLink();super.onPause();}
    public void surfaceCreated(SurfaceHolder h){ready=true;startLink();}
    public void surfaceChanged(SurfaceHolder h,int format,int w,int height){}
    public void surfaceDestroyed(SurfaceHolder h){ready=false;stopLink();}

    private void startLink(){
        if(!resumed||!ready||!playing||stream!=null)return;
        String host=pendingCode!=null?pendingHost:prefs.getString("host","");
        String pin=pendingCode!=null?pendingCode.substring(0,16):prefs.getString("pin","");
        String key=pendingCode!=null?pendingCode.substring(16):prefs.getString("key","");
        try {if(wifiLock!=null&&!wifiLock.isHeld())wifiLock.acquire();}
        catch(SecurityException ignored){}
        stream=new Stream(this,screen.getHolder().getSurface(),host,pin,key,quality);
        stream.start();
    }
    private void stopLink(){
        if(pad!=null)pad.clear();
        if(stream!=null){stream.shutdown();stream=null;}
        if(wifiLock!=null&&wifiLock.isHeld())wifiLock.release();
        online=false;
    }
    void paired(Stream source,String host,String pin,String secret){
        runOnUiThread(()->{
            if(stream!=source)return;
            prefs.edit().putString("host",host).putString("pin",pin).putString("key",secret).apply();
            pendingCode=pendingHost=null;
        });
    }
    void waiting(Stream source,String status){
        runOnUiThread(()->{
            if(stream!=source)return;
            online=false;pad.clear();pad.setVisibility(View.INVISIBLE);
            message.setVisibility(View.VISIBLE);
            message.setText((status.startsWith("Waiting for")?"Paired. Choose a window in Relay Host":status)+"     ·     Tap to cancel");
        });
    }
    void error(Stream source,String text){
        runOnUiThread(()->{if(stream==source){pairing=true;pendingCode=null;home(text);}});
    }
    void live(Stream source){
        runOnUiThread(()->{
            if(stream!=source)return;
            online=true;message.setVisibility(View.GONE);pad.setVisibility(View.VISIBLE);
            pad.invalidate();
        });
    }
    void refresh(Stream source){
        runOnUiThread(()->{
            if(stream!=source)return;
            pad.invalidate();
            updateStats();
        });
    }
    private void play(){
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(),0);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        sessionGeneration++;immersive();stopLink();playing=true;pairing=false;ready=false;
        root.removeAllViews();sheet=null;readings=null;
        // Measure against the final landscape bounds on every rotation and resize.
        screen=new SurfaceView(this){
            @Override protected void onMeasure(int ws,int hs){
                int width=MeasureSpec.getSize(ws),height=MeasureSpec.getSize(hs);
                float factor=framing==0?Math.min(width/16f,height/9f):Math.max(width/16f,height/9f);
                width=Math.round(factor*16);height=Math.round(factor*9);
                setMeasuredDimension(width,height);
            }
        };
        screen.getHolder().addCallback(this);
        root.addView(screen,new FrameLayout.LayoutParams(FULL,FULL,CENTER));
        pad=new Pad(this);root.addView(pad);pad.setVisibility(View.INVISIBLE);
        message=label("Connecting to PC     ·     Cancel",15,TEXT);
        message.setPadding(dp(24),0,dp(24),0);
        kit.press(message,INSET,28,()->home(null));
        root.addView(message,new FrameLayout.LayoutParams(FIT,dp(52),CENTER));
    }

    private LinearLayout row(boolean vertical){
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);return l;
    }
    private TextView label(String text,float size,int color){
        return kit.type(text,size,color,size>=22?kit.extra:size>=16?kit.bold:kit.medium);
    }
    private void add(LinearLayout l,View child,int height,int space){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(FULL,height>0?dp(height):height);
        lp.topMargin=dp(space);l.addView(child,lp);
    }
    private void col(LinearLayout l,View v,float weight,int gap){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,FULL,weight);
        lp.leftMargin=dp(gap);l.addView(v,lp);
    }
    private void fixed(LinearLayout l,View v,int size,int gap){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(size),dp(size));
        lp.leftMargin=dp(gap);l.addView(v,lp);
    }
    private ScrollView scroll(View v){
        ScrollView s=new ScrollView(this);s.setFillViewport(true);s.setVerticalScrollBarEnabled(false);
        s.addView(v);return s;
    }
    private LinearLayout card(int color,int padding){
        LinearLayout v=row(true);v.setBackground(kit.shape(color,24));
        int px=dp(padding);v.setPadding(px,px,px,px);
        v.setClipToOutline(true);return v;
    }
    private TextView iconButton(String glyph,String title,Runnable click){
        TextView v=kit.icon(glyph,19,TEXT);v.setContentDescription(title);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        kit.press(v,INSET,24,click);return v;
    }
    private LinearLayout action(String title,String icon,int bg,int fg,Runnable click){
        LinearLayout l=row(false);l.setGravity(CENTER);
        if(icon!=null)fixed(l,kit.icon(icon,17,fg),20,0);
        TextView t=kit.type(title,bg==BLUE?16:14,fg,kit.bold);
        t.setSingleLine();t.setPadding(dp(icon==null?0:8),0,0,0);
        l.addView(t);kit.press(l,bg,50,click);l.setContentDescription(title);return l;
    }
    private LinearLayout item(String name,String icon,String value,boolean checked,Runnable click){
        LinearLayout line=row(false);line.setPadding(dp(14),0,dp(12),0);
        TextView glyph=kit.icon(icon,17,checked?BLUE:TEXT);
        glyph.setBackground(kit.shape(checked?0xff152a52:INSET,18));fixed(line,glyph,34,0);
        TextView text=kit.type(name,15,TEXT,kit.semi);text.setSingleLine();col(line,text,1,12);
        if(value!=null)line.addView(label(value,13,MUTED));
        fixed(line,kit.icon(checked?"check":"chevron-right",18,checked?BLUE:FAINT),19,8);
        kit.press(line,Color.TRANSPARENT,0,click);return line;
    }
    private void divider(LinearLayout group){
        View v=new View(this);v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(FULL,1);
        lp.leftMargin=dp(60);group.addView(v,lp);
    }
    private LinearLayout heading(String title,String icon,String desc,Runnable click){
        LinearLayout l=row(false);
        col(l,label(title,26,TEXT),1,0);
        if(icon!=null)fixed(l,iconButton(icon,desc,click),42,8);
        return l;
    }
    private EditText field(String hint,String value){
        EditText v=new EditText(this);v.setSingleLine(true);v.setTextSize(15);
        v.setTypeface(kit.medium);v.setTextColor(TEXT);v.setHintTextColor(MUTED);
        v.setBackground(kit.shape(INSET,14));v.setPadding(dp(15),0,dp(15),0);
        v.setHint(hint);v.setText(value);v.setContentDescription(hint);
        v.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        return v;
    }
    private void closeDialog(){
        if(dialog!=null)root.removeView(dialog);
        dialog=null;
    }
    private void choose(String title,String[] labels,String[] icons,int selected,java.util.function.IntConsumer result){
        closeDialog();
        FrameLayout shade=new FrameLayout(this);dialog=shade;
        shade.setBackgroundColor(0x99000000);shade.setOnClickListener(v->closeDialog());
        LinearLayout list=card(SURFACE,8);list.setClickable(true);
        TextView header=label(title,19,TEXT);header.setPadding(dp(12),0,0,0);add(list,header,46,0);
        for(int i=0;i<labels.length;i++){
            int k=i;
            if(k!=0)divider(list);
            add(list,item(labels[i],icons[i],null,k==selected,()->{closeDialog();result.accept(k);}),51,0);
        }
        shade.addView(scroll(list),new FrameLayout.LayoutParams(Math.min(dp(388),root.getWidth()-dp(56)),FIT,CENTER));
        root.addView(shade);list.setTranslationY(dp(12));list.animate().translationY(0).setDuration(160);
    }
    private LinearLayout page(){
        LinearLayout l=row(false);l.setBackgroundColor(BG);
        l.setPadding(dp(48),dp(14),dp(48),dp(14));l.setClickable(true);root.addView(l);
        return l;
    }
    private boolean manual;
    private static final String[] MODE_ICONS={"user","navigation","send","grid","plus-square","sliders","command"};
    private void home(String warning){
        stopLink();playing=false;ready=false;
        int generation=++sessionGeneration;
        closeDialog();root.removeAllViews();pad=null;screen=null;sheet=null;readings=null;
        boolean saved=prefs.contains("key");
        pairing=pairing||!saved;
        int width=getResources().getConfiguration().screenWidthDp;
        int height=getResources().getConfiguration().screenHeightDp;
        boolean compact=height<360||width<700;
        LinearLayout panel=page(),left=row(true),right=row(true);
        int inset=compact?30:44;
        panel.setPadding(dp(inset),dp(compact?8:14),dp(inset),dp(compact?8:14));
        col(panel,scroll(left),pairing?.53f:.42f,0);
        col(panel,scroll(right),pairing?.47f:.58f,compact?18:30);
        if(pairing){
            pairPage(left,right,saved,warning,compact);
            return;
        }
        String ip=prefs.getString("host","");
        add(left,heading("Remote play","refresh-cw","Check PC",()->home(null)),46,0);
        LinearLayout host=card(INK,compact?14:19),summary=row(false);
        TextView pc=kit.icon("monitor",22,TEXT);pc.setBackground(kit.shape(CHIP,24));fixed(summary,pc,44,0);
        LinearLayout identity=row(true);
        TextView name=label(prefs.getString("pc","My PC"),19,TEXT);
        name.setSingleLine();name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        add(identity,name,26,0);add(identity,label(ip,13,INK_MUTED),18,1);
        col(summary,identity,1,12);add(host,summary,46,0);
        TextView state=label("Checking connection…",14,INK_MUTED);
        state.setMaxLines(2);state.setEllipsize(android.text.TextUtils.TruncateAt.END);
        add(host,state,40,compact?6:12);
        add(host,action("Connect","play",BLUE,TEXT,this::play),compact?46:50,compact?8:14);
        add(left,host,FIT,compact?10:16);
        add(left,action("Pair another PC","plus",INSET,TEXT,()->{
            pairing=true;manual=false;pendingHost=pendingCode=null;home(null);
        }),46,12);
        add(right,heading("Quick controls","settings","Stream settings",this::homeSettings),46,0);
        int tileHeight=compact?69:94;
        layoutGrid(right,tileHeight,compact?10:16,false);
        TextView tip=label("In game, swipe the layout name to switch or tap it to see all seven.",13,MUTED);
        add(right,tip,46,12);
        new Stream(this,null,ip,prefs.getString("pin",""),prefs.getString("key",""),quality).probe(result->{
            if(sessionGeneration!=generation||isFinishing())return;
            if(!result[0].isEmpty())name.setText(result[0]);
            switch(result[1]){
                case "Ready":state.setText(result.length>2&&!result[2].isEmpty()?"Ready to play   ·   "+result[2]:"Ready to play");break;
                case "Paused":state.setText("Sharing paused. Choose a window in Relay Host.");break;
                case "Waiting for game":state.setText("Choose your game window in Relay Host.");break;
                case "In use":state.setText("Another session is active.");break;
                default:state.setText("Offline. Open Relay Host and check Wi-Fi.");
            }
        });
    }

    private void layoutGrid(LinearLayout parent,int height,int top,boolean live){
        LinearLayout[] cells=new LinearLayout[Pad.MODES.length];
        LinearLayout line=null;
        for(int i=0;i<cells.length;i++){
            final int k=i;
            boolean first=k==0||k==4;
            if(first){
                line=row(false);
                add(parent,line,height,k==0?top:10);
            }
            LinearLayout cell=cells[k]=row(true);
            cell.setGravity(CENTER);cell.setContentDescription(Pad.MODES[k]);
            add(cell,kit.icon(MODE_ICONS[k],height<70?18:22,TEXT),height<70?22:27,0);
            TextView tag=kit.type(Pad.MODES[k],height<70?12:13,TEXT,kit.bold);
            tag.setGravity(CENTER);tag.setSingleLine();
            tag.setAutoSizeTextTypeUniformWithConfiguration(10,height<70?12:13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            add(cell,tag,20,height<70?3:6);
            kit.press(cell,INSET,18,()->{
                if(live){pad.select(k);dismiss();}
                else{
                    prefs.edit().putInt("mode",k).apply();
                    highlight(cells,k);
                }
            });
            col(line,cell,1,first?0:8);
        }
        highlight(cells,live?pad.mode():prefs.getInt("mode",0));
    }

    private void highlight(LinearLayout[] cells,int selected){
        for(int i=0;i<cells.length;i++){
            cells[i].setSelected(i==selected);
            kit.fill(cells[i],i==selected?BLUE:INSET,18);
        }
    }

    private void homeSettings(){
        dismiss();
        FrameLayout shade=new FrameLayout(this);sheet=shade;
        shade.setBackgroundColor(0xbb000000);shade.setOnClickListener(v->dismiss());
        LinearLayout body=card(SURFACE,14);body.setClickable(true);
        add(body,heading("Stream settings","x","Close settings",this::dismiss),44,0);
        add(body,streamSettings(false),FIT,6);
        int width=Math.min(dp(438),root.getWidth()-dp(70));
        FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(width,FIT,CENTER);
        params.topMargin=params.bottomMargin=dp(10);
        shade.addView(scroll(body),params);
        root.addView(shade);
    }

    private void pairPage(LinearLayout left,LinearLayout right,boolean saved,String warning,boolean compact){
        add(left,heading("Pair a PC",saved?"x":null,"Cancel",this::cancelPair),46,0);
        LinearLayout guide=card(INK,compact?12:18);
        step(guide,"wifi","Use the same network","Connect your phone and PC to the same router.",0);
        step(guide,"monitor","Open Relay Host","Choose your game under Stream window.",compact?10:16);
        step(guide,"maximize","Scan the code","If the square disappears, click New code on the PC.",compact?10:16);
        add(left,guide,FIT,compact?10:16);
        if(warning!=null)add(right,label(warning,14,RED),FIT,8);
        if(!manual){
            TextView scan=kit.icon("maximize",36,BLUE);
            add(right,scan,54,4);
            TextView title=label("Connect your phone",21,TEXT);title.setGravity(CENTER);add(right,title,36,4);
            TextView hint=label("Scan the QR code shown on your PC.",14,MUTED);hint.setGravity(CENTER);
            add(right,hint,FIT,4);
            add(right,action("Scan QR code","maximize",BLUE,TEXT,()->startActivityForResult(
                new android.content.Intent(this,ScanActivity.class),77)),52,22);
            add(right,action("Enter code manually","hash",INSET,TEXT,()->{manual=true;home(null);}),48,10);
            return;
        }
        add(right,heading("Enter code","x","Use QR code",()->{manual=false;home(null);}),44,0);
        EditText address=field("PC address",pendingHost==null?"":pendingHost);
        address.setInputType(InputType.TYPE_CLASS_PHONE);
        EditText code=field("Pairing code","");
        code.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        code.setTypeface(kit.medium);
        address.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI|android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
        code.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI|android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        TextView tip=label("Open Enter a code instead on your PC.",14,MUTED);
        add(right,tip,FIT,8);add(right,address,48,14);add(right,code,48,8);
        Runnable pair=()->{
            String a=address.getText().toString().trim();
            String k=code.getText().toString().replaceAll("[\\s-]","").toLowerCase(Locale.US);
            if(!a.matches("[0-9.]{7,15}")||!k.matches("[a-f0-9]{32}")){
                tip.setText("Enter the PC address and all 32 code characters.");tip.setTextColor(RED);return;
            }
            pendingHost=a;pendingCode=k;play();
        };
        add(right,action("Pair and play","link",BLUE,TEXT,pair),50,14);
        code.setOnEditorActionListener((v,id,e)->{pair.run();return true;});
    }
    private void cancelPair(){
        pendingHost=pendingCode=null;pairing=false;manual=false;home(null);
    }
    private void step(LinearLayout parent,String icon,String title,String detail,int gap){
        LinearLayout line=row(false);
        TextView image=kit.icon(icon,19,TEXT);image.setBackground(kit.shape(CHIP,24));
        fixed(line,image,40,0);
        LinearLayout copy=row(true);add(copy,label(title,16,TEXT),FIT,0);add(copy,label(detail,14,INK_MUTED),FIT,4);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,FIT,1);
        lp.leftMargin=dp(14);line.addView(copy,lp);add(parent,line,FIT,gap);
    }
    @Override protected void onActivityResult(int request,int result,android.content.Intent data){
        super.onActivityResult(request,result,data);
        if(request==77&&result==RESULT_OK&&data!=null){
            String[] pair=data.getStringExtra("qr").split("[|]");
            if(pair.length==3){
                pendingHost=pair[1];pendingCode=pair[2];play();
            }
        }
    }
    private void updateVideo(boolean live,boolean restart){
        prefs.edit().putInt("quality",quality).putInt("framing",framing).apply();
        if(live){
            if(restart){stopLink();startLink();}
            screen.requestLayout();deck();
        }else homeSettings();
    }
    private LinearLayout streamSettings(boolean live){
        LinearLayout g=card(SURFACE,0);
        int h=live?54:50;
        boolean wifi=prefs.getBoolean("wifi",true);
        add(g,item("Connection",wifi?"wifi":"link",wifi?"Wi-Fi first":"USB first",false,()->
            choose("Preferred connection",new String[]{"Wi-Fi first","USB first"},new String[]{"wifi","link"},wifi?0:1,k->{
                prefs.edit().putBoolean("wifi",k==0).apply();updateVideo(live,wifi!=(k==0));
            })),h,0);divider(g);
        add(g,item("Quality","monitor",Stream.LABELS[quality]+" fps",false,()->{
            String[] choices=new String[5];
            for(int i=0;i<5;i++)choices[i]=Stream.LABELS[4-i]+" fps";
            choose("Stream quality",choices,new String[]{"film","film","monitor","monitor","monitor"},4-quality,k->{
                boolean changed=quality!=4-k;quality=4-k;updateVideo(live,changed);
            });
        }),h,0);divider(g);
        add(g,item("Picture","maximize",FRAMING[framing],false,()->
            choose("Picture",new String[]{"Fit entire game","Zoom to fill screen"},new String[]{"minimize","maximize"},framing,k->{
                framing=k;updateVideo(live,false);
            })),h,0);divider(g);
        boolean mute=prefs.getBoolean("muted",false);
        add(g,item("Game audio",mute?"volume-x":"volume-2",mute?"Muted":"On",false,()->{
            prefs.edit().putBoolean("muted",!mute).apply();
            if(stream!=null)stream.muted=!mute;
            if(live)deck();else homeSettings();
        }),h,0);
        return g;
    }
    private void dismiss(){
        closeDialog();
        if(sheet!=null)root.removeView(sheet);
        sheet=null;readings=frameStat=roundTrip=hostStat=null;
        if(pad!=null)pad.clear();
    }
    private void slider(LinearLayout group,String title,String key,int min,int max,int def){
        LinearLayout l=row(false);l.setPadding(dp(16),0,dp(12),0);
        TextView name=kit.type(title,14,TEXT,kit.semi),value=label("",13,MUTED);
        SeekBar bar=new SeekBar(this);bar.setContentDescription(title);
        bar.setMax(max-min);bar.setProgress(prefs.getInt(key,def)-min);
        value.setText((bar.getProgress()+min)+"%");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int v,boolean user){
                value.setText((v+min)+"%");prefs.edit().putInt(key,v+min).apply();pad.reload();
            }
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
        });
        col(l,name,.32f,0);col(l,bar,.51f,0);col(l,value,.17f,0);add(group,l,46,0);
    }
    private void updateStats(){
        if(readings==null||stream==null)return;
        Stream s=stream;
        readings.setText(!online?"Connecting":s.usb?"USB":s.datagrams?"Wi-Fi":"Wi-Fi · TLS");
        frameStat.setText(s.fps+" fps");roundTrip.setText(s.ping+" ms");
        hostStat.setText(Stream.LABELS[quality]+" fps"+(s.backend.isEmpty()?"":"    ·    "+s.backend));
    }
    private void controls(LinearLayout l){
        layoutGrid(l,62,12,true);
        LinearLayout actions=row(false);
        col(actions,action("Move controls","move",INSET,TEXT,()->{dismiss();pad.editing(true);}),1,0);
        col(actions,action(pad.hidden()?"Show controls":"Hide controls",pad.hidden()?"eye":"eye-off",INSET,TEXT,()->{
            pad.setHidden(!pad.hidden());dismiss();
        }),1,8);
        add(l,actions,46,12);
        String[] tips={"Swipe to look or aim. Push past the stick to sprint.",
            "Use the tall pedal for gas and the wide one to brake.",
            "Move the stick for throttle and roll. Use the top buttons for yaw.",
            "Use the D-pad, check and cross for menus.",
            "Use Prev and Next to switch weapons.",
            "Hold a half trigger and adjust the pressure with − or +.",
            "Setup opens the game settings. Lock toggles cursor capture."};
        add(l,label(pad.hidden()?"Tap the top center to bring back the menu.":tips[pad.mode()],13,MUTED),FIT,12);
    }
    private void touch(LinearLayout l){
        LinearLayout group=card(SURFACE,0);
        slider(group,"Size","scale",70,115,90);divider(group);
        slider(group,"Opacity","alpha",20,100,54);divider(group);
        slider(group,"Look speed","look",25,250,115);
        for(String key:new String[]{"haptic","stats"}){
            boolean on=prefs.getBoolean(key,key.equals("haptic"));divider(group);
            add(group,item(key.equals("haptic")?"Haptics":"Live stats",key.equals("haptic")?"smartphone":"activity",on?"On":"Off",false,()->{
                prefs.edit().putBoolean(key,!on).apply();pad.reload();deck();
            }),48,0);
        }
        add(l,group,FIT,14);
    }
    void deck(){
        dismiss();
        LinearLayout panel=page();sheet=panel;
        LinearLayout left=row(true),right=row(true);
        col(panel,scroll(left),.43f,0);col(panel,scroll(right),.57f,28);
        add(left,label("Session",26,TEXT),44,0);
        LinearLayout host=card(INK,16);
        LinearLayout top=row(false);
        TextView icon=kit.icon("monitor",19,TEXT);icon.setBackground(kit.shape(CHIP,20));fixed(top,icon,38,0);
        TextView name=label(prefs.getString("pc","My PC"),17,TEXT);name.setSingleLine();col(top,name,1,10);
        readings=label("",13,INK_MUTED);top.addView(readings);
        add(host,top,40,0);
        LinearLayout values=row(false);
        frameStat=label("",23,TEXT);roundTrip=label("",23,TEXT);
        col(values,frameStat,1,0);col(values,roundTrip,1,8);
        add(host,values,33,14);
        LinearLayout captions=row(false);
        col(captions,label("Frame rate",12,INK_MUTED),1,0);col(captions,label("Round trip",12,INK_MUTED),1,8);
        add(host,captions,20,0);
        hostStat=label("",13,INK_MUTED);add(host,hostStat,20,11);
        add(left,host,FIT,12);
        LinearLayout actions=row(false);
        col(actions,action("End session",null,INSET,TEXT,()->home(null)),1,0);
        col(actions,action("Resume","play",BLUE,TEXT,this::dismiss),1,10);
        add(left,actions,48,14);
        LinearLayout tabs=row(false);tabs.setBackground(kit.shape(SURFACE,28));tabs.setPadding(dp(4),dp(4),dp(4),dp(4));
        String[] names={"Controls","Stream","Touch"};
        for(int i=0;i<3;i++){
            int k=i;
            col(tabs,action(names[i],null,tab==k?BLUE:Color.TRANSPARENT,tab==k?TEXT:MUTED,()->{tab=k;deck();}),1,0);
        }
        add(right,tabs,47,0);
        if(tab==0)controls(right);
        else if(tab==1)add(right,streamSettings(true),FIT,14);
        else touch(right);
        updateStats();
    }
    @Override public void onBackPressed(){
        if(dialog!=null){closeDialog();return;}
        if(!playing){
            if(sheet!=null){dismiss();return;}
            if(pairing&&manual){manual=false;home(null);return;}
            if(pairing && prefs.contains("key"))cancelPair();
            else finish();
            return;
        }
        if(sheet!=null)dismiss();
        else if(pad.editing())pad.editing(false);
        else if(pad.closePicker())return;
        else if(online)deck();
        else home(null);
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        if(online&&sheet==null&&!pad.editing()&&pad.key(e))return true;
        return super.dispatchKeyEvent(e);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e){
        if(online&&sheet==null&&!pad.editing()&&pad.joystick(e))return true;
        return super.dispatchGenericMotionEvent(e);
    }

}
