package xyz.photoall.qrgarden;

import io.nayuki.qrcodegen.DataTooLongException;
import io.nayuki.qrcodegen.QrCode;
import io.nayuki.qrcodegen.QrSegment;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

public final class GardenSymbol {
    public enum Strength {
        L(2953,7,QrCode.Ecc.LOW), M(2331,15,QrCode.Ecc.MEDIUM),
        Q(1663,25,QrCode.Ecc.QUARTILE), H(1273,30,QrCode.Ecc.HIGH);
        public final int limit,percent;
        final QrCode.Ecc mode;
        Strength(int l,int p,QrCode.Ecc m){limit=l;percent=p;mode=m;}
    }
    public final int bytes, version, count, quiet, side, exportScale, exportEdge;
    public final Strength strength;
    private final boolean[] cells;
    public GardenSymbol(String input,Strength correction){
        if(input==null || input.trim().isEmpty()) throw new IllegalArgumentException("输入网址或文字");
        strength=correction;byte[] raw=input.getBytes(StandardCharsets.UTF_8);bytes=raw.length;
        if(bytes>correction.limit) throw new IllegalArgumentException("超出上限 · 最多 "+correction.limit+" 字节");
        final boolean utf8=input.codePoints().anyMatch(n->n>127);
        QrSegment bin=QrSegment.makeBytes(raw);
        QrCode code;
        try {
            code=QrCode.encodeSegments(utf8?Arrays.asList(QrSegment.makeEci(26),bin):Collections.singletonList(bin),
                                       correction.mode,1,40,-1,false);
        } catch(DataTooLongException e){
            // A maximum-length byte segment fills the symbol. Preserve every UTF-8 byte even if
            // the optional ECI header cannot fit (like iOS; scanners may infer UTF-8 from bytes).
            code=QrCode.encodeSegments(Collections.singletonList(bin),correction.mode,1,40,-1,false);
        }
        version=code.version;count=code.size;quiet=version>=30?12:4;side=count+2*quiet;
        exportScale=Math.max(20,(2050+side-1)/side);exportEdge=side*exportScale;
        cells=new boolean[count*count];
        for(int y=0;y<count;y++) for(int x=0;x<count;x++) cells[y*count+x]=code.getModule(x,y);
    }
    public boolean dark(int x,int y){return x>=0 && x<count && y>=0 && y<count && cells[y*count+x];}
    private static int ink(int value,int scale){
        return 0xff000000|(((value>>16)&255)*scale/100<<16)|(((value>>8)&255)*scale/100<<8)|((value&255)*scale/100);
    }
    public int[] colors(int tint){
        if(tint<0 || tint>=7)throw new IllegalArgumentException("tint");
        int[] out=new int[side*side];Arrays.fill(out,0xffffffff);
        final int[] shades={74,84,91,96,100};
        final int solid=ink(GardenColors.INK[tint],25);
        for(int y=0;y<count;y++) for(int x=0;x<count;x++) if(dark(x,y)){
            boolean eye=(x<7&&(y<7||y>=count-7))||(x>=count-7&&y<7);
            int grain=((x*379+y*107+x*y*13)^(x*43+y*97))%5;
            out[(y+quiet)*side+x+quiet]=version>=30?solid:ink(eye?GardenColors.KEY[tint]:GardenColors.INK[tint],tint==6?100:shades[grain]);
        }
        return out;
    }
    int[] columns(){
        int stride=Math.max(1,(count+43)/44);
        int[] data=new int[(count+stride-1)/stride*((count+stride-1)/stride)];int n=0;
        for(int y=0;y<count;y+=stride)for(int x=0;x<count;x+=stride){
            long found=-1;
            for(int dy=y;dy<Math.min(y+stride,count)&&found==-1;dy++)
                for(int dx=x;dx<Math.min(x+stride,count);dx++) if(dark(dx,dy)){
                    found=(dx+quiet)|((dy+quiet)<<16);break;
                }
            if(found!=-1)data[n++]=(int)found;
        }
        return Arrays.copyOf(data,n);
    }
    public byte[] png(int tint) throws IOException {
        final int[] pixels=colors(tint);
        ByteArrayOutputStream packed=new ByteArrayOutputStream();
        Deflater deflater=new Deflater(5);
        try(DeflaterOutputStream zip=new DeflaterOutputStream(packed,deflater,32768)){
            final byte[] scan=new byte[1+exportEdge*3];
            for(int y=0;y<side;y++){
                int offset=1;
                for(int x=0;x<side;x++){
                    int c=pixels[y*side+x];
                    for(int j=0;j<exportScale;j++){
                        scan[offset++]=(byte)(c>>>16);scan[offset++]=(byte)(c>>>8);scan[offset++]=(byte)c;
                    }
                }
                for(int j=0;j<exportScale;j++)zip.write(scan);
            }
        }finally{deflater.end();}
        ByteArrayOutputStream result=new ByteArrayOutputStream(packed.size()+64);
        DataOutputStream d=new DataOutputStream(result);
        d.writeLong(0x89504E470D0A1A0AL);
        ByteArrayOutputStream hd=new ByteArrayOutputStream(13); DataOutputStream h=new DataOutputStream(hd);
        h.writeInt(exportEdge);h.writeInt(exportEdge);h.write(new byte[]{8,2,0,0,0});
        chunk(d,"IHDR",hd.toByteArray());
        chunk(d,"sRGB",new byte[]{0});
        chunk(d,"IDAT",packed.toByteArray());chunk(d,"IEND",new byte[0]);
        return result.toByteArray();
    }
    private static void chunk(DataOutputStream d,String tag,byte[] bytes)throws IOException{
        byte[] label=tag.getBytes(StandardCharsets.US_ASCII);CRC32 crc=new CRC32();
        crc.update(label);crc.update(bytes);
        d.writeInt(bytes.length);d.write(label);d.write(bytes);d.writeInt((int)crc.getValue());
    }
}

