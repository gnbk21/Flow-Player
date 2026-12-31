package com.brouken.player;

import android.app.Activity;
import android.view.View;
import android.widget.*;
import android.text.format.DateUtils;
import androidx.media3.common.Player;
import org.json.JSONObject;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/** One marker on the original media clock. Re-evaluate it on both forward and backward seeks. */
final class FlowTiming implements Runnable {
    static int effective(long position,long start,int offset,int base){
        return position>=Math.max(0,start)?base+Math.max(-12000,Math.min(12000,offset)):base;
    }
    private final Player player;
    private final FlowPlayback session;
    private final AtomicInteger delay;
    private boolean closed,loaded,changed;
    private int base,delta,lastDelta,attempts;
    private long marker,lastMarker;
    private JSONObject profile;
    private Runnable render;
    FlowTiming(Player player,AtomicInteger delay,int base,FlowPlayback session){
        this.player=player;this.session=session;this.delay=delay;this.base=base;
        run();
    }
    void offline(long start, int value) {
        if (session != null || value == 0 || value < -12000 || value > 12000
                || start < 0 || start > 86400000L) return;
        marker = start;
        delta = value;
        apply();
        run();
    }
    void close(){closed=true;render=null;FlowConnection.MAIN.removeCallbacks(this);}
    void base(int value){base=value;apply();}
    private void apply(){
        if(closed)return;
        int value=effective(player.getCurrentPosition(),marker,delta,base);
        if(delay.getAndSet(value)!=value && player instanceof com.brouken.player.mpv.MpvPlayer)
            ((com.brouken.player.mpv.MpvPlayer)player).setSubtitleDelayMs(value);
    }
    @Override public void run(){
        if(closed)return;
        if(!loaded&&session!=null&&session.timing()){
            loaded=true;
            FlowConnection.IO.execute(()->{
                try{
                    JSONObject state=session.offset(null);
                    FlowConnection.MAIN.post(()->{
                        if(closed)return;
                        profile=state;
                        if(!changed){marker=state.optLong("from_ms");delta=state.optInt("delay_ms");apply();
                            FlowConnection.MAIN.removeCallbacks(this);
                            run();}
                        if(render!=null)render.run();
                    });
                }catch(Exception ignored){}
            });
        }
        if(delta!=0)apply();
        if (delta != 0 && marker > 0) FlowConnection.MAIN.postDelayed(this, 150);
        else if (!loaded && session != null && attempts++ < 60) FlowConnection.MAIN.postDelayed(this, 500);
    }
    private void adjust(long start,int value){
        changed=true;
        lastMarker=marker;lastDelta=delta;
        marker=Math.max(0,start);delta=Math.max(-12000,Math.min(12000,value));
        FlowConnection.MAIN.removeCallbacks(this);apply();run();
        if(render!=null)render.run();
    }
    private Button action(LinearLayout group,int text,Runnable click){
        Button b=FlowDesign.action(group.getContext(),Accent.color(group.getContext())|0xff000000,
            FlowDesign.dp(group.getContext(),22),false);
        b.setText(text);b.setOnClickListener(v->click.run());
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.setMargins(0,5,0,5);group.addView(b,p);
        return b;
    }
    void bind(Activity a,LinearLayout group){
        TextView label=new TextView(a);
        label.setAccessibilityLiveRegion(1);
        FlowDesign.type(label,18);
        group.addView(label);
        LinearLayout tools=new LinearLayout(a); tools.setOrientation(LinearLayout.VERTICAL);
        Button toggle=action(group,R.string.flow_timing,()->tools.setVisibility(tools.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));
        tools.setVisibility(View.GONE);
        group.addView(tools,-1,-2);
        action(tools,R.string.flow_from_here,()->adjust(player.getCurrentPosition(),delta));
        action(tools,R.string.flow_earlier,()->adjust(marker,delta-500));
        action(tools,R.string.flow_later,()->adjust(marker,delta+500));
        EditText input=new EditText(a);input.setSingleLine();input.setHint(R.string.flow_milliseconds);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        tools.addView(input,-1,-2);
        action(tools,android.R.string.ok,()->{
            try{
                int amount=Integer.parseInt(input.getText().toString());
                if(amount< -12000||amount>12000)throw new NumberFormatException();
                adjust(marker,amount);
            }catch(NumberFormatException e){input.setError(a.getString(R.string.flow_milliseconds));}
        });
        action(tools,R.string.flow_reset_timing,()->adjust(0,0));
        action(tools,R.string.flow_undo_timing,()->adjust(lastMarker,lastDelta));
        Button save=action(tools,R.string.flow_save_timing,()->{
            long at=marker;int value=delta;
            JSONObject snapshot=profile;
            if(snapshot==null||closed)return;
            FlowConnection.IO.execute(()->{
                try{
                    JSONObject result=session.offset(new JSONObject().put("key",snapshot.getString("key"))
                        .put("revision",snapshot.getLong("revision")).put("from_ms",at).put("delay_ms",value));
                    FlowConnection.MAIN.post(()->{
                        if(closed)return;
                        profile=result;
                        Toast.makeText(a,R.string.flow_saved_timing,Toast.LENGTH_SHORT).show();
                    });
                }catch(Exception error){
                    FlowConnection.MAIN.post(()->{if(!closed)Toast.makeText(a,
                        error instanceof FlowConnection.Status&&((FlowConnection.Status)error).code==409?
                            R.string.flow_conflict:R.string.flow_problem,Toast.LENGTH_LONG).show();});
                }
            });
        });
        render=()->{
            save.setVisibility(profile!=null&&session!=null&&session.canSaveTiming()?View.VISIBLE:View.GONE);
            label.setText(a.getString(R.string.flow_timing_value,delta/1000.0,DateUtils.formatElapsedTime(marker/1000)));
        };
        render.run();
    }
    void unbind(){render=null;}
}