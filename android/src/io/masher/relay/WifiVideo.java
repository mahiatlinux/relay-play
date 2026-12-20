package io.masher.relay;

import android.os.SystemClock;
import android.util.Log;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.*;

// H.264 datagrams use a session key and a one-time return-address challenge from TLS.
final class WifiVideo extends Thread {
    static final int CHUNK=1336, GROUP=5, MAX=1024*1024;
    private final Stream owner;
    private final Socket link;
    private final DatagramSocket socket;
    private final SecretKeySpec key;
    private final Cipher cipher;
    private volatile boolean closed;

    WifiVideo(Stream owner,Socket link,byte[] config) throws Exception {
        super("Relay wireless video");
        this.owner=owner;
        this.link=link;
        key=new SecretKeySpec(config,0,16,"AES");
        cipher=Cipher.getInstance("AES/GCM/NoPadding");
        socket=new DatagramSocket();
        socket.setReceiveBufferSize(512*1024);
        socket.setSoTimeout(1800);
        socket.connect(link.getInetAddress(),link.getPort());
        DatagramPacket hello=new DatagramPacket(config,16,16,link.getInetAddress(),link.getPort());
        socket.send(hello);
    }
    void shutdown(){closed=true;socket.close();interrupt();}

    private static final class Frame {
        int id,size,pieces,count;
        final byte[] data=new byte[MAX+CHUNK];
        final byte[] parity=new byte[MAX/GROUP+CHUNK];
        final boolean[] have=new boolean[1024];
        void reset(int serial,int n){
            size=n;id=serial;count=0;pieces=(n+CHUNK-1)/CHUNK;
            Arrays.fill(have,false);
        }
        boolean add(byte[] packet,int part,int length){
            int groups=(pieces+GROUP-1)/GROUP;
            if(part<0||part>=pieces+groups||have[part])return false;
            if(part<pieces) {
                if(length!=Math.min(CHUNK,size-part*CHUNK))return false;
                System.arraycopy(packet,12,data,part*CHUNK,length);
                count++;
            }else{
                if(length!=CHUNK)return false;
                System.arraycopy(packet,12,parity,(part-pieces)*CHUNK,CHUNK);
            }
            have[part]=true;
            if(count==pieces)return true;
            if(count+groups<pieces)return false;
            for(int g=0;g<groups;g++) {
                if(!have[pieces+g])continue;
                int first=g*GROUP,end=Math.min(first+GROUP,pieces),missing=-1;
                for(int i=first;i<end;i++)if(!have[i]){
                    if(missing>=0){missing=-2;break;}
                    missing=i;
                }
                if(missing<0)continue;
                int dest=missing*CHUNK;
                System.arraycopy(parity,g*CHUNK,data,dest,CHUNK);
                for(int i=first;i<end;i++)if(i!=missing){
                    int base=i*CHUNK,n=Math.min(CHUNK,size-base);
                    for(int k=0;k<n;k++)data[dest+k]^=data[base+k];
                }
                have[missing]=true;
                count++;
            }
            return count==pieces;
        }
    }

    private static boolean intra(byte[] data,int length){
        for(int i=2;i+1<length;i++){
            if(data[i]==1&&data[i-1]==0&&data[i-2]==0) {
                int type=data[i+1]&31;
                if(type==5)return true;
                if(type==1)return false;
            }
        }
        return false;
    }

    public void run(){
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        byte[] buf=new byte[CHUNK+12],raw=new byte[MAX];
        ByteBuffer header=ByteBuffer.wrap(buf),nonce=ByteBuffer.allocate(12);
        DatagramPacket packet=new DatagramPacket(buf,buf.length);
        Frame[] frames={new Frame(),new Frame(),new Frame()};
        int last=0;
        boolean recovering=true;
        long lastFrame=SystemClock.elapsedRealtime(),lastRequest=0;
        try(Stream.Decoder decoder=owner.new Decoder(link)){
            while(!closed){
                if(SystemClock.elapsedRealtime()-lastFrame>1800)throw new IOException("Wireless video stalled");
                packet.setLength(buf.length);
                socket.receive(packet);
                if(packet.getLength()<13)continue;
                int id=header.getInt(0),size=header.getInt(4),part=header.getInt(8);
                if(id<=last||size<=16||size>MAX)continue;
                Frame frame=frames[id%frames.length];
                if(frame.id!=id)frame.reset(id,size);
                if(frame.size!=size || !frame.add(buf,part,packet.getLength()-12))continue;
                nonce.putInt(8,id);
                cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,nonce.array()));
                int n;
                try{n=cipher.doFinal(frame.data,0,size,raw);}
                catch(AEADBadTagException ignored){continue;}
                if(id!=last+1)recovering=true;
                last=id;
                if(recovering&&!intra(raw,n)){
                    long now=SystemClock.elapsedRealtime();
                    if(now-lastRequest>=85){
                        owner.requestKeyframe();
                        lastRequest=now;
                    }
                    continue;
                }
                recovering=false;
                if(closed)break;
                owner.datagrams=true;
                decoder.frame(raw,n,id);
                lastFrame=SystemClock.elapsedRealtime();
            }
        }catch(Exception e){
            if(!closed){
                Log.w("Relay","Switching to TLS video",e);
                owner.fallback(link);
            }
        }finally{socket.close();}
    }
}
