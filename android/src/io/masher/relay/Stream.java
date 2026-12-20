package io.masher.relay;

import android.media.*;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.*;
import java.util.ArrayDeque;
import javax.net.ssl.*;

final class Stream extends Thread {
    static final int PORT=47964;
    static final int[][] MODES={{960,540,30},{1280,720,30},{1920,1080,30},{1280,720,60},{1920,1080,60}};
    static final String[] LABELS={"540p · 30","720p · 30","1080p · 30","720p · 60","1080p · 60"};
    private final MainActivity app;
    private final Surface surface;
    private final String host;
    private String pin, secret;
    private final int quality;
    private volatile Socket socket;
    private volatile boolean closed, connected;
    volatile int fps, ping, flags;
    volatile boolean usb, muted, datagrams, reliable;
    volatile String backend="";
    volatile int decodeMs, captureMs, target=100;
    private boolean needKeyframe;
    synchronized void requestKeyframe(){
        needKeyframe=true;
        notifyAll();
    }
    void probe(java.util.function.Consumer<String[]> done) {
        new Thread(()->{
            String[] status={"","Offline"};
            boolean wifi=app.prefs.getBoolean("wifi",true);
            for(int i=0;i<2;i++){
                try(SSLSocket s=open((i==0)==wifi?host:"127.0.0.1")){
                    DataInputStream in=new DataInputStream(s.getInputStream());
                    s.getOutputStream().write(("STATUS2 "+secret+"\n").getBytes("US-ASCII"));
                    int kind=in.readUnsignedByte(),n=in.readInt();
                    if(kind!='H'||n<1||n>300)break;
                    byte[] reply=new byte[n];
                    in.readFully(reply);
                    String[] values=new String(reply,"UTF-8").split("[|]",3);
                    if(values.length>=2)status=values;
                    break;
                }catch(Exception ignored){closeSocket();}
            }
            String[] result=status;
            app.runOnUiThread(()->done.accept(result));
        },"Relay PC status").start();
    }

    void fallback(Socket link){
        if(link==socket && !closed){
            reliable=true;
            closeSocket();
        }
    }
    private volatile long pingTime;
    private final ArrayDeque<long[]> states=new ArrayDeque<>();
    private long buttons;
    private int ackFrame,ackDelay,ackRate;
    private final java.util.concurrent.atomic.AtomicLongArray submittedAt=new java.util.concurrent.atomic.AtomicLongArray(128);
    private synchronized void feedback(int frame,int delay){
        ackFrame=frame;ackDelay=delay;ackRate=fps;
        notifyAll();
    }
    private int mx,my;
    private long lastReport;
    private int count;

    Stream(MainActivity app, Surface surface, String host, String pin, String secret, int quality) {
        super("Relay video");
        this.app=app; this.surface=surface; this.host=host; this.pin=pin;
        this.secret=secret; this.quality=quality;
        muted=app.prefs.getBoolean("muted",false);
    }

    synchronized void input(long value, int x, int y) {
        if(!connected || closed) return;
        mx+=x; my+=y;
        if(buttons!=value) {
            buttons=value;
            if(states.size()>32) states.clear();
            states.add(new long[]{buttons,mx,my});
            mx=my=0;
        }
        notifyAll();
    }

    void shutdown() {
        closed=true;
        connected=false;
        interrupt();
        // TLS close may send close_notify. Android forbids this on the UI thread.
        new Thread(this::closeSocket,"Relay disconnect").start();
    }

    private void closeSocket() {
        try { if(socket!=null) socket.close(); } catch(IOException ignored) {}
    }

    private void pump(SSLSocket link) {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
            DataOutputStream out=new DataOutputStream(new BufferedOutputStream(link.getOutputStream(), 24));
            while(connected && !closed && socket==link) {
                long keys;
                boolean reset;
                int dx,dy,feedback,delay,rate;
                synchronized(this) {
                    if(states.isEmpty() && mx==0 && my==0 && ackFrame==0 && !needKeyframe) wait(45);
                    reset=needKeyframe;needKeyframe=false;
                    feedback=ackFrame;ackFrame=0;delay=ackDelay;rate=ackRate;
                    if(!connected || closed || socket!=link) break;
                    if(!states.isEmpty()) {
                        long[] p=states.removeFirst();
                        keys=p[0]; dx=(int)p[1]; dy=(int)p[2];
                    } else {
                        keys=buttons; dx=mx; dy=my; mx=my=0;
                    }
                }
                long now=SystemClock.elapsedRealtime();
                if(now-pingTime>=1000) { keys|=Long.MIN_VALUE; pingTime=now; }
                out.writeLong(keys); // one input snapshot per state change or heartbeat
                out.writeShort(dx);
                out.writeShort(dy);
                if(reset){out.writeInt(0x41000000);out.writeLong(0);}
                if(feedback!=0){
                    out.writeInt(0x40000000);
                    out.writeInt(feedback);
                    out.writeShort(delay);
                    out.writeShort(rate);
                }
                out.flush();
            }
        } catch(Exception ignored) {
            if(socket==link) closeSocket();
        }
    }

    static String fingerprint(X509Certificate cert) throws GeneralSecurityException {
        StringBuilder hex=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()))
            hex.append(String.format(java.util.Locale.US,"%02x",b&255));
        return hex.toString();
    }

    private SSLSocket open(String address) throws Exception {
        TrustManager trust=new X509TrustManager(){
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            public void checkClientTrusted(X509Certificate[] chain,String type) throws CertificateException {
                throw new CertificateException();
            }
            public void checkServerTrusted(X509Certificate[] chain,String type) throws CertificateException {
                try {
                    if((pin.length()!=16 && pin.length()!=64) || !fingerprint(chain[0]).startsWith(pin))
                        throw new CertificateException("PC identity mismatch");
                } catch(GeneralSecurityException e){throw new CertificateException(e);}
            }
        };
        SSLContext ctx=SSLContext.getInstance("TLS");
        ctx.init(null,new TrustManager[]{trust},null);
        SSLSocket s=(SSLSocket)ctx.getSocketFactory().createSocket();
        socket=s;
        if(closed) {s.close(); throw new InterruptedException();}
        s.setTcpNoDelay(true);
        try{s.setTrafficClass(0xb8);}catch(SocketException ignored){}
        s.setSoTimeout(3500);
        s.connect(new InetSocketAddress(address,PORT),1500);
        s.startHandshake();
        pin=fingerprint((X509Certificate)s.getSession().getPeerCertificates()[0]);
        return s;
    }

    public void run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        while(!closed) {
            try {
                SSLSocket s;
                boolean wireless=app.prefs.getBoolean("wifi",true);
                try {
                    usb=!wireless;
                    s=open(usb?"127.0.0.1":host);
                } catch(Exception e) {
                    closeSocket();
                    if(closed) return;
                    usb=!usb;
                    s=open(usb?"127.0.0.1":host);
                }
                session(s);
            } catch(SSLHandshakeException e) {
                app.error(this,"PC identity changed. Pair again.");
                return;
            } catch(Exception e) {
                if(!closed) {
                    Log.w("Relay","Link interrupted: "+e);
                    app.waiting(this, "Reconnecting   ·   Check Relay on your PC");
                }
            } finally {
                connected=false;
                closeSocket();
            }
            try { Thread.sleep(1300); } catch(InterruptedException e) { return; }
        }
    }

    private void session(SSLSocket s) throws Exception {
        DataInputStream in=new DataInputStream(new BufferedInputStream(s.getInputStream(),65536));
        datagrams=false;
        String protocol=(usb||reliable)?"RELAY1 ": "RELAY4 ";
        s.getOutputStream().write((protocol+secret+" "+quality+"\n").getBytes("US-ASCII"));
        Decoder decoder=null;
        WifiVideo wifi=null;
        AudioTrack audio=null;
        Thread sender=null;
        byte[] data=new byte[1<<20];

        count=fps=flags=ping=0;
        try {
            while(!closed) {
                int type=in.readUnsignedByte(), n=in.readInt();
                if(n<0 || n>data.length) throw new IOException("Invalid media size");
                in.readFully(data,0,n);
                switch(type) {
                    case 'K':
                        if(n!=64 || connected) throw new IOException();
                        secret=new String(data,0,n,"US-ASCII");
                        app.paired(this,host,pin,secret);
                        synchronized(this) {
                            states.clear(); buttons=mx=my=0;
                            connected=true;
                        }
                        sender=new Thread(()->pump(s),"Relay input");
                        sender.start();
                        break;
                    case 'E':
                        app.error(this,new String(data,0,n,"UTF-8"));
                        closed=true;
                        return;
                    case 'W':
                        app.waiting(this,new String(data,0,n,"UTF-8"));
                        return;
                    case 'B':
                        if(n<100)backend=new String(data,0,n,"UTF-8");
                        break;
                    case 'H':
                        if(n<=255)app.prefs.edit().putString("pc",new String(data,0,n,"UTF-8")).apply();
                        break;
                    case 'T':
                        if(n==3){captureMs=((data[0]&255)<<8)|(data[1]&255);target=data[2]&255;}
                        break;
                    case 'S':
                        flags=data[0];
                        app.refresh(this);
                        break;
                    case 'P':
                        ping=(int)(SystemClock.elapsedRealtime()-pingTime);
                        break;
                    case 'A':
                        if(muted) {
                            if(audio!=null){audio.pause();audio.flush();audio.release();audio=null;}
                            break;
                        }
                        if(audio==null) {
                            AudioFormat fmt=new AudioFormat.Builder().setSampleRate(48000)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
                            audio=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_GAME).build()).setAudioFormat(fmt)
                                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                                    .setBufferSizeInBytes(9600).build();
                            audio.play();
                        }
                        audio.write(data,0,n,AudioTrack.WRITE_NON_BLOCKING);
                        break;
                    case 'D':
                        if(n!=32 || wifi!=null || !connected)throw new IOException();
                        try{
                            wifi=new WifiVideo(this,s,data);
                            wifi.start();
                        }catch(Exception e){reliable=true;throw e;}
                        break;
                    case 'V':
                        if(wifi!=null){wifi.shutdown();wifi=null;}
                        if(decoder==null)decoder=new Decoder(s);
                        decoder.frame(data,n,0);
                        break;
                    default: throw new IOException("Unexpected packet");
                }
            }
        } finally {
            connected=false;
            if(sender!=null) sender.interrupt();
            if(wifi!=null)wifi.shutdown();
            if(audio!=null)audio.release();
            if(decoder!=null)decoder.close();
        }
    }

    final class Decoder implements AutoCloseable {
        private final Socket link;
        private MediaCodec codec;
        private Thread drain;
        Decoder(Socket link){this.link=link;}

        void frame(byte[] data,int n,int number) throws IOException {
            if(codec==null) {
                int[] q=MODES[quality];
                MediaFormat fmt=MediaFormat.createVideoFormat("video/avc",q[0],q[1]);
                fmt.setInteger(MediaFormat.KEY_PRIORITY,0);
                fmt.setInteger(MediaFormat.KEY_FRAME_RATE,q[2]);
                fmt.setInteger(MediaFormat.KEY_OPERATING_RATE,120);
                fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,data.length);
                fmt.setInteger("low-latency",1);
                fmt.setInteger("allow-frame-drop",1);
                codec=MediaCodec.createDecoderByType("video/avc");
                codec.configure(fmt,surface,null,0);
                codec.start();
                lastReport=SystemClock.elapsedRealtime();
                drain=new Thread(()->render(codec,link),"Relay display");
                drain.start();
                app.live(Stream.this);
            }
            int index=codec.dequeueInputBuffer(80000);
            if(index<0) throw new IOException("Decoder stalled");
            codec.getInputBuffer(index).put(data,0,n);
            long pts=System.nanoTime()/1000;
            // Associate the rendered frame with its sender sequence without clock sync.
            if(number!=0) {
                pts=(pts&~127L)|(number&127);
                submittedAt.set(number&127,number);
            }
            codec.queueInputBuffer(index,0,n,pts,0);
        }
        public void close(){
            if(drain!=null){
                drain.interrupt();
                try{drain.join(100);}catch(InterruptedException ignored){}
            }
            if(codec!=null)codec.release();
        }
    }

    private void render(MediaCodec codec, Socket s) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        try {
            while(connected && !closed && !Thread.currentThread().isInterrupted()) {
                int i=codec.dequeueOutputBuffer(info,12000);
                if(i<0) continue;
                // Decode every reference frame, present only the latest ready image.
                long submitted=info.presentationTimeUs;
                int next;
                while((next=codec.dequeueOutputBuffer(info,0))>=0) {
                    codec.releaseOutputBuffer(i,false);
                    submitted=info.presentationTimeUs;
                    i=next;
                }
                decodeMs=(int)((System.nanoTime()/1000-submitted)/1000);
                codec.releaseOutputBuffer(i,0L);
                count++;
                long now=SystemClock.elapsedRealtime();
                if(now-lastReport>=1000) {
                    fps=Math.round(count*1000f/(now-lastReport));
                    if(datagrams)feedback((int)submittedAt.get((int)(submitted&127)),Math.max(decodeMs,0));
                    count=0; lastReport=now;
                    app.refresh(this);
                }
            }
        } catch(RuntimeException e) {if(socket==s) closeSocket();}
    }
}
