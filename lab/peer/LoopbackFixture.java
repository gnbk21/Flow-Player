package flow.lab;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.libtorrent4j.*;
import org.libtorrent4j.swig.settings_pack;

/**
 * Private device lab only. Builds its own trackerless metadata from two owned
 * aligned clips. The seed and downloader must be on the same device. This class
 * has no entry point from production, the URL handler or the share sheet.
 */
final class LoopbackFixture implements SelectedReader.Pieces {
    static final int SIZE=256*1024;
    private final SessionManager session=new SessionManager();
    private final TorrentInfo info;
    private TorrentHandle handle;
    private final File media;
    private final int selected;
    private boolean closed;
    private static void ascii(OutputStream out,String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
    }
    static byte[] descriptor(File first,File second) throws Exception {
        if(first.length()%SIZE!=0)throw new IOException("align first test clip");
        ByteArrayOutputStream b=new ByteArrayOutputStream(), hashes=new ByteArrayOutputStream();
        ascii(b,"d4:infod5:filesl");
        int k=0;
        byte[] block=new byte[SIZE];
        for(File f:new File[]{first,second}){
            long left=f.length();
            if(!f.isFile()||left<=0||left>512L*1024*1024)throw new IOException("fixture length");
            ascii(b,"d6:lengthi"+left+"e4:pathl5:"+k+++".mkvee");
            try(DataInputStream in=new DataInputStream(new FileInputStream(f))){
                while(left>0){
                    int n=(int)Math.min(left,SIZE);
                    in.readFully(block,0,n);
                    MessageDigest sha=MessageDigest.getInstance("SHA-1");
                    sha.update(block,0,n);
                    hashes.write(sha.digest());
                    left-=n;
                }
            }
        }
        ascii(b,"e4:name4:demo12:piece lengthi"+SIZE+"e6:pieces"+hashes.size()+":");
        hashes.writeTo(b);
        ascii(b,"7:privatei1eee");
        return b.toByteArray();
    }
    LoopbackFixture(File first,File second,File emptySandbox,int selected,int seedPort) throws Exception {
        if(selected<0||selected>1||seedPort<1024||seedPort>65535 || !emptySandbox.mkdir())
            throw new IOException("new private destination required");
        this.selected=selected;
        media=new File(emptySandbox,"demo/"+selected+".mkv");
        info=new TorrentInfo(descriptor(first,second));
        if(!info.isValid() || !info.isPrivate() || info.numFiles()!=2 || info.pieceLength()!=SIZE)
            throw new IOException("fixture invalid");
        SettingsPack settings=new SettingsPack().connectionsLimit(2).uploadRateLimit(8192)
                .listenInterfaces("127.0.0.1:0")
                .setString(settings_pack.string_types.outgoing_interfaces.swigValue(),"127.0.0.1");
        for(settings_pack.bool_types opt:new settings_pack.bool_types[]{settings_pack.bool_types.enable_dht,
            settings_pack.bool_types.enable_lsd,settings_pack.bool_types.enable_upnp,settings_pack.bool_types.enable_natpmp})
            settings.setBoolean(opt.swigValue(),false);
        boolean success=false;
        try {
            session.start(new SessionParams(settings));
            Priority[] priorities={Priority.IGNORE,Priority.IGNORE};
            priorities[selected]=Priority.DEFAULT;
            session.download(info,emptySandbox,null,priorities,Collections.singletonList(
                    new TcpEndpoint("127.0.0.1",seedPort)),TorrentFlags.DISABLE_DHT
                    .or_(TorrentFlags.DISABLE_LSD).or_(TorrentFlags.DISABLE_PEX));
            for(int i=0;i<100;i++){
                handle=session.find(info.infoHash());
                if(handle!=null && handle.isValid() && handle.filePriority(1-selected)==Priority.IGNORE){
                    handle.resume();
                    success=true;
                    return;
                }
                Thread.sleep(30);
            }
            throw new IOException("could not select fixture file");
        } finally { if(!success)close(); }
    }
    SelectedReader reader(){
        return new SelectedReader(this,info.files().fileOffset(selected),info.files().fileSize(selected),SIZE);
    }
    private long within(int index) throws IOException {
        long p=(long)index*SIZE-info.files().fileOffset(selected);
        if(closed||p<0||p>=info.files().fileSize(selected))throw new IOException("outside selected file");
        return p;
    }
    public void prioritize(int first,int last)throws IOException {
        within(first);within(last);
        handle.clearPieceDeadlines();
        for(int i=first;i<=last;i++)handle.setPieceDeadline(i,200+(i-first)*750);
    }
    public byte[] verified(int index) throws IOException {
        long offset=within(index);
        if(!handle.havePiece(index))return null;
        byte[] data=new byte[info.pieceSize(index)];
        if(offset+data.length>media.length())return null;
        try(RandomAccessFile f=new RandomAccessFile(media,"r")){
            f.seek(offset);
            f.readFully(data);
        }
        // The disk cache may trail the native verified-piece event.
        try {
            StringBuilder hex=new StringBuilder();
            for(byte b:MessageDigest.getInstance("SHA-1").digest(data))
                hex.append(String.format(Locale.ROOT,"%02x",b&255));
            return info.hashForPiece(index).toHex().equalsIgnoreCase(hex.toString())?data:null;
        } catch(NoSuchAlgorithmException e){throw new IOException(e);}
    }
    public void close(){
        if(closed)return;
        closed=true;
        try {
            if(handle!=null && handle.isValid()) {
                handle.clearPieceDeadlines();
                handle.pause();
                session.remove(handle);
            }
        } finally { if(session.isRunning())session.stop(); }
    }
}
