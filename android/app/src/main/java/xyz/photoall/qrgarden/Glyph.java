package xyz.photoall.qrgarden;

import android.graphics.*;
import android.graphics.drawable.Drawable;

final class Glyph extends Drawable {
    static final int SIZE=24;
    final int glyph,color;
    final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    Glyph(int glyph,int color){this.glyph=glyph;this.color=color;}
    public int getIntrinsicWidth(){return SIZE;}
    public int getIntrinsicHeight(){return SIZE;}
    void line(Canvas c,float... q){
        Path a=new Path();a.moveTo(q[0],q[1]);for(int i=2;i<q.length;i+=2)a.lineTo(q[i],q[i+1]);c.drawPath(a,p);
    }
    void box(Canvas c,float x,float y,float r,float b){c.drawRoundRect(x,y,r,b,1,1,p);}
    public void draw(Canvas c) {
        Rect r=getBounds();if(r.isEmpty())return;
        c.save();c.translate(r.left,r.top);float s=Math.min(r.width(),r.height())/24f;
        c.translate((r.width()-24*s)/2,(r.height()-24*s)/2);c.scale(s,s);
        p.setColor(color);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.65f);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
        switch(glyph){
            case 0: box(c,4,8,12,21);box(c,12,3,20,21);for(int j=7;j<18;j+=4)line(c,15,j,17,j);line(c,7,12,9,12);line(c,7,16,9,16);break;
            case 1:c.drawCircle(12,12,8,p);c.drawCircle(12,12,3,p);c.drawArc(6,6,18,18,194,89,false,p);break;
            case 2:
                c.drawCircle(12,12,6.5f,p);c.drawCircle(12,12,2.4f,p);
                for(int j=0;j<8;j++){c.save();c.rotate(j*45,12,12);line(c,12,3,12,5.5f);c.restore();}break;
            case 3:box(c,4,4,20,20);line(c,8,4,8,20);line(c,16,4,16,20);for(int y=8;y<=16;y+=4){line(c,4,y,8,y);line(c,16,y,20,y);}break;
            case 4:c.drawCircle(12,8,3.2f,p);c.drawCircle(8,15,3.2f,p);c.drawCircle(16,15,3.2f,p);break;
            case 5:line(c,2,20,10,6,14,13,17,9,22,20,2,20);line(c,8,10,10,12,12,10);break;
            case 6:line(c,8,21,4,17,7,11,9,14,14,4,14,10,19,13,20,17,16,21,8,21);break;
            case 7:c.drawCircle(12,12,9,p);c.drawCircle(12,12,5,p);line(c,12,12,18,6);break;
            case 8:c.drawOval(3,7,21,17,p);c.save();c.rotate(56,12,12);c.drawOval(3,7,21,17,p);c.restore();c.drawCircle(12,12,1,p);break;
            case 9:box(c,4,5,20,19);for(int j=8;j<18;j+=4){line(c,j,5,j,19);line(c,4,j,20,j);}break;
            case 10:line(c,5,8,5,5,19,5,19,8);line(c,12,6,12,20);line(c,8,20,16,20);break;
            case 11:line(c,3,14,21,14,17,20,7,20,3,14);box(c,8,9,17,14);line(c,12,9,12,5);break;
            case 12:line(c,12,20,12,13);c.drawCircle(12,10,5,p);line(c,6,21,18,21);break;
            case 13:
               box(c,3.5f,3.5f,9.5f,9.5f);box(c,14.5f,3.5f,20.5f,9.5f);box(c,3.5f,14.5f,9.5f,20.5f);
               line(c,14,14,17,14,17,17,20,17,20,21);line(c,14,18,14,21,17,21);break;
            case 14:line(c,12,15,12,3);line(c,8,7,12,3,16,7);line(c,8,10,5,10,5,21,19,21,19,10,16,10);break;
            case 15:
                line(c,3,9,6,9,11,5,11,19,6,15,3,15,3,9);
                c.drawArc(10,6,20,18,-49,98,false,p);c.drawArc(10,3,23,21,-42,84,false,p);break;
            case 16:line(c,4,9,6,9,11,5,11,19,6,15,4,15,4,9);line(c,15,9,21,15);line(c,21,9,15,15);break;
            case 17:
                for(int y=6;y<20;y+=6){int x=y==12?15:9;line(c,3,y,x-2,y);line(c,x+2,y,21,y);c.drawCircle(x,y,2,p);}break;
            case 18:line(c,5,6,19,6);line(c,5,11,19,11);line(c,5,16,14,16);break;
        }
        c.restore();
    }
    public void setAlpha(int alpha){p.setAlpha(alpha);invalidateSelf();}
    public void setColorFilter(ColorFilter cf){p.setColorFilter(cf);invalidateSelf();}
    public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}

