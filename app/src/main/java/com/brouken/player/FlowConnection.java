package com.brouken.player;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Deliberately session-only. No reusable dashboard passwords or cookies in preferences. */
final class FlowConnection {
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static volatile FlowConnection current;
    private static int generation;
    final String base;
    private final String instance, token, id;
    private final long until = SystemClock.elapsedRealtime() + 8*60*60*1000L;

    private FlowConnection(String base, JSONObject response) throws Exception {
        this.base = base;
        instance = response.getString("instance");
        token = response.getString("token");
        id = response.getString("id");
        if (!id.matches("[A-Z2-7]{8,64}") || !token.matches("[A-Z2-7]{32,128}")) throw new IOException();
    }

    static class Status extends IOException {
        final int code;
        Status(int code) { this.code=code; }
    }

    private static JSONObject request(String base, String path, JSONObject body, FlowConnection auth) throws Exception {
        HttpURLConnection http = (HttpURLConnection)new URL(base+"/flow/v1/"+path).openConnection();
        http.setConnectTimeout(4000);
        http.setReadTimeout(6000);
        http.setUseCaches(false);
        http.setInstanceFollowRedirects(false);
        http.setRequestMethod(body == null ? "GET" : "progress".equals(path) ? "PUT" : "POST");
        http.setRequestProperty("Accept","application/json");
        if (auth != null) {
            http.setRequestProperty("Authorization","Bearer "+auth.token);
            http.setRequestProperty("X-Flow-Device",auth.id);
        }
        try {
            if (body!=null) {
                byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);
                http.setDoOutput(true);
                http.setFixedLengthStreamingMode(bytes.length);
                http.setRequestProperty("Content-Type","application/json");
                try(OutputStream out=http.getOutputStream()){out.write(bytes);}
            }
            int status=http.getResponseCode();
            if (status<200 || status>=300) throw new Status(status);
            if (status==204) return new JSONObject();
            try(InputStream in=http.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] bytes=new byte[4096];
                for(int n;(n=in.read(bytes))!=-1;){
                    if(out.size()+n>1024*1024) throw new IOException();
                    out.write(bytes,0,n);
                }
                return new JSONObject(out.toString("UTF-8"));
            }
        } finally { http.disconnect(); }
    }

    boolean active(){return current==this && SystemClock.elapsedRealtime()<until;}
    JSONObject call(String path, JSONObject body) throws Exception {
        if (!active()) throw new Status(401);
        try {
            if (!instance.equals(request(base,"identity",null,null).getString("instance"))) throw new Status(401);
            if (!active()) throw new Status(401);
            return request(base,path,body,this);
        } catch(Status e) {
            if(e.code==401 && current==this) current=null;
            throw e;
        }
    }

    static FlowConnection forUri(Uri uri) {
        FlowConnection c=current;
        if (c==null || !c.active() || uri==null || !c.base.equals(uri.getScheme()+"://"+uri.getEncodedAuthority())) return null;
        List<String> p=uri.getPathSegments();
        if (p.size()<3 || !p.get(0).equals("flow") || !p.get(1).equals("play") ||
                !p.get(2).matches("[A-Za-z0-9_.-]{16,1800}")) return null;
        return c;
    }

    private interface Work { Runnable execute() throws Exception; }
    private static void run(Activity a, Work task) {
        final int g=++generation;
        IO.execute(()->{
            Runnable result;
            try { result=task.execute(); }
            catch(Exception e) {
                int code=e instanceof Status ? ((Status)e).code : 0;
                result=()->Toast.makeText(a,a.getString(R.string.flow_problem)+(code==0?"":" ("+code+")"),Toast.LENGTH_LONG).show();
            }
            Runnable action=result;
            MAIN.post(()->{if(g==generation&&!a.isFinishing()&&!a.isDestroyed()) action.run();});
        });
    }

    static void show(Activity a){
        FlowConnection c=current;
        if(c!=null && c.active()){c.home(a);return;}
        current=null;
        LinearLayout fields=new LinearLayout(a);
        fields.setOrientation(LinearLayout.VERTICAL);
        EditText address=new EditText(a), code=new EditText(a);
        address.setHint("http://192.168.1.10:8091");
        address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        code.setHint(R.string.flow_code);
        code.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        fields.addView(address);fields.addView(code);
        new AlertDialog.Builder(a).setTitle(R.string.flow_connect).setMessage(R.string.flow_warning)
            .setView(fields).setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.flow_connect,(d,w)->{
                String target=address.getText().toString(), pin=code.getText().toString().trim();
                run(a,()->{
                    String base=FlowEndpoint.root(target);
                    if(!pin.matches("[A-Za-z2-7]{8}")) throw new IOException();
                    JSONObject reply=request(base,"claim",new JSONObject().put("code",pin).put("name",android.os.Build.MODEL),null);
                    FlowConnection next=new FlowConnection(base,reply);
                    return ()->next.confirm(a);
                });
            }).show();
    }
    private void confirm(Activity a) {
        new AlertDialog.Builder(a).setTitle(base).setMessage(a.getString(R.string.flow_approve,id.substring(0,8)))
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.flow_connect,(d,w)->{
                current=this;
                run(a,()->{
                    try {
                        if(!FlowCapabilities.read(call("capabilities",null)).continuity)throw new IOException();
                        return ()->home(a);
                    } catch(Exception e) {
                        if(current==this)current=null;
                        if(e instanceof Status && ((Status)e).code==403)return ()->confirm(a);
                        throw e;
                    }
                });
            }).show();
    }
    private void home(Activity a) {
        String[] routes={"continue","library","queue","history"};
        new AlertDialog.Builder(a).setTitle(base+" · "+id.substring(0,8))
            .setItems(R.array.flow_sections,(d,i)->page(a,routes[i],"","",0))
            .setNegativeButton(R.string.flow_disconnect,(d,w)->{generation++;current=null;})
            .setPositiveButton(android.R.string.cancel,null).show();
    }

    private void page(Activity a,String route,String hash,String query,int offset){
        run(a,()->{
            String url=route+"?limit=30&offset="+offset+"&hash="+Uri.encode(hash)+"&q="+Uri.encode(query);
            JSONObject result=call(url,null);
            JSONArray rows=result.getJSONArray("items");
            int total=result.getInt("total");
            String[] labels=new String[rows.length()];
            for(int i=0;i<rows.length();i++){
                JSONObject item=rows.getJSONObject(i);
                labels[i]=item.optString("path",item.optString("title",""));
                if(labels[i].isEmpty()) labels[i]="#"+item.optInt("index");
                long seconds=item.optLong("position_ms")/1000;
                if(seconds>0)labels[i]+=" · "+seconds/60+":"+(seconds%60<10?"0":"")+seconds%60;
            }
            return ()->{
                AlertDialog.Builder b=new AlertDialog.Builder(a).setTitle(a.getString(R.string.flow_items,total))
                  .setItems(labels,(d,i)->{
                    JSONObject item=rows.optJSONObject(i);
                    if(!item.has("index"))page(a,"library",item.optString("hash"),"",0);
                    else play(a,item.optString("hash",hash),item.optInt("index"),labels[i]);
                  })
                  .setNegativeButton(android.R.string.cancel,(d,w)->home(a));
                if(offset+rows.length()<total)b.setPositiveButton(R.string.flow_more,(d,w)->page(a,route,hash,query,offset+30));
                if(offset>0)b.setNeutralButton(R.string.flow_previous,(d,w)->page(a,route,hash,query,offset-30));
                else if(route.equals("library"))b.setNeutralButton(android.R.string.search_go,(d,w)->{
                    EditText q=new EditText(a);q.setText(query);
                    new AlertDialog.Builder(a).setView(q).setPositiveButton(android.R.string.search_go,
                        (dd,ww)->page(a,route,hash,q.getText().toString(),0)).show();
                });
                b.show();
            };
        });
    }

    private void play(Activity a,String hash,int index,String title) {
        run(a,()->{
            if(!hash.matches("[0-9a-f]{40}|[0-9a-f]{64}")||index<1) throw new IOException();
            JSONObject data=call("device/play",new JSONObject().put("hash",hash).put("index",index)
                    .put("kind","player").put("renewable",true));
            Uri uri=Uri.parse(base+data.getString("path"));
            if(forUri(uri)!=this) throw new IOException();
            Intent intent=new Intent(a,PlayerActivity.class).setAction(Intent.ACTION_VIEW)
                .setDataAndType(uri,"video/*").putExtra(PlayerActivity.API_TITLE,title);
            String sub=data.optString("subtitle_path","");
            if(sub.startsWith("/flow/play/"+uri.getPathSegments().get(2)+"/")&&!sub.contains("..")) {
                intent.putExtra("subs",new Uri[]{Uri.parse(base+sub)});
            }
            // Supply the stored time before preparation. The listener also
            // checks the current revision before sending its first position.
            try {
                JSONObject mark=call("progress?hash="+hash+"&index="+index,null);
                long ms=mark.optLong("position_ms");
                if(!mark.optBoolean("watched") && ms>0 && ms<=Integer.MAX_VALUE) {
                    intent.putExtra(PlayerActivity.API_POSITION,(int)ms);
                }
            } catch (IOException ignored) {
                // Tracking is optional. A valid media grant is enough to watch.
            }
            return ()->{if(active()) a.startActivity(intent);};
        });
    }
}
