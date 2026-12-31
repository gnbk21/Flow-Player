package flow.lab;
import java.io.*;
import java.util.concurrent.*;

public class ReaderCheck {
    static class Fake implements SelectedReader.Pieces {
        int last;
        boolean closed;
        CountDownLatch blocked=new CountDownLatch(1);
        public void prioritize(int first,int last){this.last=last;}
        public byte[] verified(int i) {
            if(i==1){blocked.countDown();return null;}
            if(i==3)return new byte[]{9};
            return new byte[]{(byte)(i*4), (byte)(i*4+1), (byte)(i*4+2), (byte)(i*4+3)};
        }
        public void close(){closed=true;}
    }
    public static void main(String[] args)throws Exception{
        Fake p=new Fake();
        SelectedReader reader=new SelectedReader(p,2,12,4);
        byte[] out=new byte[6];
        long first=reader.seek();
        assert reader.read(first,0,out,0,6)==2 && out[0]==2 && out[1]==3 && p.last==3;
        FutureTask<Boolean> wait=new FutureTask<>(()->{
            try {reader.read(first,2,out,0,4); return false;}
            catch(InterruptedIOException e){return true;}
        });
        new Thread(wait).start();
        assert p.blocked.await(1,TimeUnit.SECONDS);
        long next=reader.seek();
        assert wait.get(1,TimeUnit.SECONDS);
        assert reader.read(next,6,out,0,4)==4 && out[0]==8;
        assert reader.read(next,12,out,0,1)==-1;
        try {reader.read(next,10,out,0,2);throw new AssertionError();}catch(IOException expected){}
        try {reader.read(next,13,out,0,2);throw new AssertionError();}catch(IllegalArgumentException expected){}
        reader.close();
        assert p.closed;
        try {reader.read(next,0,out,0,1);throw new AssertionError();}catch(InterruptedIOException expected){}
        System.out.println("PASS selected boundaries, seek cancellation, short piece, EOF and teardown (fake source)");
    }
}
