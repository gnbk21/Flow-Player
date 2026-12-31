package com.brouken.player;

import android.app.Activity;
import android.os.SystemClock;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.media3.common.Player;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import org.json.*;
import android.text.format.DateUtils;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

final class FlowScreens {
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    interface Body{void set(JSONObject data)throws Exception;}
    interface Reply{void done(JSONObject data);}
    static void send(FlowConnection server,String action,Body body,Reply done){
        IO.execute(()->{
            JSONObject result=null;
            try{
                JSONObject data=new JSONObject().put("action",action);
                body.set(data);
                result=server.call("device/receiver",data);
            }catch(Exception ignored){}
            JSONObject response=result;
            FlowConnection.MAIN.post(()->done.done(response));
        });
    }
    private static void fail(Activity a){
        if(!a.isFinishing()&&!a.isDestroyed()) Toast.makeText(a,R.string.flow_transfer_error,Toast.LENGTH_LONG).show();
    }
    static void listen(Activity a,FlowConnection server){
        android.widget.CompoundButton controls = new com.google.android.material.materialswitch.MaterialSwitch(a);
        controls.setPaddingRelative(FlowDesign.dp(a,24), FlowDesign.dp(a,12), FlowDesign.dp(a,24), FlowDesign.dp(a,12));
        controls.setText(R.string.flow_offer_control);
        controls.setEnabled(server.features.control);
        AlertDialog dialog=new MaterialAlertDialogBuilder(a).setTitle(R.string.flow_listen)
            .setMessage(R.string.flow_listening).setView(controls).setNegativeButton(android.R.string.cancel,null).show();
        Runnable poll=new Runnable(){
            @Override public void run(){
                if(!dialog.isShowing()||a.isFinishing()||a.isDestroyed())return;
                if(!a.hasWindowFocus()){FlowConnection.MAIN.postDelayed(this,1200);return;}
                boolean allow=controls.isChecked();
                send(server,"listen",q->q.put("control",allow),data->{
                    if(!dialog.isShowing()||a.isFinishing()||a.isDestroyed())return;
                    if(data==null){dialog.dismiss();fail(a);return;}
                    if(!data.has("id")){FlowConnection.MAIN.postDelayed(this,1600);return;}
                    dialog.setOnDismissListener(null);
                    dialog.dismiss();
                    String id=data.optString("id");
                    String prompt=a.getString(R.string.flow_incoming,data.optString("sender_name"),
                        DateUtils.formatElapsedTime(data.optLong("position_ms")/1000));
                    if(data.optBoolean("control"))prompt+="\n"+a.getString(R.string.flow_offer_control);
                    Runnable reject=()->send(server,"cancel",q->q.put("id",id),r->{});
                    if(!allow&&data.optBoolean("control")){reject.run();return;}
                    new MaterialAlertDialogBuilder(a).setTitle(R.string.flow_listen).setMessage(prompt)
                        .setNegativeButton(android.R.string.cancel,(d,w)->reject.run()).setOnCancelListener(d->reject.run())
                        .setPositiveButton(R.string.flow_watch,(d,w)->server.play(a,data.optString("hash"),
                            data.optInt("index"),a.getString(R.string.home_title),data)).show();
                });
            }
        };
        dialog.setOnDismissListener(d->{FlowConnection.MAIN.removeCallbacks(poll);send(server,"leave",q->{},r->{});});
        poll.run();
    }

    static void choose(Activity a,FlowPlayback source,FlowConnection server){
        send(server,"list",q->{},data->{
            if(a.isDestroyed()||a.isFinishing())return;
            if(data==null){fail(a);return;}
            JSONArray list=data.optJSONArray("items");
            if(list==null||list.length()==0){Toast.makeText(a,R.string.flow_no_screen,Toast.LENGTH_LONG).show();return;}
            String[] names=new String[list.length()];
            for(int i=0;i<names.length;i++){
                JSONObject item=list.optJSONObject(i);
                names[i]=item.optString("name")+" · "+item.optString("id").substring(0,8);
            }
            new MaterialAlertDialogBuilder(a).setTitle(R.string.flow_send_to).setItems(names,(d,i)->
                source.offer(a,list.optJSONObject(i).optString("id"))).show();
        });
    }
    static void outgoing(Activity a,FlowConnection server,FlowPlayback source,Player player,
                         JSONObject offer,boolean playing,long at){
        if(offer==null||!source.available()){if(playing&&source.available())player.play();fail(a);return;}
        String id=offer.optString("id");
        AlertDialog wait=new MaterialAlertDialogBuilder(a).setTitle(R.string.flow_send_to)
            .setMessage(R.string.flow_preparing_screen).setNegativeButton(android.R.string.cancel,null).show();
        long until=SystemClock.elapsedRealtime()+61000;
        class Poll implements Runnable{
            boolean committing;
            void finish(boolean success,boolean uncertain){
                wait.setOnDismissListener(null);
                wait.dismiss();
                if(!success&&!uncertain)send(server,"cancel",q->q.put("id",id),r->{});
                if(!source.available()||a.isDestroyed()||a.isFinishing())return;
                if(success){
                    source.close();
                    player.pause();
                    Toast.makeText(a,R.string.flow_sent,Toast.LENGTH_LONG).show();
                    if(offer.optBoolean("control"))remote(a,server,id,at);
                }else if(uncertain)Toast.makeText(a,R.string.flow_receiver_timeout,Toast.LENGTH_LONG).show();
                else if(playing&&Math.abs(player.getCurrentPosition()-at)<1500)player.play();
            }
            public void run(){
                if(!wait.isShowing())return;
                if(SystemClock.elapsedRealtime()>until||!source.available()){finish(false,committing);return;}
                if(!committing&&(player.getPlayWhenReady()||Math.abs(player.getCurrentPosition()-at)>1500)){
                    finish(false,false);return;
                }
                send(server,"status",q->q.put("id",id),data->{
                    if(!wait.isShowing())return;
                    String state=data==null?"":data.optString("state");
                    if("committed".equals(state)){finish(true,false);return;}
                    if("cancelled".equals(state)){finish(false,false);fail(a);return;}
                    if("ready".equals(state)&&source.available()&&!player.getPlayWhenReady()
                            && Math.abs(player.getCurrentPosition()-at)<1500){
                        committing=true;
                        wait.setCancelable(false);
                        wait.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
                        send(server,"commit",q->q.put("id",id),r->{
                            if(r!=null && "committed".equals(r.optString("state")))finish(true,false);
                            else FlowConnection.MAIN.postDelayed(this,900);
                        });
                    }else FlowConnection.MAIN.postDelayed(this,900);
                });
            }
        }
        Poll poll=new Poll();
        wait.setOnDismissListener(d->poll.finish(false,poll.committing));
        poll.run();
    }
    static long seekMillis(String raw) {
        String[] parts = raw.trim().split(":", -1);
        if (parts.length != 2 && parts.length != 3) return -1;
        long total = 0;
        for (int i=0; i<parts.length; i++) {
            if (!parts[i].matches(i == 0 ? "[0-9]{1,3}" : "[0-5][0-9]")) return -1;
            total = total * 60 + Integer.parseInt(parts[i]);
        }
        return total > 604800 ? -1 : total * 1000;
    }

    private static void remote(Activity a,FlowConnection server,String id,long at){
        String[] actions={"play","pause","seek","stop","disconnect"};
        int[] text={R.string.flow_remote_play,R.string.flow_pause_job,R.string.flow_remote_seek,R.string.flow_remote_stop,R.string.flow_remote_disconnect};
        LinearLayout body=new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        int gap=FlowDesign.dp(a,16);
        body.setPadding(gap,0,gap,gap);
        ScrollView scroll=new ScrollView(a);
        scroll.addView(body);
        AlertDialog dialog=new MaterialAlertDialogBuilder(a).setTitle(R.string.flow_remote)
            .setView(scroll).setNegativeButton(android.R.string.cancel,null).show();
        TextView status=new TextView(a);
        status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(0,0,0,gap);
        body.addView(status,-1,-2);
        EditText clock=new EditText(a);
        clock.setSingleLine();
        clock.setInputType(android.text.InputType.TYPE_CLASS_DATETIME | android.text.InputType.TYPE_DATETIME_VARIATION_TIME);
        clock.setHint(R.string.flow_remote_clock);
        clock.setContentDescription(a.getString(R.string.flow_remote_clock));
        clock.setText(String.format(java.util.Locale.ROOT,"%d:%02d:%02d",
                at/3600000, (at/60000)%60, (at/1000)%60));
        class Controller {
            long sequence;
            boolean busy;
            void pending(boolean value) {
                busy = value;
                for (int i=1; i<body.getChildCount(); i++) body.getChildAt(i).setEnabled(!value);
            }
            void submit(String action) {
                if (busy || !dialog.isShowing()) return;
                long position = action.equals("seek") ? seekMillis(clock.getText().toString()) : 0;
                if (position < 0) { clock.setError(a.getString(R.string.flow_remote_clock)); return; }
                long expected = sequence + 1;
                long until = SystemClock.elapsedRealtime()+8500;
                pending(true);
                status.setText(R.string.flow_remote_wait);
                send(server,"command",q->q.put("id",id).put("number",expected)
                        .put("command",action).put("position",position),
                        reply->check(reply, action, expected, until));
            }
            void check(JSONObject reply, String action, long expected, long until) {
                if (!dialog.isShowing() || a.isFinishing() || a.isDestroyed()) return;
                if (reply != null) {
                    sequence = reply.optLong("number",sequence);
                    if (reply.optLong("ack") == expected) {
                        status.setText(R.string.flow_remote_ack);
                        pending(false);
                        if (action.equals("stop") || action.equals("disconnect")) dialog.dismiss();
                        return;
                    }
                    if (reply.optString("command").isEmpty()) {
                        status.setText(R.string.flow_remote_lost);
                        pending(false);
                        return;
                    }
                }
                if (SystemClock.elapsedRealtime() >= until || !server.active()) {
                    // An uncertain delivery cannot safely reuse this sequence for a different command.
                    status.setText(R.string.flow_remote_lost);
                    return;
                }
                status.postDelayed(()->{
                    if (dialog.isShowing()) send(server,"status",q->q.put("id",id),
                            next->check(next,action,expected,until));
                }, 550);
            }
        }
        Controller controller = new Controller();
        for(int i=0;i<actions.length;i++){
            String action=actions[i];
            if ("seek".equals(action)) body.addView(clock,-1,-2);
            Button button=FlowDesign.action(a,Accent.color(a)|0xff000000,FlowDesign.dp(a,24),false);
            button.setText(text[i]);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1,-2);
            layout.topMargin=FlowDesign.dp(a,6);
            body.addView(button,layout);
            button.setOnClickListener(v->controller.submit(action));
        }
    }
}
