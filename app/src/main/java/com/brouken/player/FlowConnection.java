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
    private static boolean reconnecting;
    static void restore(FlowLibraryActivity activity){
        if(reconnecting || connected()!=null || !FlowTrust.file(activity).getBaseFile().isFile())return;
        reconnecting=true;
        int ticket=++generation;
        IO.execute(()->{
            FlowConnection result=null;
            try{
                JSONObject saved=new JSONObject(new String(FlowTrust.file(activity).readFully(),StandardCharsets.UTF_8));
                String base=FlowEndpoint.root(saved.getString("base"));
                String id=saved.getString("id"), server=saved.getString("server");
                if(!base.startsWith("https://"))throw new IOException();
                JSONObject identity=request(base,"identity",null,null);
                if(!server.equals(identity.getString("server_id")))throw new IOException();
                JSONObject req=new JSONObject().put("id",id);
                JSONObject nonce=request(base,"reconnect",req,null);
                String challenge=nonce.getString("challenge");
                String prefix="Flow reconnect v1/"+server+"/"+identity.getString("instance")+"/"+id+"/";
                if(!challenge.startsWith(prefix)||!challenge.substring(prefix.length()).matches("[A-Z2-7]{16,64}"))throw new IOException();
                JSONObject reply=request(base,"reconnect",req.put("signature",FlowTrust.sign(challenge)),null);
                if(!id.equals(reply.getString("id"))||!server.equals(reply.getString("server_id"))
                    || !identity.getString("instance").equals(reply.getString("instance")))throw new IOException();
                FlowConnection next=new FlowConnection(base,reply);
                next.features=FlowCapabilities.read(request(base,"capabilities",null,next));
                if(!next.features.continuity||!next.features.trusted)throw new IOException();
                result=next;
            }catch(Exception ignored){}
            FlowConnection restored=result;
            MAIN.post(()->{
                reconnecting=false;
                if(ticket!=generation || current!=null&&current.active())return;
                if(restored!=null)current=restored;
                if(activity.isFinishing()||activity.isDestroyed())return;
                if(restored!=null){activity.refresh();activity.syncCopies(false);}
                else Toast.makeText(activity,R.string.flow_reconnect_failed,Toast.LENGTH_LONG).show();
            });
        });
    }
    private static int generation;
    volatile FlowCapabilities features = FlowCapabilities.read(null);
    final String base;
    private final String instance, token, id;
    private final java.util.LinkedHashMap<String,String> files = new java.util.LinkedHashMap<>();
    private synchronized void remember(Uri uri, String hash, int index) {
        files.put(uri.getPathSegments().get(2), "flow:" + hash + ":" + index);
        while (files.size() > 32) files.remove(files.keySet().iterator().next());
    }
    static String fileKey(Uri uri) {
        FlowConnection owner = forUri(uri);
        if (owner == null) return null;
        synchronized (owner) { return owner.files.get(uri.getPathSegments().get(2)); }
    }
    String label() {
        long minutes = Math.max(0, (until - SystemClock.elapsedRealtime()) / 60_000);
        return base + " · " + id.substring(0, 8) + " · ≤" + minutes + " min";
    }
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

    android.graphics.Bitmap poster(String hash)throws Exception{
        if(!features.art || !active() || !hash.matches("[a-f0-9]{40}|[a-f0-9]{64}"))return null;
        if(!instance.equals(request(base,"identity",null,null).getString("instance"))||!active())return null;
        HttpURLConnection h=(HttpURLConnection)new URL(base+"/flow/v1/device/art?hash="+hash).openConnection();
        h.setConnectTimeout(3500);
        h.setReadTimeout(5600);
        h.setInstanceFollowRedirects(false);
        h.setUseCaches(false);
        h.setRequestProperty("Authorization","Bearer "+token);
        h.setRequestProperty("X-Flow-Device",id);
        try{
            if(h.getResponseCode()!=200)return null;
            try(InputStream in=h.getInputStream();ByteArrayOutputStream b=new ByteArrayOutputStream()){
                byte[] buf=new byte[4096];
                for(int n;(n=in.read(buf))!=-1;){
                    if(b.size()+n>196608)return null;
                    b.write(buf,0,n);
                }
                byte[] raw=b.toByteArray();
                android.graphics.BitmapFactory.Options opts=new android.graphics.BitmapFactory.Options();
                opts.inJustDecodeBounds=true;
                android.graphics.BitmapFactory.decodeByteArray(raw,0,raw.length,opts);
                if(opts.outWidth<1||opts.outWidth>192||opts.outHeight<1||opts.outHeight>288)return null;
                return android.graphics.BitmapFactory.decodeByteArray(raw,0,raw.length);
            }
        }finally{h.disconnect();}
    }

    HttpURLConnection offlineChunk(String hash, int index, long size, long offset) throws Exception {
        if (!active() || !features.offline || !FlowOffline.valid(hash, index, size)
                || offset < -1 || offset >= size || (offset >= 0 && offset % FlowOffline.CHUNK != 0)) throw new IOException();
        if (!instance.equals(request(base, "identity", null, null).getString("instance")) || !active())
            throw new Status(401);
        String query = FlowOffline.query(hash, index) + (offset == -1
                ? "&caption=1" : "&length=" + size + "&offset=" + offset);
        HttpURLConnection http = (HttpURLConnection)new URL(base + "/flow/v1/" + query).openConnection();
        http.setConnectTimeout(5000);
        http.setReadTimeout(65000);
        http.setUseCaches(false);
        http.setInstanceFollowRedirects(false);
        http.setRequestProperty("Accept-Encoding", "identity");
        http.setRequestProperty("Authorization", "Bearer " + token);
        http.setRequestProperty("X-Flow-Device", id);
        return http;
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

    static void show(Activity a){ show(a, ""); }
    static void show(Activity a, String endpoint){
        FlowConnection c=current;
        if(c!=null && c.active()){c.home(a);return;}
        current=null;
        LinearLayout fields=new LinearLayout(a);
        fields.setOrientation(LinearLayout.VERTICAL);
        EditText address=new EditText(a), code=new EditText(a);
        address.setHint("http://192.168.1.10:8091");
        address.setText(endpoint.isEmpty() ? a.getSharedPreferences("flow_hub", Activity.MODE_PRIVATE)
                .getString("last_address", "") : endpoint);
        address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        code.setHint(R.string.flow_code);
        code.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        fields.addView(address);fields.addView(code);
        android.widget.CompoundButton trust = new com.google.android.material.materialswitch.MaterialSwitch(a);
        trust.setPaddingRelative(FlowDesign.dp(a,24), FlowDesign.dp(a,12), FlowDesign.dp(a,24), FlowDesign.dp(a,12));
        trust.setText(R.string.flow_trust);
        fields.addView(trust);
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(a).setTitle(R.string.flow_connect).setMessage(R.string.flow_warning)
            .setView(fields).setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.flow_connect,(d,w)->{
                String target=address.getText().toString(), pin=code.getText().toString().trim();
                boolean remember=trust.isChecked();
                run(a,()->{
                    String base=FlowEndpoint.root(target);
                    if(!pin.matches("[A-Za-z2-7]{8}")) throw new IOException();
                    JSONObject claim=new JSONObject().put("code",pin).put("name",android.os.Build.MODEL);
                    if(remember) {
                        if(!base.startsWith("https://"))throw new IOException();
                        if(request(base,"identity",null,null).has("server_id"))claim.put("public",FlowTrust.publicKey());
                    }
                    JSONObject reply=request(base,"claim",claim,null);
                    FlowConnection next=new FlowConnection(base,reply);
                    return ()->next.confirm(a);
                });
            }).show();
    }
    private void confirm(Activity a) {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(a).setTitle(base).setMessage(a.getString(R.string.flow_approve,id.substring(0,8)))
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.flow_connect,(d,w)->{
                current=this;
                run(a,()->{
                    try {
                        features = FlowCapabilities.read(call("capabilities",null));
                        if(!features.continuity)throw new IOException();
                        if(features.trusted && current==this){
                            JSONObject identity=request(base,"identity",null,null);
                            if(!instance.equals(identity.getString("instance")))throw new IOException();
                            FlowTrust.save(a,base,identity.getString("server_id"),id);
                        } else FlowTrust.file(a).delete();
                        return () -> {
                            a.getSharedPreferences("flow_hub", Activity.MODE_PRIVATE).edit()
                                    .putString("last_address", base).apply();
                            home(a);
                        };
                    } catch(Exception e) {
                        if(current==this)current=null;
                        if(e instanceof Status && ((Status)e).code==403)return ()->confirm(a);
                        throw e;
                    }
                });
            }).show();
    }
    static FlowConnection connected() {
        FlowConnection c = current;
        return c != null && c.active() ? c : null;
    }

    static void disconnect() {
        generation++;
        current = null;
    }

    private void home(Activity activity) {
        if (activity instanceof FlowLibraryActivity) {
            ((FlowLibraryActivity) activity).refresh();
            ((FlowLibraryActivity) activity).syncCopies(false);
        }
        else FlowLibraryActivity.open(activity);
    }

    private final java.util.Map<String,JSONObject> invitations=new java.util.HashMap<>();
    synchronized JSONObject takeOffer(Uri uri){return invitations.remove(uri.getPathSegments().get(2));}
    void play(Activity a,String hash,int index,String title) {
        play(a,hash,index,title,null);
    }
    void play(Activity a,String hash,int index,String title,JSONObject offer) {
        run(a,()->{
            if(!hash.matches("[0-9a-f]{40}|[0-9a-f]{64}")||index<1) throw new IOException();
            JSONObject data=call("device/play",new JSONObject().put("hash",hash).put("index",index)
                    .put("kind","player").put("renewable",true));
            Uri uri=Uri.parse(base+data.getString("path"));
            if(forUri(uri)!=this) throw new IOException();
            remember(uri,hash,index);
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
            return ()->{
                if(!active() || a.isFinishing() || a.isDestroyed())return;
                if(offer!=null){
                    intent.putExtra(PlayerActivity.API_POSITION,offer.optInt("position_ms",0));
                    synchronized(this){
                        invitations.clear();
                        invitations.put(uri.getPathSegments().get(2),offer);
                    }
                }
                a.startActivity(intent);
            };
        });
    }
}
