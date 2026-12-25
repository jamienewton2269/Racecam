package org.sailinguk.racecam.video;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Single H.264 video program in 188-byte MPEG-TS packets, no audio or network.
 * Accepts MediaCodec Annex-B or 4-byte length-framed access units; PTS in us.
 * Caller must send complete packets in order to an authorized transport.
 */
public final class MpegTsMuxer {
    public static final int PACKET=188, PMT_PID=0x100, VIDEO_PID=0x101;
    private static final int MAX_ACCESS_UNIT=4*1024*1024;
    private final int[] cc=new int[8192];
    private byte[] sps,pps;
    private long baseUs=-1,lastUs=-1,lastPsiUs=-1;

    private static int start(byte[] p,int i){
        if(i+3<=p.length&&p[i]==0&&p[i+1]==0&&p[i+2]==1)return 3;
        if(i+4<=p.length&&p[i]==0&&p[i+1]==0&&p[i+2]==0&&p[i+3]==1)return 4;
        return 0;
    }
    private static int kind(byte[] n){
        if(n.length==0||(n[0]&0x80)!=0)throw new IllegalArgumentException("Invalid AVC NAL");
        int t=n[0]&31;
        if(t<1||t>23)throw new IllegalArgumentException("Unsupported AVC NAL type");
        return t;
    }
    /** Copies validated NAL units without framing. */
    static List<byte[]> nals(byte[] input,boolean lengthFramed){
        if(input==null||input.length<1||input.length>MAX_ACCESS_UNIT)throw new IllegalArgumentException("Invalid AVC access unit");
        List<byte[]> result=new ArrayList<>();
        int prefix=start(input,0);
        if(!lengthFramed){
            if(prefix==0)throw new IllegalArgumentException("Annex-B start code required");
            int off=prefix;
            for(int i=off;i<input.length;){
                int n=start(input,i);
                if(n>0){
                    int end=i;while(end>off&&input[end-1]==0)end--;
                    byte[] nal=Arrays.copyOfRange(input,off,end);kind(nal);result.add(nal);
                    off=i+n;i=off;
                }else i++;
            }
            int end=input.length;while(end>off&&input[end-1]==0)end--;
            byte[] nal=Arrays.copyOfRange(input,off,end);kind(nal);result.add(nal);
        }else{
            int off=0;
            while(off<input.length){
                if(input.length-off<4)throw new IllegalArgumentException("Truncated AVC length");
                long length=((long)(input[off]&255)<<24)|((long)(input[off+1]&255)<<16)|((long)(input[off+2]&255)<<8)|(input[off+3]&255);
                off+=4;
                if(length<1||length>input.length-off)throw new IllegalArgumentException("Invalid AVC length");
                byte[] nal=Arrays.copyOfRange(input,off,off+(int)length);kind(nal);result.add(nal);off+=(int)length;
            }
        }
        if(result.size()>4096)throw new IllegalArgumentException("Excess AVC NAL units");
        return result;
    }
    /** Codec config fragments such as csd-0/csd-1, or an AVCDecoderConfigurationRecord. */
    public synchronized void codecConfig(byte[] fragment){
        if(fragment==null||fragment.length==0||fragment.length>65536)throw new IllegalArgumentException("Invalid AVC config");
        if(fragment[0]==1&&start(fragment,0)==0){
            if(fragment.length<7||(fragment[4]&3)!=3)throw new IllegalArgumentException("Only four-byte AVC lengths supported");
            int count=fragment[5]&31,off=6;
            for(int set=0;set<2;set++){
                if(set==1){if(off>=fragment.length)throw new IllegalArgumentException("Missing PPS count");count=fragment[off++]&255;}
                if(count<1)throw new IllegalArgumentException("Missing parameter set");
                for(int i=0;i<count;i++){
                    if(off+2>fragment.length)throw new IllegalArgumentException("Truncated config length");
                    int len=(fragment[off]&255)*256+(fragment[off+1]&255);off+=2;
                    if(len<1||off+len>fragment.length)throw new IllegalArgumentException("Truncated config NAL");
                    byte[] nal=Arrays.copyOfRange(fragment,off,off+len);
                    if(kind(nal)!=(set==0?7:8))throw new IllegalArgumentException("Unexpected parameter set");
                    remember(nal);off+=len;
                }
            }
            // High-profile avcC may append extension fields; SPS/PPS above remain sufficient.
        }else for(byte[] nal:nals(fragment,false))remember(nal);
    }
    public synchronized void codecConfigLengthPrefixed(byte[] fragment){for(byte[] nal:nals(fragment,true))remember(nal);}
    private void remember(byte[] nal){
        int t=kind(nal);
        if((t==7||t==8)&&nal.length>65536)throw new IllegalArgumentException("Oversized AVC parameter set");
        if(t==7)sps=nal.clone();else if(t==8)pps=nal.clone();
    }
    private void putNal(ByteArrayOutputStream out,byte[] nal){
        out.write(0);out.write(0);out.write(0);out.write(1);out.write(nal,0,nal.length);
    }
    /** First output is an IDR with SPS/PPS; subsequent PTS must increase monotonically. */
    public synchronized byte[] mux(byte[] input,long ptsUs){return muxImpl(input,ptsUs,false);}
    public synchronized byte[] muxLengthPrefixed(byte[] input,long ptsUs){return muxImpl(input,ptsUs,true);}
    private byte[] muxImpl(byte[] input,long ptsUs,boolean lengthFramed){
        if(ptsUs<0)throw new IllegalArgumentException("Invalid timestamp");
        List<byte[]> nals=nals(input,lengthFramed);boolean idr=false,hasSps=false,hasPps=false,vcl=false;
        for(byte[] nal:nals){
            int t=kind(nal);remember(nal);
            if(t==5)idr=true;if(t==7)hasSps=true;if(t==8)hasPps=true;if(t>=1&&t<=5)vcl=true;
        }
        if(!vcl)return new byte[0]; // config-only is not an observation
        if(baseUs<0&&!idr)return new byte[0]; // wait for independent decodable start
        if(idr&&(sps==null||pps==null))throw new IllegalArgumentException("IDR lacks SPS/PPS");
        if(lastUs>=0&&ptsUs<=lastUs)throw new IllegalArgumentException("Non-monotonic encoder PTS");
        if(baseUs<0)baseUs=ptsUs;
        long elapsed=ptsUs-baseUs;
        long clock=((elapsed/1000)*90+((elapsed%1000)*90)/1000)&0x1ffffffffL;
        long presentation=(clock+9000)&0x1ffffffffL;
        ByteArrayOutputStream es=new ByteArrayOutputStream(input.length+256);
        int begin=0;
        if(kind(nals.get(0))==9){putNal(es,nals.get(0));begin=1;}
        if(idr){
            if(!hasSps)putNal(es,sps);
            if(!hasPps)putNal(es,pps);
        }
        for(int i=begin;i<nals.size();i++)putNal(es,nals.get(i));
        byte[] elementary=es.toByteArray();
        ByteArrayOutputStream ts=new ByteArrayOutputStream(elementary.length+512);
        if(lastPsiUs<0||idr||ptsUs-lastPsiUs>=500000){
            psi(ts,0,pat());psi(ts,PMT_PID,pmt());lastPsiUs=ptsUs;
        }
        ByteArrayOutputStream pes=new ByteArrayOutputStream(elementary.length+14);
        for(int b:new int[]{0,0,1,0xe0,0,0,0x80,0x80,5})pes.write(b);
        pts(pes,presentation);pes.write(elementary,0,elementary.length);
        byte[] packet=pes.toByteArray();int offset=0;
        while(offset<packet.length){
            boolean first=offset==0;int n=Math.min(packet.length-offset,first?176:184);
            tsPacket(ts,VIDEO_PID,first,packet,offset,n,first?clock:-1,first&&idr);
            offset+=n;
        }
        lastUs=ptsUs;
        return ts.toByteArray();
    }
    private static void pts(ByteArrayOutputStream out,long value){
        out.write((int)(0x21|((value>>>29)&0x0e)));
        out.write((int)(value>>>22)&255);
        out.write((int)(1|((value>>>14)&0xfe)));
        out.write((int)(value>>>7)&255);
        out.write((int)(1|((value<<1)&0xfe)));
    }
    private static void pcr(ByteArrayOutputStream out,long base){
        out.write((int)(base>>>25)&255);out.write((int)(base>>>17)&255);out.write((int)(base>>>9)&255);
        out.write((int)(base>>>1)&255);out.write((int)(((base&1)<<7)|0x7e));out.write(0);
    }
    private static byte[] section(int... data){
        ByteArrayOutputStream out=new ByteArrayOutputStream();int crc=0xffffffff;
        for(int b:data){
            out.write(b);crc^=(b&255)<<24;
            for(int i=0;i<8;i++)crc=(crc<<1)^((crc&0x80000000)!=0?0x04c11db7:0);
        }
        out.write(crc>>>24);out.write(crc>>>16);out.write(crc>>>8);out.write(crc);return out.toByteArray();
    }
    static byte[] pat(){return section(0x00,0xb0,0x0d,0x00,0x01,0xc1,0x00,0x00,0x00,0x01,0xe1,0x00);}
    static byte[] pmt(){return section(0x02,0xb0,0x12,0x00,0x01,0xc1,0x00,0x00,0xe1,0x01,0xf0,0x00,0x1b,0xe1,0x01,0xf0,0x00);}
    private void psi(ByteArrayOutputStream out,int pid,byte[] data){
        out.write(0x47);out.write(0x40|((pid>>>8)&31));out.write(pid&255);out.write(0x10|(cc[pid]++&15));out.write(0);out.write(data,0,data.length);
        for(int i=5+data.length;i<PACKET;i++)out.write(255);
    }
    private void tsPacket(ByteArrayOutputStream out,int pid,boolean start,byte[] src,int offset,int size,long pcrBase,boolean random){
        int adaptation=184-size;
        out.write(0x47);out.write((start?0x40:0)|((pid>>>8)&31));out.write(pid&255);out.write((adaptation>0?0x30:0x10)|(cc[pid]++&15));
        if(adaptation>0){
            out.write(adaptation-1);
            if(adaptation>1){
                out.write((pcrBase>=0?0x10:0)|(random?0x40:0));
                int remaining=adaptation-2;
                if(pcrBase>=0){pcr(out,pcrBase);remaining-=6;}
                for(int i=0;i<remaining;i++)out.write(255);
            }
        }
        out.write(src,offset,size);
    }
}
