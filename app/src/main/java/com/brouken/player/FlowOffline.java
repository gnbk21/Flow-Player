package com.brouken.player;

import java.io.*;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Sequential, bounded transfer journal. App-private filenames never come from a remote path. */
final class FlowOffline {
    static final int CHUNK = 4 * 1024 * 1024;
    static final long RESERVE = 256L * 1024 * 1024;
    static final AtomicBoolean BUSY = new AtomicBoolean();
    final String hash, name;
    final int index;
    final long length;
    final File partial, media, journal, caption;
    String captionDigest = "";
    long captionFrom;
    int captionDelay;

    private void validateTiming() throws IOException {
        if (captionFrom < 0 || captionFrom > 86400000L || captionDelay < -12000 || captionDelay > 12000
                || ((captionDelay != 0 || captionFrom != 0) && (!includeCaption || captionDigest.isEmpty())))
            throw new IOException("caption timing");
    }
    boolean includeCaption;
    final ArrayList<String> hashes = new ArrayList<>();

    static boolean valid(String hash, int index, long length) {
        return hash != null && hash.matches("[0-9a-f]{40}|[0-9a-f]{64}")
                && index > 0 && length > 0 && length <= 1024L * 1024 * 1024 * 1024;
    }
    static String query(String hash, int index) {
        return "device/offline?hash=" + hash + "&index=" + index;
    }
    FlowOffline(File root, String hash, int index, String name, long length) throws IOException {
        if (!valid(hash, index, length) || name == null || name.length() > 4096) throw new IOException();
        this.hash = hash;
        this.index = index;
        this.name = name;
        this.length = length;
        String id = hash + "-" + index;
        partial = new File(root, id + ".part");
        media = new File(root, id + ".video");
        journal = new File(root, id + ".job");
        caption = new File(root, id + ".vtt");
    }
    static FlowOffline read(File f) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            int version = in.readInt();
            if (version < 1 || version > 3) throw new IOException();
            FlowOffline job = new FlowOffline(f.getParentFile(), in.readUTF(), in.readInt(),
                    in.readUTF(), in.readLong());
            if (!f.equals(job.journal)) throw new IOException();
            int count = in.readInt();
            if (count < 0 || count > (job.length + CHUNK - 1) / CHUNK) throw new IOException();
            for (int k = 0; k < count; k++) {
                String hash = in.readUTF();
                if (hash.length() != 64) throw new IOException();
                job.hashes.add(hash);
            }
            if (version >= 2) {
                job.includeCaption = in.readBoolean();
                job.captionDigest = in.readUTF();
                if (!job.captionDigest.isEmpty() && !job.captionDigest.matches("[a-f0-9]{64}"))
                    throw new IOException();
            }
            if (version == 3) {
                job.captionFrom = in.readLong();
                job.captionDelay = in.readInt();
                job.validateTiming();
            }
            if (in.read() != -1) throw new IOException();
            return job;
        }
    }
    void checkpoint() throws IOException {
        File next = new File(journal.getPath() + ".new");
        try (FileOutputStream file = new FileOutputStream(next);
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(file))) {
            if (!includeCaption) {
                captionFrom = 0;
                captionDelay = 0;
            }
            validateTiming();
            out.writeInt(captionDelay == 0 ? 2 : 3);
            out.writeUTF(hash);
            out.writeInt(index);
            out.writeUTF(name);
            out.writeLong(length);
            out.writeInt(hashes.size());
            for (String digest : hashes) out.writeUTF(digest);
            out.writeBoolean(includeCaption);
            out.writeUTF(captionDigest);
            if (captionDelay != 0) {
                out.writeLong(captionFrom);
                out.writeInt(captionDelay);
            }
            out.flush();
            file.getFD().sync();
        }
        if (!next.renameTo(journal)) throw new IOException();
    }
    long saved() { return Math.min(length, (long) hashes.size() * CHUNK); }
    boolean finished() { return saved() == length && media.isFile() && media.length() == length; }

    static String digest(byte[] data, int count) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(data, 0, count);
            StringBuilder out = new StringBuilder(64);
            for (byte n : sha.digest()) {
                out.append(Character.forDigit((n & 255) >>> 4, 16));
                out.append(Character.forDigit(n & 15, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    interface Watch {
        void check() throws IOException;
        void progress(long bytes);
    }
    void verify(File file, Watch watch) throws IOException {
        if (file.length() < saved()) throw new IOException();
        byte[] data = new byte[CHUNK];
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            long remaining = saved();
            for (String expected : hashes) {
                watch.check();
                int count = (int)Math.min(CHUNK, remaining);
                in.readFully(data, 0, count);
                if (!expected.equals(digest(data, count))) throw new IOException("checksum");
                remaining -= count;
            }
        }
    }
    void exportTo(OutputStream out,Watch watch) throws IOException {
        if(!finished())throw new IOException("incomplete copy");
        long remaining=length;
        byte[] data=new byte[CHUNK];
        try(DataInputStream in=new DataInputStream(new FileInputStream(media))){
            for(String hash:hashes){
                watch.check();
                int count=(int)Math.min(CHUNK,remaining);
                in.readFully(data,0,count);
                if(!hash.equals(digest(data,count)))throw new IOException("checksum");
                out.write(data,0,count);
                remaining-=count;
                watch.progress(length-remaining);
            }
            if(remaining!=0 || in.read()!=-1)throw new IOException("length");
        }
    }
    void append(HttpURLConnection connection, RandomAccessFile out, Watch watch) throws IOException {
        long start = saved();
        int count = (int)Math.min(CHUNK, length - start);
        String range = "bytes " + start + "-" + (start + count - 1) + "/" + length;
        if (count <= 0 || connection.getResponseCode() != 206
                || !range.equals(connection.getHeaderField("Content-Range"))
                || !(hash + ":" + index).equals(connection.getHeaderField("X-Flow-File")))
            throw new IOException("range");
        String expected = connection.getHeaderField("X-Flow-SHA256");
        byte[] buf = new byte[count];
        try (DataInputStream in = new DataInputStream(connection.getInputStream())) {
            in.readFully(buf);
            if (in.read() != -1 || !digest(buf, count).equals(expected)) throw new IOException("integrity");
        }
        watch.check();
        out.seek(start);
        out.write(buf);
        out.getFD().sync();
        hashes.add(expected);
        checkpoint();
        watch.progress(saved());
    }
    boolean captionValid() {
        if (captionDigest.isEmpty() || !caption.isFile() || caption.length() > CHUNK) return false;
        try (DataInputStream in = new DataInputStream(new FileInputStream(caption))) {
            byte[] data = new byte[(int) caption.length()];
            in.readFully(data);
            return in.read() == -1 && captionDigest.equals(digest(data, data.length));
        } catch (IOException damaged) { return false; }
    }

    private void fetchCaption(FlowConnection owner, Watch watch) throws Exception {
        if (!includeCaption || captionValid()) return;
        HttpURLConnection conn = owner.offlineChunk(hash, index, length, -1);
        try {
            if (conn.getResponseCode() != 200 || !(hash + ":" + index).equals(conn.getHeaderField("X-Flow-File")))
                throw new IOException("caption");
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) >= 0;) {
                    if (n + bytes.size() > CHUNK) throw new IOException();
                    bytes.write(buffer, 0, n);
                }
                byte[] data = bytes.toByteArray();
                String sum = digest(data, data.length);
                if (!sum.equals(conn.getHeaderField("X-Flow-SHA256")) || data.length < 6
                        || !"WEBVTT".equals(new String(data, 0, 6, java.nio.charset.StandardCharsets.US_ASCII)))
                    throw new IOException("caption");
                watch.check();
                File next = new File(caption.getPath() + ".new");
                try (FileOutputStream out = new FileOutputStream(next)) {
                    out.write(data);
                    out.getFD().sync();
                }
                if (!next.renameTo(caption)) throw new IOException();
                captionDigest = sum;
                captionFrom = conn.getHeaderFieldInt("X-Flow-Caption-From-Ms", 0);
                captionDelay = conn.getHeaderFieldInt("X-Flow-Caption-Delay-Ms", 0);
                validateTiming();
                checkpoint();
            }
        } finally { conn.disconnect(); }
    }

    void transfer(FlowConnection owner, Watch watch) throws Exception {
        if (media.exists()) throw new IOException();
        checkpoint();
        fetchCaption(owner, watch);
        if (saved() > 0) verify(partial, watch);
        try (RandomAccessFile out = new RandomAccessFile(partial, "rw")) {
            out.setLength(saved());
            while (saved() < length) {
                watch.check();
                if (partial.getParentFile().getUsableSpace() < RESERVE + length - saved())
                    throw new IOException("space");
                HttpURLConnection conn = owner.offlineChunk(hash, index, length, saved());
                try { append(conn, out, watch); } finally { conn.disconnect(); }
            }
        }
        verify(partial, watch);
        watch.check();
        if (partial.length() != length || !partial.renameTo(media)) throw new IOException("finalize");
    }
    void remove() throws IOException {
        FlowCopySync.remove(media);
        for (File f : new File[]{media, partial, caption, new File(caption.getPath() + ".new"), new File(journal.getPath() + ".new"), journal})
            if (f.exists() && !f.delete()) throw new IOException();
    }
}
