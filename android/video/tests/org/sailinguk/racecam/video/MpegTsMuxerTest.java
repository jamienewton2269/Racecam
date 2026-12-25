package org.sailinguk.racecam.video;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

public final class MpegTsMuxerTest {
    private static void check(boolean v,String reason){if(!v)throw new AssertionError(reason);}
    private static void rejects(Runnable r){try{r.run();throw new AssertionError("Expected rejection");}catch(IllegalArgumentException expected){}}
    private static int crc(byte[] data){int c=0xffffffff;for(byte b:data){c^=(b&255)<<24;for(int i=0;i<8;i++)c=(c<<1)^((c&0x80000000)!=0?0x04c11db7:0);}return c;}
    private static byte[] pack(List<byte[]> group,boolean lengths){
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(byte[] n:group){
            if(lengths){out.write(n.length>>>24);out.write(n.length>>>16);out.write(n.length>>>8);out.write(n.length);}
            else{out.write(0);out.write(0);out.write(0);out.write(1);}
            out.write(n,0,n.length);
        }return out.toByteArray();
    }
    private static void packets(byte[] stream){
        check(stream.length%188==0,"TS alignment");int[] last=new int[8192];java.util.Arrays.fill(last,-1);
        int pat=0,pmt=0,video=0,pcr=0;
        for(int pos=0;pos<stream.length;pos+=188){
            check((stream[pos]&255)==0x47,"TS sync");
            int pid=(stream[pos+1]&31)*256+(stream[pos+2]&255),control=(stream[pos+3]>>>4)&3,cc=stream[pos+3]&15;
            check(control==1||control==3,"payload and adaptation control");
            if(last[pid]>=0)check(cc==((last[pid]+1)&15),"Continuity counter");
            last[pid]=cc;
            if(pid==0)pat++;else if(pid==MpegTsMuxer.PMT_PID)pmt++;else if(pid==MpegTsMuxer.VIDEO_PID){video++;
                if(control==3&&((stream[pos+4]&255)>0)&&((stream[pos+5]&0x10)!=0))pcr++;
            }
        }
        check(pat>=1&&pmt>=1&&video>=1&&pcr>=1,"program tables/video/PCR");
    }
    public static void main(String[] args)throws Exception{
        check(crc(MpegTsMuxer.pat())==0,"PAT CRC");
        check(crc(MpegTsMuxer.pmt())==0,"PMT CRC");
        MpegTsMuxer m=new MpegTsMuxer();
        byte[] sps={0,0,0,1,0x67,0x42,1},pps={0,0,0,1,0x68,1},idr={0,0,0,1,0x65,1,2};
        check(m.mux(new byte[]{0,0,1,0x41,1},0).length==0,"skip until IDR");
        rejects(()->m.mux(idr,1));
        m.codecConfig(sps);m.codecConfig(pps);packets(m.mux(idr,1));
        rejects(()->m.mux(idr,1));rejects(()->m.mux(new byte[]{1,2,3},40));
        rejects(()->m.muxLengthPrefixed(new byte[]{0,0,0,100,1},40));
        byte[] ambiguous=new byte[260];ambiguous[2]=1;ambiguous[3]=0;ambiguous[4]=0x65;ambiguous[259]=1;
        check(MpegTsMuxer.nals(ambiguous,true).get(0).length==256,"Explicit lengths avoid start-code ambiguity");
        System.out.println("PASS PAT/PMT CRC, framing, decodable-start gate, monotonic PTS, continuity, PCR");
        if(args.length!=3)throw new IllegalArgumentException("input H264, output AnnexB TS, output length-framed TS required");
        List<byte[]> input=MpegTsMuxer.nals(Files.readAllBytes(Paths.get(args[0])),false);
        List<List<byte[]>> groups=new ArrayList<>();List<byte[]> group=new ArrayList<>();
        for(byte[] n:input){
            if((n[0]&31)==9&&!group.isEmpty()){groups.add(group);group=new ArrayList<>();}
            group.add(n);
        }
        if(!group.isEmpty())groups.add(group);
        MpegTsMuxer annex=new MpegTsMuxer(),lengths=new MpegTsMuxer();
        ByteArrayOutputStream a=new ByteArrayOutputStream(),b=new ByteArrayOutputStream();int frames=0;
        for(List<byte[]> g:groups){
            long pts=frames*1000000L/15;
            byte[] aa=annex.mux(pack(g,false),pts),bb=lengths.muxLengthPrefixed(pack(g,true),pts);
            check(aa.length>0&&java.util.Arrays.equals(aa,bb),"framing equivalence");
            a.write(aa);b.write(bb);frames++;
        }
        check(frames==30,"synthetic encoder must yield 30 access units");
        byte[] at=a.toByteArray(),bt=b.toByteArray();packets(at);packets(bt);
        Files.write(Paths.get(args[1]),at);Files.write(Paths.get(args[2]),bt);
        System.out.println("PASS "+frames+" encoded access units packaged as MPEG-TS both framings");
    }
}
