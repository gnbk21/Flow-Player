package com.brouken.player;

import android.content.Context;
import android.net.Uri;
import android.util.AtomicFile;
import androidx.media3.common.Player;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** An opt-in, file and profile scoped queue. Never stores a login, device token or link. */
final class FlowCopySync implements Runnable, Player.Listener {
    static final ExecutorService NET = Executors.newSingleThreadExecutor();
    static final ExecutorService DISK = Executors.newSingleThreadExecutor();
    private final File media;
    private final Player player;
    private boolean started,closed;
    private long last = -1;
    private static AtomicFile journal(File media) {
        return new AtomicFile(new File(media.getPath()+".resume"));
    }
    private static synchronized JSONObject read(File media) throws Exception {
        AtomicFile file = journal(media);
        if (file.getBaseFile().length()>4096) throw new IOException();
        return new JSONObject(new String(file.readFully(),StandardCharsets.UTF_8));
    }
    private static synchronized void write(File media,JSONObject state) throws Exception {
        AtomicFile file=journal(media);
        FileOutputStream stream=file.startWrite();
        try {
            stream.write(state.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(stream);
        } catch (Exception e) { file.failWrite(stream); throw e; }
    }
    static synchronized void remove(File media) throws IOException {
        for (String suffix:new String[]{".resume",".resume.new",".resume.bak"}) {
            File f=new File(media.getPath()+suffix);
            if(f.exists()&&!f.delete())throw new IOException("checkpoint");
        }
    }
    static boolean enabled(Context c) {
        return c.getSharedPreferences("flow_hub",0).getBoolean("sync_copy",false);
    }
    static void enroll(FlowOffline job, FlowConnection owner) {
        if (!owner.features.reconcile) return;
        try {
            String scope=owner.call("device/reconcile",null).getString("scope");
            JSONObject mark=owner.call("progress?hash="+job.hash+"&index="+job.index,null);
            if (!scope.matches("[A-Z2-7]{16,64}") || !owner.active()) return;
            write(job.media,new JSONObject().put("scope",scope).put("revision",mark.getLong("revision"))
                    .put("hash",job.hash).put("index",job.index));
        } catch (Exception ignored) { /* A download can still be played locally. */ }
    }
    static FlowCopySync attach(Context c, Player p, Uri uri) {
        if (!enabled(c) || uri == null || !"file".equals(uri.getScheme()) || uri.getPath()==null) return null;
        File media=new File(uri.getPath());
        if (!new File(c.getNoBackupFilesDir(),"flow-offline").equals(media.getParentFile())
                || !media.getName().matches("(?:[a-f0-9]{40}|[a-f0-9]{64})-[1-9][0-9]{0,8}\\.video")) return null;
        return new FlowCopySync(media,p);
    }
    private FlowCopySync(File media,Player player){
        this.media=media;
        this.player=player;
        player.addListener(this);
        run();
    }
    @Override public void run() {
        if (closed) return;
        sample(false);
        FlowConnection.MAIN.postDelayed(this,10000);
    }
    @Override public void onIsPlayingChanged(boolean playing){
        if (playing) started=true;
        else if (player.getPlaybackState()==Player.STATE_READY) sample(false);
    }
    @Override public void onPlaybackStateChanged(int state){
        if (state==Player.STATE_ENDED) sample(true);
    }
    private void sample(boolean ended) {
        if (closed || !started || (!ended && player.getPlaybackState()!=Player.STATE_READY)) return;
        long duration=player.getDuration(),position=player.getCurrentPosition();
        if (duration<=0 || position<0 || position>duration || (!ended && (position==last || position==0))) return;
        if (ended && !FlowStreamPolicy.confirmedEnd(position,duration)) return;
        last=position;
        if (ended) started=false;
        DISK.execute(()->{
            try {
                synchronized(FlowCopySync.class){
                    if (!media.isFile()) return;
                    JSONObject state=read(media);
                    state.put("operation",UUID.randomUUID().toString().replace("-",""))
                            .put("position_ms",position).put("duration_ms",duration).put("ended",ended);
                    write(media,state);
                }
            } catch(Exception ignored) {}
        });
    }
    void close(){
        sample(false);
        closed=true;
        player.removeListener(this);
        FlowConnection.MAIN.removeCallbacks(this);
    }

    // An in-flight acknowledgement may advance the revision but cannot discard a later sample.
    static boolean ack(JSONObject now,JSONObject sent,long revision) throws Exception {
        if (!now.getString("scope").equals(sent.getString("scope"))
                || now.getLong("revision")!=sent.getLong("revision") || revision!=sent.getLong("revision")+1) return false;
        now.put("revision",revision);
        if (now.optString("operation").equals(sent.getString("operation"))) {
            now.remove("operation");
            now.remove("position_ms");
            now.remove("duration_ms");
            now.remove("ended");
        }
        return true;
    }
    static final class Conflict {
        final File media;
        final String title;
        final JSONObject local, remote;
        Conflict(File media,String title,JSONObject local,JSONObject remote) {
            this.media=media; this.title=title; this.local=local; this.remote=remote;
        }
    }

    static boolean reviewed(JSONObject now,JSONObject held) throws Exception {
        return now.getString("scope").equals(held.getString("scope"))
                && now.getString("operation").equals(held.getString("operation"))
                && now.getLong("revision")==held.getLong("revision")
                && now.getString("hash").equals(held.getString("hash"))
                && now.getInt("index")==held.getInt("index");
    }

    // A manual choice authorizes only the two checkpoints shown in the dialog.
    // A concurrent playback event on either side requires another review.
    static int resolve(Context c,FlowConnection owner,Conflict conflict,boolean local) {
        try {
            JSONObject held=conflict.local;
            if (!enabled(c) || !owner.active() ||
                    !owner.call("device/reconcile",null).getString("scope").equals(held.getString("scope"))
                    || !reviewed(read(conflict.media),held)) return -2;
            long revision=conflict.remote.getLong("revision");
            if (!enabled(c) || !owner.active()) return -1;
            if (local) {
                JSONObject change=new JSONObject(held.toString()).put("revision",revision);
                JSONObject receipt=owner.call("device/reconcile",change);
                if(receipt.getLong("revision")!=revision+1) return -2;
                revision++;
            } else {
                JSONObject mark=owner.call("progress?hash="+held.getString("hash")+"&index="+held.getInt("index"),null);
                if (mark.getLong("revision")!=revision) return -2;
            }
            synchronized (FlowCopySync.class) {
                JSONObject now=read(conflict.media);
                if (!reviewed(now,held)) return -2;
                now.put("revision",revision);
                for (String k:new String[]{"operation","ended","duration_ms","position_ms"}) now.remove(k);
                write(conflict.media,now);
            }
            return 1;
        } catch(FlowConnection.Status e) { return e.code==409?-2:-1; }
          catch(Exception ignored){return -1;}
    }

    static int flush(Context context,FlowConnection owner, File root, Conflict[] review) {
        if (owner==null || !owner.features.reconcile) return -1;
        int done=0;
        boolean conflict=false;
        try {
            File[] files=root.listFiles((dir,name)->name.endsWith(".video.resume"));
            if (files==null || files.length==0) return 0;
            String scope=owner.call("device/reconcile",null).getString("scope");
            for (File f:files) {
                if (!owner.active() || done>=32 || !enabled(context)) break;
                File media=new File(root,f.getName().substring(0,f.getName().length()-7));
                if (!media.isFile()) continue;
                JSONObject q;
                try { q=read(media); } catch(Exception ignored){continue;}
                if (!q.has("operation") || !scope.equals(q.optString("scope"))) continue;
                if (!media.getName().equals(q.optString("hash")+"-"+q.optInt("index")+".video")) continue;
                try {
                    JSONObject reply=owner.call("device/reconcile",q);
                    synchronized(FlowCopySync.class) {
                        JSONObject now=read(media);
                        if(ack(now,q,reply.getLong("revision"))) {write(media,now);done++;}
                    }
                } catch (FlowConnection.Status e) {
                    if(e.code!=409)throw e;
                    conflict=true;
                    if(review!=null && review[0]==null) {
                        FlowOffline job=FlowOffline.read(new File(root,q.getString("hash")+"-"+q.getInt("index")+".job"));
                        if (job.finished()) {
                            JSONObject mark=owner.call("progress?hash="+job.hash+"&index="+job.index,null);
                            review[0]=new Conflict(media,job.name,q,mark);
                        }
                    }
                }
            }
        } catch(Exception ignored) {return -1;}
        return conflict ? -2 : done;
    }
}
