package io.masher.relay;

import android.graphics.*;

final class Glyph {
    private final Path path=new Path();
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private Canvas c;

    private void line(float... a){
        path.rewind();
        path.moveTo(a[0],a[1]);
        for(int i=2;i<a.length;i+=2) path.lineTo(a[i],a[i+1]);
        c.drawPath(path,p);
    }
    private void ring(float x,float y,float r){c.drawCircle(x,y,r,p);}
    private void box(float x,float y,float w,float h,float r){c.drawRoundRect(x,y,x+w,y+h,r,r,p);}
    private void arc(float radius,float start,float sweep){
        c.drawArc(-radius,-radius,radius,radius,start,sweep,false,p);
    }
    private void dot(float x,float y,float r){
        p.setStyle(Paint.Style.FILL);ring(x,y,r);p.setStyle(Paint.Style.STROKE);
    }
    void at(Canvas canvas,String name,float x,float y,float size,int color) {
        c=canvas;
        c.save();c.translate(x,y);c.scale(size/24,size/24);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.85f); p.setColor(color);
        p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        switch(name) {
            case "target":
                ring(0,0,8); dot(0,0,1.2f);
                for(int i=0;i<4;i++){line(0,-11,0,-6);c.rotate(90);} break;
            case "fire":
                c.rotate(35);box(-3,-5,6,13,.6f);line(-3,-5,0,-11,3,-5);line(-4,10,4,10);
                line(-7,3,-7,-3);line(7,6,7,-1);break;
            case "run":
                dot(4,-9,2.35f);line(-8,-2,-5,-5,1,-5,5,0,9,0);
                line(1,-5,-2,1,3,4,5,10);line(-3,4,-5,7,-10,7);break;
            case "jump":
                dot(1,-8,2.3f);line(-9,-1,-5,-4,1,-4,6,-6,9,-10);
                line(1,-4,-2,2,4,1,6,6);line(-2,2,-5,8,-10,9);break;
            case "duck":
                dot(4,-7,2.3f);line(-7,1,-3,-4,1,-4,5,1,10,1);
                line(1,-4,-4,3,4,3,6,8,9,8);line(-4,3,-2,8,-9,8);break;
            case "reload":
                arc(8,48,266);line(6,-10,6,-5,1,-5);
                line(0,-1,0,3);dot(0,7,1);break;
            case "car":
                box(-10,-2,20,8,2);line(-8,-2,-5,-8,5,-8,8,-2);
                line(-8,7,-8,9);line(8,7,8,9);line(-7,2,-5,2);line(5,2,7,2);break;
            case "exit":
                line(1,-9,-8,-9,-8,9,1,9);line(-2,0,10,0);line(5,-5,10,0,5,5);break;
            case "wheel":
                ring(0,0,9.5f);ring(0,0,4);
                for(int i=0;i<6;i++){line(0,-5,0,-9);c.rotate(60);}break;
            case "shield":
                line(0,-10,8,-7,8,0,6,5,0,10,-6,5,-8,0,-8,-7,0,-10);line(0,-5,0,4);break;
            case "eye":
                path.rewind();path.moveTo(-11,0);path.quadTo(0,-14,11,0);path.quadTo(0,14,-11,0);c.drawPath(path,p);
                ring(0,0,3);break;
            case "menu":for(int i=-5;i<=5;i+=5)line(-8,i,8,i);break;
            case "view":box(-4,-4,13,11,1);line(-8,3,-10,3,-10,-8,3,-8,3,-7);break;
            case "horn":line(-9,0,-6,0,3,-6,3,6,-6,2,-9,2,-9,0);line(-5,4,-4,7);arc(7,-23,46);arc(11,-27,54);break;
            case "light":line(-1,-7,-1,7);path.rewind();path.moveTo(-1,-7);path.cubicTo(13,-7,13,7,-1,7);c.drawPath(path,p);
                for(int i=-5;i<=5;i+=5)line(-5,i,-10,i+2);break;
            case "brake":ring(0,0,7);arc(11,-40,80);arc(11,140,80);line(-2,4,-2,-3,2,-3,3,-1,2,1,-2,1);break;
            case "gas":case "stop":
                boolean go=name.equals("gas");
                float w=go?6:10,h=go?10:7;
                box(-w,-h,2*w,2*h,2.5f);
                for(float i=-w+4;i<w;i+=4)line(i,-h+4,i,h-4);break;
            case "up":line(-5,3,0,-2,5,3);break;
            case "plane":line(0,-11,2,-9,2,-3,10,2,10,5,2,2,2,7,5,10,-5,10,-2,7,-2,2,-10,5,-10,2,-2,-3,-2,-9,0,-11);break;
            case "close":line(-6,-6,6,6);line(6,-6,-6,6);break;
            case "check":line(-8,0,-3,5,8,-6);break;
            case "down":line(-5,-2,0,3,5,-2);break;
        }
        c.restore();
    }
}
