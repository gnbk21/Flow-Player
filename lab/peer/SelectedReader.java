package flow.lab;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

/** Bounded single-reader selected-file source. Each seek cancels outstanding reads. */
final class SelectedReader implements AutoCloseable {
    interface Pieces extends AutoCloseable {
        void prioritize(int first, int last) throws IOException;
        // Either return exactly one verified piece, return null while waiting, or throw.
        byte[] verified(int index) throws IOException;
        void close();
    }
    private final Pieces pieces;
    private final long start, length;
    private final int pieceSize;
    private final AtomicLong generation=new AtomicLong();
    private volatile boolean closed;
    private int current=-1;
    private byte[] cache;
    SelectedReader(Pieces pieces,long start,long length,int size) {
        if(start<0 || length<=0 || size<=0 || start>Long.MAX_VALUE-length ||
                (start+length-1)/size>Integer.MAX_VALUE-8)throw new IllegalArgumentException();
        this.pieces=pieces;
        this.start=start;
        this.length=length;
        this.pieceSize=size;
    }
    long seek() { return generation.incrementAndGet(); }
    private void check(long epoch) throws InterruptedIOException {
        if(closed || epoch!=generation.get() || Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("range cancelled");
    }
    synchronized int read(long epoch,long at,byte[] out,int offset,int count) throws IOException {
        check(epoch);
        if(at<0 || at>length || offset<0 || count<0 || offset>out.length-count)
            throw new IllegalArgumentException();
        if(count==0)return 0;
        if(at==length)return -1;
        int index=(int)((start+at)/pieceSize);
        int inside=(int)((start+at)%pieceSize);
        int n=(int)Math.min(Math.min(count,length-at),pieceSize-inside);
        if(current!=index) {
            pieces.prioritize(index,Math.min(index+3,(int)((start+length-1)/pieceSize)));
            long begin=System.nanoTime();
            while(true) {
                check(epoch);
                if(System.nanoTime()-begin>15_000_000_000L)throw new IOException("piece timeout");
                byte[] bytes=pieces.verified(index);
                if(bytes!=null){
                    if(bytes.length>pieceSize || bytes.length<inside+n)throw new IOException("short piece");
                    cache=bytes;
                    current=index;
                    break;
                }
                try {Thread.sleep(30);}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException();}
            }
        }
        check(epoch);
        if(cache.length<inside+n)throw new IOException("short piece");
        System.arraycopy(cache,inside,out,offset,n);
        return n;
    }
    @Override public void close(){
        seek();
        closed=true;
        synchronized(this){
            if(cache!=null)Arrays.fill(cache,(byte)0);
            cache=null;
            pieces.close();
        }
    }
}
