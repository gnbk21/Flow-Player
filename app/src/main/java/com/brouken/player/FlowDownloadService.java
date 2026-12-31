package com.brouken.player;

import android.app.*;
import android.content.*;
import android.net.*;
import android.os.*;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import java.io.*;
import org.json.JSONObject;

/** One user-initiated task at a time. Never restart peer work on boot or after process death. */
public final class FlowDownloadService extends Service {
    private static final String CHANNEL="flow_downloads";
    private static final int NOTICE=1712;
    private static volatile FlowDownloadService active;
    private volatile boolean paused;
    private volatile long last, saved, total;
    static long[] progress() {
        FlowDownloadService task = active;
        return task == null ? null : new long[]{task.saved, task.total};
    }
    private String name;
    private FlowConnection owner;
    private static final String PAUSE="pause";
    private static volatile String pending;
    private static volatile FlowConnection requestedBy;
    static boolean running(){ return active!=null || pending!=null; }
    static void pause(){
        FlowDownloadService task=active;
        if(task!=null)task.paused=true;
        pending=null;
    }
    static boolean wifi(Context c) {
        ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
        if(cm==null || cm.isActiveNetworkMetered()) return false;
        NetworkCapabilities caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
        return caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }
    static boolean fits(File dir,FlowOffline job,int budget) {
        if(budget<=0)return true;
        long available=((long)budget)<<30;
        File[] entries=dir.listFiles();
        if(entries==null && dir.exists())return false;
        if(entries!=null)for(File f:entries)if(!f.equals(job.partial) && !f.equals(job.media))available-=f.length();
        return job.length<=available;
    }
    static boolean start(Context c,FlowConnection owner,FlowOffline job){
        if(running() || FlowOffline.BUSY.get() || owner==null || !owner.active())return false;
        pending=job.journal.getName();
        requestedBy=owner;
        try {
            ContextCompat.startForegroundService(c,new Intent(c,FlowDownloadService.class)
                .putExtra("hash",job.hash).putExtra("index",job.index).putExtra("length",job.length)
                .putExtra("title",job.name).putExtra("caption",job.includeCaption));
            return true;
        }catch(RuntimeException e){pending=null;requestedBy=null;return false;}
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent i,int flags,int startId){
        if(i==null || PAUSE.equals(i.getAction())){
            pause();
            if(active==null)stopSelf(startId);
            return START_NOT_STICKY;
        }
        if(active!=null)return START_NOT_STICKY;
        owner=requestedBy;
        requestedBy=null;
        name=i.getStringExtra("title");
        if(Build.VERSION.SDK_INT>=26)getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL,getString(R.string.flow_offline_notifications),NotificationManager.IMPORTANCE_LOW));
        try{startForeground(NOTICE,notice(0,0,true,R.string.flow_offline_running));}
        catch(RuntimeException e){pending=null;stopSelf();return START_NOT_STICKY;}
        if(pending==null || owner==null || !FlowOffline.BUSY.compareAndSet(false,true)){
            pending=null;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY;
        }
        active=this;
        String task=pending;
        pending=null;
        new Thread(()->runTask(i,task),"Flow download").start();
        return START_NOT_STICKY;
    }
    private Notification notice(long saved,long size,boolean working,int message) {
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,FlowLibraryActivity.class)
            .putExtra("offline",true),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b=new NotificationCompat.Builder(this,CHANNEL)
            .setSmallIcon(R.drawable.ic_flow_save).setContentTitle(getString(message))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setOnlyAlertOnce(true)
            .setContentText(name).setContentIntent(open).setAutoCancel(!working).setOngoing(working);
        if(working)b.setProgress(1000,size>0?(int)(1000L*saved/size):0,size<=0)
            .addAction(R.drawable.ic_pause_24dp,getString(R.string.flow_pause_job),
                PendingIntent.getService(this,1,new Intent(this,FlowDownloadService.class).setAction(PAUSE),
                PendingIntent.FLAG_IMMUTABLE));
        return b.build();
    }
    private void notifyProgress(Notification n){
        try{getSystemService(NotificationManager.class).notify(NOTICE,n);}catch(SecurityException ignored){}
    }
    private void runTask(Intent intent,String filename){
        boolean success=false;
        try{
            File root=new File(getNoBackupFilesDir(),"flow-offline");
            if(!root.isDirectory() && !root.mkdirs())throw new IOException();
            FlowOffline fresh=new FlowOffline(root,intent.getStringExtra("hash"),intent.getIntExtra("index",0),
                    name,intent.getLongExtra("length",0));
            if(!fresh.journal.getName().equals(filename))throw new IOException();
            FlowOffline job=fresh.journal.exists()?FlowOffline.read(fresh.journal):fresh;
            if(job.finished() || job.length!=fresh.length || !job.name.equals(name))throw new IOException();
            job.includeCaption=intent.getBooleanExtra("caption",false);
            FlowOffline.Watch watch=new FlowOffline.Watch(){
                public void check()throws IOException {
                    if(paused || !owner.active() || !wifi(FlowDownloadService.this))throw new IOException();
                }
                public void progress(long bytes){
                    saved = bytes;
                    total = job.length;
                    long now=SystemClock.elapsedRealtime();
                    if(!paused && now-last>750){last=now;notifyProgress(notice(bytes,job.length,true,R.string.flow_offline_running));}
                }
            };
            watch.check();
            JSONObject meta=owner.call(FlowOffline.query(job.hash,job.index),null);
            if(job.length!=meta.getLong("length") || job.index!=meta.getInt("index") ||
                    !job.hash.equals(meta.getString("hash")) || !name.equals(meta.getString("path"))
                    || meta.getInt("chunk")!=FlowOffline.CHUNK)throw new IOException();
            watch.check();
            job.checkpoint();
            job.transfer(owner,watch);
            if (FlowCopySync.enabled(this)) FlowCopySync.enroll(job,owner);
            success=job.finished();
        }catch(Exception ignored){}finally{
            boolean complete=success;
            FlowConnection.MAIN.post(()->{
                FlowOffline.BUSY.set(false);
                if(active!=this)return;
                active=null;
                stopForeground(STOP_FOREGROUND_REMOVE);
                notifyProgress(notice(0,0,false,complete?R.string.flow_offline_done:
                    paused?R.string.flow_offline_paused:R.string.flow_offline_error));
                stopSelf();
            });
        }
    }
    @Override public void onTimeout(int id,int type){paused=true;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    @Override public void onDestroy(){paused=true;if(active==this)active=null;super.onDestroy();}
}
