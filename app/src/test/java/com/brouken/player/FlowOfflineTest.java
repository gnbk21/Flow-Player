package com.brouken.player;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import java.io.*;
import java.net.*;

public class FlowOfflineTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final String hash = "0123456789012345678901234567890123456789";
    private final FlowOffline.Watch watch = new FlowOffline.Watch() {
        public void check() {}
        public void progress(long size) {}
    };

    @Test public void exactCaptionTimingSurvivesRestart() throws Exception {
        FlowOffline job = new FlowOffline(temp.getRoot(), hash, 1, "episode.mkv", 3);
        job.includeCaption = true;
        job.captionDigest = FlowOffline.digest(new byte[]{1},1);
        job.captionFrom = 140000;
        job.captionDelay = 8000;
        job.checkpoint();
        FlowOffline loaded = FlowOffline.read(job.journal);
        assertEquals(140000, loaded.captionFrom);
        assertEquals(8000, loaded.captionDelay);
        assertFalse(loaded.captionValid());
        try (RandomAccessFile journal = new RandomAccessFile(job.journal,"rw")) {
            journal.seek(journal.length()-4);
            journal.writeInt(12001);
        }
        try { FlowOffline.read(job.journal); fail(); } catch (IOException expected) {}
    }

    @Test public void previousCaptionJournalHasNoOffset() throws Exception {
        FlowOffline job = new FlowOffline(temp.getRoot(),hash,1,"sample.mp4",3);
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(job.journal))) {
            out.writeInt(2); out.writeUTF(hash); out.writeInt(1); out.writeUTF(job.name);
            out.writeLong(3); out.writeInt(0); out.writeBoolean(false); out.writeUTF("");
        }
        assertEquals(0, FlowOffline.read(job.journal).captionDelay);
    }

    private HttpURLConnection response(String range, String key, byte[] data, String sum) throws Exception {
        return new HttpURLConnection(new URL("http://example.invalid")) {
            public boolean usingProxy() { return false; }
            public void connect() {}
            public void disconnect() {}
            public int getResponseCode() { return 206; }
            public String getHeaderField(String name) {
                if ("Content-Range".equals(name)) return range;
                if ("X-Flow-File".equals(name)) return key;
                return sum;
            }
            public InputStream getInputStream() { return new ByteArrayInputStream(data); }
        };
    }

    @Test public void neverTrustAPathOrLength() {
        assertFalse(FlowOffline.valid("../file", 1, 8));
        assertFalse(FlowOffline.valid(hash, 0, 8));
        assertFalse(FlowOffline.valid(hash, 1, Long.MAX_VALUE));
        assertFalse(FlowOffline.valid(hash, 1, -7));
    }

    @Test public void rejectMismatchedResponsesBeforeCommit() throws Exception {
        FlowOffline job = new FlowOffline(temp.getRoot(), hash, 1, "../../film", 3);
        assertEquals(temp.getRoot(), job.partial.getParentFile());
        byte[] data = {1,2,3};
        String sum = FlowOffline.digest(data, 3);
        String range = "bytes 0-2/3";
        try (RandomAccessFile out = new RandomAccessFile(job.partial, "rw")) {
            for (HttpURLConnection c : new HttpURLConnection[]{
                    response("bytes 1-3/4", hash+":1", data, sum),
                    response(range, hash+":2", data, sum),
                    response(range, hash+":1", data, "bad"),
                    response(range, hash+":1", new byte[]{1}, sum),
                    response(range, hash+":1", new byte[]{1,2,3,4}, sum)}) {
                try { job.append(c, out, watch); fail(); } catch (IOException expected) {}
                assertEquals(0, out.length());
            }
            job.append(response(range, hash+":1", data, sum), out, watch);
        }
        FlowOffline restored = FlowOffline.read(job.journal);
        assertEquals(3, restored.saved());
        assertFalse(restored.finished());
        assertTrue(job.partial.renameTo(job.media));
        assertTrue(restored.finished());
        restored.verify(job.media, watch);
        ByteArrayOutputStream exported=new ByteArrayOutputStream();
        restored.exportTo(exported,watch);
        assertArrayEquals(data,exported.toByteArray());
        try (RandomAccessFile file = new RandomAccessFile(job.media, "rw")) { file.write(5); }
        try { restored.verify(job.media, watch); fail(); } catch (IOException expected) {}
        exported.reset();
        try { restored.exportTo(exported,watch); fail(); } catch (IOException expected) {}
        assertEquals(0,exported.size());
        restored.remove();
        assertFalse(restored.finished());
    }
}
