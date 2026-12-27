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
    private boolean ready, started, closed, userSeek, settling;
    private long resume, seekDeadline;
    private volatile boolean failed;
    private String session;
    private long revision, sequence, renewAt;
    private final ArrayDeque<Event> pending=new ArrayDeque<>();
    private boolean sending;

    static FlowPlayback attach(Context context, Player player, Uri uri) {
        FlowConnection server=FlowConnection.forUri(uri);
        return server==null ? null : new FlowPlayback(context.getApplicationContext(),player,server,uri);
    }

    private FlowPlayback(Context context,Player player,FlowConnection server,Uri uri) {
        this.context=context;
        this.server=server;
        this.player=player;
        player.addListener(this);
        final String token=uri.getPathSegments().get(2);
        FlowConnection.IO.execute(()->{
            try{
                JSONObject file=server.call("device/resolve",new JSONObject().put("token",token));
                if(!file.optBoolean("tracking"))return;
                JSONObject data=server.call("sessions",new JSONObject()
                        .put("hash",file.getString("hash")).put("index",file.getInt("index")));
                JSONObject mark=data.getJSONObject("progress");
                session=data.getString("session_id");
                revision=mark.getLong("revision");
                renewAt=SystemClock.elapsedRealtime()+20*60*1000L;
                final long start=mark.optBoolean("watched")?0:mark.getLong("position_ms");
                FlowConnection.MAIN.post(()->{
                    if(closed||!server.active()){finish();return;}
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
        if(state==Player.STATE_ENDED && started){emit("ended"); started=false;}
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
        FlowConnection.MAIN.removeCallbacks(tick);
        FlowConnection.MAIN.removeCallbacks(seek);
        if(ready)finish();
    }
}
