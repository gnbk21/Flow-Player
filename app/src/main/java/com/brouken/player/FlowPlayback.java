package com.brouken.player;

import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;
import android.widget.Toast;
import androidx.media3.common.Player;
import org.json.JSONObject;
import java.util.ArrayDeque;

/** Both engines expose the same Media3 listener. All server IO is serialized off the UI thread. */
final class FlowPlayback implements Player.Listener, AutoCloseable {
    private final Context context;
    private final Player player;
    private final FlowConnection server;
    private boolean ready, started, userSeek, settling;
    private volatile boolean closed;
    private String leaseId;
    private volatile String healthQuery;
    JSONObject health() throws Exception {
        String query = healthQuery;
        if (query == null || !server.active() || closed) return null;
        return server.call(query, null);
    }
    private long leaseInterval;
    private final Runnable lease = new Runnable() {
        @Override public void run() {
            if (closed || !server.active() || leaseId == null) return;
            if (!player.getPlayWhenReady() || player.getPlaybackState() == Player.STATE_IDLE
                    || player.getPlaybackState() == Player.STATE_ENDED) {
                FlowConnection.MAIN.postDelayed(this, leaseInterval);
                return;
            }
            FlowConnection.IO.execute(() -> {
                if (closed || !server.active()) return;
                long delay = leaseInterval;
                try {
                    server.call("device/lease", new JSONObject().put("id", leaseId));
                } catch (Exception ex) {
                    if (ex instanceof FlowConnection.Status
                            && FlowStreamPolicy.stopHttpRecovery(((FlowConnection.Status) ex).code)) return;
                    delay = Math.min(5000L, leaseInterval);
                }
                if (!closed) FlowConnection.MAIN.postDelayed(this, delay);
            });
        }
    };
    private long resume, seekDeadline;
    private volatile boolean failed;
    private volatile String session;
    private volatile String hash;
    private volatile int index;
    private JSONObject incoming;
    private boolean committed,firstFrame,sentReady;
    private long lastNumber;
    boolean timing(){return !closed && hash!=null && server.active() && server.features.timing;}
    boolean canSaveTiming(){return timing()&&server.features.editShelf;}
    JSONObject offset(JSONObject change)throws Exception{
        if(!timing())throw new java.io.IOException();
        return change==null?server.call("device/timing?hash="+hash+"&index="+index,null)
            :server.call("device/timing",change.put("hash",hash).put("index",index));
    }
    boolean available(){return !closed&&!failed&&ready&&server.active()&&server.features.transfer;}
    boolean localRecoveryAllowed(){return !closed && !failed && incoming==null && server.active();}
    boolean receiving(){return incoming!=null&&!committed;}
    void choose(android.app.Activity a){if(available())FlowScreens.choose(a,this,server);}
    void offer(android.app.Activity a,String target){
        if(!available()||!started||player.getPlaybackState()!=Player.STATE_READY)return;
        boolean playing=player.getPlayWhenReady();
        player.pause();
        long at=player.getCurrentPosition();
        emit("pause");
        FlowConnection.IO.execute(()->{
            if(closed||failed)return;
            long rev=revision;
            FlowScreens.send(server,"offer",q->q.put("hash",hash).put("index",index)
                .put("session",session).put("revision",rev).put("position",at).put("play",playing).put("to",target),
                result->FlowScreens.outgoing(a,server,this,player,result,playing,at));
        });
    }
    @Override public void onRenderedFirstFrame(){firstFrame=true;}
    private final Runnable screen=new Runnable(){
        int failures;
        @Override public void run(){
            if(closed||incoming==null||!server.active())return;
            String id=incoming.optString("id");
            long at=Math.max(0,player.getCurrentPosition());
            boolean announce=!sentReady&&firstFrame&&player.getPlaybackState()==Player.STATE_READY
                &&Math.abs(at-incoming.optLong("position_ms"))<=1500;
            FlowScreens.send(server,announce?"ready":"status",q->{
                q.put("id",id);
                if(announce)q.put("hash",hash).put("index",index).put("session",session).put("frame",true).put("position",at);
            },r->{
                if(closed)return;
                if(r==null){
                    if(++failures<4){FlowConnection.MAIN.postDelayed(this,1500);return;}
                    if(!committed){player.pause();fail();}
                    return;
                }
                failures=0;
                String state=r.optString("state");
                if("cancelled".equals(state)){player.pause();fail();return;}
                if("ready".equals(state))sentReady=true;
                if("committed".equals(state)){
                    if(!committed){
                        committed=true;
                        resume=0;
                        ready=true;
                        player.setPlayWhenReady(incoming.optBoolean("play"));
                        tick.run();
                    }
                    if(!r.optBoolean("control"))return;
                    String cmd=r.optString("command");
                    long n=r.optLong("number");
                    if(!cmd.isEmpty()&&n>=lastNumber){
                        if(n>lastNumber)switch(cmd){
                            case "pause":player.pause();break;
                            case "play":player.play();break;
                            case "seek":
                                long requested = r.optLong("seek_ms", -1);
                                if (!player.isCurrentMediaItemSeekable() || requested < 0 ||
                                        (player.getDuration() > 0 && requested >= player.getDuration())) {
                                    FlowConnection.MAIN.postDelayed(this, 1600);
                                    return;
                                }
                                player.seekTo(requested);
                                break;
                            case "stop":player.pause();player.stop();break;
                        }
                        lastNumber=n;
                        FlowScreens.send(server,"ack",q->q.put("id",id).put("session",session).put("number",n),x->{});
                        if("disconnect".equals(cmd)||"stop".equals(cmd))return;
                    }
                }
                FlowConnection.MAIN.postDelayed(this,committed?1600:800);
            });
        }
    };
    private long revision, sequence, renewAt;
    private final ArrayDeque<Event> pending=new ArrayDeque<>();
    private boolean sending;

    static FlowPlayback attach(Context context, Player player, Uri uri) {
        FlowConnection server=FlowConnection.forUri(uri);
        return server==null || FlowConnection.fileKey(uri)==null ? null : new FlowPlayback(context.getApplicationContext(),player,server,uri);
    }

    private FlowPlayback(Context context,Player player,FlowConnection server,Uri uri) {
        this.context=context;
        this.server=server;
        incoming=server.takeOffer(uri);
        this.player=player;
        player.addListener(this);
        final String token=uri.getPathSegments().get(2);
        FlowConnection.IO.execute(()->{
            try{
                JSONObject file=server.call("device/resolve",new JSONObject().put("token",token));
                if (server.features.health && file.optBoolean("associated")) {
                    healthQuery = "device/health?hash=" + Uri.encode(file.getString("hash"))
                            + "&index=" + file.getInt("index");
                }
                if (file.has("lease_id")) {
                    leaseId = file.getString("lease_id");
                    leaseInterval = Math.max(5000L, Math.min(300000L, file.getLong("lease_interval_ms")));
                    if (!closed) FlowConnection.MAIN.postDelayed(lease, leaseInterval);
                }
                if(!file.optBoolean("associated") || closed)return;
                index=file.getInt("index");hash=file.getString("hash");
                if(!file.optBoolean("tracking"))return;
                if(incoming!=null && (!hash.equals(incoming.optString("hash"))||index!=incoming.optInt("index")))throw new java.io.IOException();
                JSONObject data=server.call("sessions",new JSONObject()
                        .put("hash",file.getString("hash")).put("index",file.getInt("index")));
                JSONObject mark=data.getJSONObject("progress");
                session=data.getString("session_id");
                revision=mark.getLong("revision");
                renewAt=SystemClock.elapsedRealtime()+20*60*1000L;
                final long start=mark.optBoolean("watched")?0:mark.getLong("position_ms");
                FlowConnection.MAIN.post(()->{
                    if(closed||!server.active()){finish();return;}
                    if(incoming!=null){screen.run();return;}
                    ready=true;
                    resume=start;
                    tick.run();
                });
            }catch(Exception e){fail();}
        });
    }

    private void fail(){
        failed=true;
        FlowConnection.MAIN.post(()->{
            if(!closed) Toast.makeText(context,R.string.flow_progress_error,Toast.LENGTH_LONG).show();
        });
    }

    private final Runnable tick=new Runnable(){
        long last;
        @Override public void run(){
            if(closed||failed||!ready)return;
            if(player.getPlaybackState()==Player.STATE_READY){
                long at=player.getCurrentPosition();
                if(!started&&!userSeek&&resume>0 && Math.abs(at-resume)>4000) {
                    // Do not replace an existing bookmark with a decoder startup
                    // position when metadata arrives late or a seek cannot settle.
                    if (seekDeadline == 0) seekDeadline=SystemClock.elapsedRealtime()+12000;
                    if (!settling && at<4000 && player.isCurrentMediaItemSeekable()) {
                        settling=true;
                        player.seekTo(resume);
                    }
                    if (SystemClock.elapsedRealtime()>=seekDeadline) {
                        fail();
                        return;
                    }
                    FlowConnection.MAIN.postDelayed(this,500);
                    return;
                }
                settling=false;
                resume=0;
                if(player.isPlaying()){
                    if(!started){emit("playing");last=SystemClock.elapsedRealtime();}
                    else if(last==0)last=SystemClock.elapsedRealtime();
                    else if(SystemClock.elapsedRealtime()-last>=15000){emit("checkpoint");last=SystemClock.elapsedRealtime();}
                }
            }
            FlowConnection.MAIN.postDelayed(this,500);
        }
    };

    @Override public void onPlayWhenReadyChanged(boolean playing,int reason){
        if(!closed && receiving() && playing)player.pause();
    }
    @Override public void onIsPlayingChanged(boolean playing){
        if(!ready||closed||failed||settling)return;
        if(playing&&resume==0)emit("playing");
        else if(!playing&&!player.getPlayWhenReady()&&player.getPlaybackState()==Player.STATE_READY)emit("pause");
    }
    @Override public void onPositionDiscontinuity(Player.PositionInfo from,Player.PositionInfo to,int reason){
        if(reason!=Player.DISCONTINUITY_REASON_SEEK||closed)return;
        if(!settling)userSeek=true;
        FlowConnection.MAIN.removeCallbacks(seek);
        FlowConnection.MAIN.postDelayed(seek,400);
    }
    private final Runnable seek=new Runnable(){
        @Override public void run(){
            if(closed||failed||!started)return;
            if(player.getPlaybackState()==Player.STATE_BUFFERING){FlowConnection.MAIN.postDelayed(this,400);return;}
            if(player.getPlaybackState()==Player.STATE_READY)emit("seeked");
        }
    };
    @Override public void onPlaybackStateChanged(int state){
        if (state == Player.STATE_ENDED && started) {
            // EOF can also signal a lost HTTP range. Unknown duration and
            // premature EOF must never advance the series or erase a checkpoint.
            if (FlowStreamPolicy.confirmedEnd(player.getCurrentPosition(), player.getDuration())) {
                emit("ended");
            }
            started = false;
        }
    }
    private static final class Event{
        final String kind;
        final long position,duration;
        Event(String k,long p,long d){kind=k;position=p;duration=d;}
    }
    private void emit(String event){
        if(closed||failed||!ready||settling||player.getPlayerError()!=null||!server.active())return;
        long p=player.getCurrentPosition(),d=player.getDuration();
        if(p<0||player.getPlaybackState()==Player.STATE_IDLE)return;
        if("playing".equals(event))started=true;
        if(!started)return;
        synchronized(pending){
            if("checkpoint".equals(event)&&!pending.isEmpty()&&"checkpoint".equals(pending.getLast().kind)) pending.removeLast();
            if(pending.size()>=24) {
                // A saturated connection must never drop the ownership event
                // or silently overwrite a later writer.
                fail();return;
            }
            pending.addLast(new Event(event,p,d>=p?d:0));
            if(!sending){sending=true; FlowConnection.IO.execute(this::drain);}
        }
    }
    private void drain(){
        try{
            while(!failed){
                Event e;
                synchronized(pending){
                    e=pending.pollFirst();
                    if(e==null){sending=false;return;}
                }
                if(SystemClock.elapsedRealtime()>=renewAt){
                    server.call("sessions/"+session+"/renew",new JSONObject());
                    renewAt=SystemClock.elapsedRealtime()+20*60*1000L;
                }
                JSONObject payload=new JSONObject().put("session_id",session).put("sequence",++sequence)
                        .put("expected_revision",revision).put("event",e.kind)
                        .put("position_ms",e.position).put("duration_ms",e.duration);
                for(int attempt=0;;attempt++){
                    try {
                        revision=server.call("progress",payload).getJSONObject("progress").getLong("revision");
                        break;
                    }catch(java.io.IOException error){
                        if(attempt>=2 || (error instanceof FlowConnection.Status &&
                            ((FlowConnection.Status)error).code<500))throw error;
                        Thread.sleep(500L<<attempt);
                    }
                }
            }
        }catch(Exception e){fail();}
    }
    private void finish(){
        FlowConnection.IO.execute(()->{
            if(session!=null && server.active()){
                try{server.call("sessions/"+session+"/close",new JSONObject());}catch(Exception ignored){}
            }
        });
    }
    @Override public void close(){
        if(closed)return;
        if(player.getPlaybackState()==Player.STATE_READY)emit("exit");
        closed=true;
        player.removeListener(this);
        FlowConnection.MAIN.removeCallbacks(lease);
        FlowConnection.MAIN.removeCallbacks(tick);
        FlowConnection.MAIN.removeCallbacks(seek);
        FlowConnection.MAIN.removeCallbacks(screen);
        if(receiving())FlowScreens.send(server,"cancel",q->q.put("id",incoming.getString("id")),r->{});
        if(session!=null)finish();
    }
}
