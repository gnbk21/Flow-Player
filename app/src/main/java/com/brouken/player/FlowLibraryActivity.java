package com.brouken.player;

import android.app.Activity;
import com.google.android.material.navigation.NavigationBarView;
import com.google.android.material.button.MaterialButton;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Paired media only. Guest links and local files stay in the original player. */
public final class FlowLibraryActivity extends AppCompatActivity {
    private static final String[] ROUTES = {"continue", "library", "queue", "history"};
    private static final int LIMIT = 30;
    // Keep library paging off the session heartbeat and progress executor.
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService artwork = Executors.newFixedThreadPool(2);
    private final android.util.LruCache<String, android.graphics.Bitmap> posters =
            new android.util.LruCache<>(16);
    private volatile int generation;
    private int section, offset, parentOffset, scrollY, oldSkin = -1, oldMode;
    private String hash = "", query = "", parentQuery = "", title = "";
    private ScrollView scroll;
    private LinearLayout panel;
    private SharedPreferences prefs;
    private FlowConnection server;
    private int ink, accent, surface, radius, background;
    private boolean returned, offline;
    private String group="", filter="";
    private int catalogY;
    private LinearLayout filters;
    private boolean compact(){return prefs.getBoolean("compact", false);}
    private volatile boolean paused;
    private File root;
    private volatile int transferId;
    private boolean saving;

    static void open(Activity activity) {
        activity.startActivity(new Intent(activity, FlowLibraryActivity.class));
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Accent.apply(this);
        root = new File(getNoBackupFilesDir(), "flow-offline");
        offline = saved == null ? getIntent().getBooleanExtra("offline",false) : saved.getBoolean("offline");
        prefs = getSharedPreferences("flow_hub", MODE_PRIVATE);
        more=saved!=null && saved.getBoolean("more");
        if(more) settingsPage=saved.getInt("settings_page",0);
        if(saved!=null) {
            oldSkin=saved.getInt("oldSkin",-1);
            oldMode=saved.getInt("oldMode");
        }
        // Honor the existing Android appearance on upgrade. Import a previous
        // hub-only choice only if there is no explicit application preference.
        if (prefs.contains("mode")) {
            if (!defaults().contains(AppTheme.PREF_KEY)) setMode(prefs.getInt("mode",0));
            prefs.edit().remove("mode").apply();
        }
        if(saved==null && !offline) {
            int start=prefs.getInt("start",0);
            section=start==1||start==2?start:0;
            offline=start==3;
        }
        if(saved!=null){
            exportJournal=saved.getString("exportJournal");
            group=saved.getString("group","");
            filter=saved.getString("filter","");
            catalogY=saved.getInt("catalogY");
        }
        if (saved != null && FlowConnection.connected() != null) {
            section = saved.getInt("section");
            offset = saved.getInt("offset");
            parentOffset = saved.getInt("parentOffset");
            hash = saved.getString("hash", "");
            title = saved.getString("title", "");
            query = saved.getString("query", "");
            parentQuery = saved.getString("parentQuery", "");
            scrollY = saved.getInt("scroll");
        }
        String opened = getIntent().getStringExtra("imported_hash");
        if (saved == null && opened != null && opened.matches("[a-f0-9]{40}|[a-f0-9]{64}")) {
            section = 1;
            offline = false;
            hash = opened;
            title = getIntent().getStringExtra("imported_title");
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        refresh();
        if(!offline)FlowConnection.restore(this);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("exportJournal",exportJournal);
        out.putString("group",group);
        out.putString("filter",filter);
        out.putInt("catalogY",catalogY);
        out.putBoolean("offline", offline);
        out.putBoolean("more",more);
        out.putInt("settings_page",settingsPage);
        out.putInt("oldSkin",oldSkin);
        out.putInt("oldMode",oldMode);
        out.putInt("section", section);
        out.putInt("offset", offset);
        out.putInt("parentOffset", parentOffset);
        out.putString("hash", hash);
        out.putString("title", title);
        out.putString("query", query);
        out.putString("parentQuery", parentQuery);
        out.putInt("scroll", scroll.getScrollY());
    }

    @Override protected void onResume() {
        super.onResume();
        if (returned && (offline || section != 1 || server != FlowConnection.connected())) {
            scrollY = scroll.getScrollY();
            refresh();
        }
        returned = true;
        syncCopies(false);
    }

    @Override protected void onStop() {
        if (saving) paused = true;
        super.onStop();
    }

    @Override protected void onDestroy() {
        generation++;
        artwork.shutdownNow();
        posters.evictAll();
        worker.shutdownNow();
        super.onDestroy();
    }

    private void back() {
        if(saving){refresh();return;}
        if(more && settingsPage!=0){settingsPage=0;scrollY=0;refresh();return;}
        if(offline || more || section==3 || (launcher() && section!=0 && hash.isEmpty())){navigate(0);return;}
        if (hash.isEmpty()) { finish(); return; }
        hash = "";
        query = parentQuery;
        filter="";
        scrollY=catalogY;
        offset = parentOffset;
        refresh();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(line, -1, -2);
        return line;
    }

    private TextView label(LinearLayout parent, String title, int size) {
        TextView v = new TextView(this);
        v.setText(title);
        v.setTextColor(ink);
        FlowDesign.type(v,size);
        v.setPadding(dp(6), dp(10), dp(6), dp(10));
        v.setTextIsSelectable(false);
        parent.addView(v, -1, -2);
        return v;
    }

    private Button button(LinearLayout parent, String title, boolean primary, Runnable click) {
        MaterialButton b=FlowDesign.action(this,primary?accent:surface,primary?dp(30):radius,primary);
        b.setText(title);
        b.setOnClickListener(v -> click.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                parent.getOrientation() == LinearLayout.VERTICAL ? -1 : -2, -2);
        p.setMargins(dp(3), dp(4), dp(3), dp(4));
        parent.addView(b, p);
        return b;
    }

    private void canvas() {
        int mode = currentMode(), skin = prefs.getInt("skin", 0);
        boolean dark = AppTheme.isNight(this) || mode == 3;
        background = mode == 3 ? Color.BLACK : dark ? 0xff15141c : 0xfffaf8ff;
        ink = dark ? 0xfff6f2ff : 0xff201c28;
        accent = Accent.color(this) | 0xff000000;
        if (android.os.Build.VERSION.SDK_INT >= 31 && prefs.getBoolean("dynamic",false))
            accent=getColor(dark?android.R.color.system_accent1_200:android.R.color.system_accent1_700);
        if (prefs.getBoolean("contrast",false)) {
            ink=dark?Color.WHITE:Color.BLACK;
            background=dark?Color.BLACK:Color.WHITE;
        } else if(mode!=3) background=ColorUtils.blendARGB(background,accent,.04f);
        radius = dp(skin == 2 ? 7 : 20);
        surface = ColorUtils.blendARGB(background, ink, skin == 2 ? .08f : .11f);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(background);
        if (skin == 1 && mode != 3 && !prefs.getBoolean("contrast",false)) {
            scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{ColorUtils.blendARGB(background, accent, .26f), background,
                    ColorUtils.blendARGB(background, 0xff7668ed, .17f)}));
        }
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(panel, -1, -2);
        navigation(dark);
    }

    private boolean more;
    private int settingsPage;
    private boolean launcher() { return getIntent().getBooleanExtra("launcher",false); }
    private void localMedia() {
        if (launcher()) {
            startActivity(new Intent(this, HomeActivity.class).setAction(Intent.ACTION_VIEW).putExtra("from_library",true)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } else finish();
    }
    private int destination() { return offline ? 3 : more || section==3 ? 4 : section; }

    private MaterialButton icon(LinearLayout parent, int drawable, int description, Runnable action) {
        MaterialButton b=(MaterialButton)button(parent,"",false,action);
        b.setContentDescription(getString(description));
        b.setIconResource(drawable);
        b.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        b.setIconSize(dp(24));
        b.setIconPadding(0);
        b.setPadding(0,0,0,0);
        b.setGravity(Gravity.CENTER);
        b.setCornerRadius(dp(24));
        b.getLayoutParams().width=dp(48);
        b.getLayoutParams().height=dp(48);
        return b;
    }

    private void navigate(int tab) {
        int old=destination();
        if(old==tab && !more && hash.isEmpty() && section!=3 && !offline){
            scroll.smoothScrollTo(0,0); return;
        }
        section=tab<3?tab:0;
        more=tab==4;
        settingsPage=0;
        offline=tab==3;
        title=query=hash=parentQuery=group=filter="";
        parentOffset=offset=scrollY=0;
        refresh();
    }

    private void toggle(LinearLayout into,int text,String key,boolean initial) {
        com.google.android.material.materialswitch.MaterialSwitch check =
            new com.google.android.material.materialswitch.MaterialSwitch(this);
        check.setText(text);
        check.setTextColor(ink);
        check.setMinHeight(dp(58));
        check.setPaddingRelative(dp(12),dp(8),dp(12),dp(8));
        check.setSwitchPadding(dp(12));
        check.setBackground(FlowDesign.tile(surface,dp(16)));
        check.setChecked(prefs.getBoolean(key,initial));
        check.setOnCheckedChangeListener((b,v)->{
            prefs.edit().putBoolean(key,v).apply();
            if(v && key.equals("background") && android.os.Build.VERSION.SDK_INT>=33 &&
               checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},131);
            if (key.equals("compact") || key.equals("sync_copy") || key.equals("dynamic") || key.equals("contrast")) {
                scrollY=scroll.getScrollY();
                refresh();
            }
        });
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(3),dp(2),dp(3),dp(2));
        into.addView(check,lp);
    }

    private boolean syncing;
    void syncCopies(boolean manual) {
        FlowConnection owner=server;
        if (owner==null || !owner.features.reconcile || syncing || !FlowCopySync.enabled(this)) return;
        syncing=true;
        FlowCopySync.DISK.execute(()->FlowCopySync.NET.execute(()->workerSync(owner, manual)));
    }
    private void workerSync(FlowConnection owner, boolean manual) {
        FlowCopySync.Conflict[] review=manual?new FlowCopySync.Conflict[1]:null;
        int result=FlowCopySync.flush(getApplicationContext(),owner,root,review);
        runOnUiThread(()->{
            syncing=false;
            if (isDestroyed() || isFinishing() || owner!=server) return;
            if (manual && result==-2 && review[0]!=null && more && owner.active()
                    && FlowCopySync.enabled(this) && hasWindowFocus()) {
                reviewCopy(owner,review[0]);
                return;
            }
            if (manual || result==-2)
                Toast.makeText(this,result==-2?R.string.flow_copy_conflict:result<0?R.string.flow_problem:
                        result>0?R.string.flow_synced:R.string.flow_no_pending,Toast.LENGTH_LONG).show();
            if(result>0 && section==0 && !more && !offline && !saving) refresh();
        });
    }
    private void reviewCopy(FlowConnection owner,FlowCopySync.Conflict pair) {
        String local=android.text.format.DateUtils.formatElapsedTime(pair.local.optLong("position_ms")/1000);
        String remote=android.text.format.DateUtils.formatElapsedTime(pair.remote.optLong("position_ms")/1000);
        if(pair.local.optBoolean("ended"))local+=" · "+getString(R.string.flow_completed);
        if(pair.remote.optBoolean("watched"))remote+=" · "+getString(R.string.flow_completed);
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.flow_review_progress)
                .setMessage(pair.title+"\n\n"+getString(R.string.flow_keep_server)+" · "+remote+
                        "\n"+getString(R.string.flow_use_phone)+" · "+local+"\n\n"+getString(R.string.flow_copy_conflict))
                .setNegativeButton(android.R.string.cancel,null)
                .setNeutralButton(R.string.flow_keep_server,(d,w)->resolveCopy(owner,pair,false))
                .setPositiveButton(R.string.flow_use_phone,(d,w)->resolveCopy(owner,pair,true)).show();
    }
    private void resolveCopy(FlowConnection owner,FlowCopySync.Conflict pair,boolean local) {
        if (owner!=server || syncing || !owner.active()) return;
        syncing=true;
        FlowCopySync.NET.execute(()->{
            int result=FlowCopySync.resolve(getApplicationContext(),owner,pair,local);
            runOnUiThread(()->{
                syncing=false;
                if (isFinishing() || isDestroyed() || owner!=server) return;
                Toast.makeText(this,result>0?R.string.flow_synced:result==-2?R.string.flow_copy_conflict:
                        R.string.flow_problem,Toast.LENGTH_LONG).show();
            });
        });
    }

    private void preferenceLink(int page,int string,int icon) {
        MaterialButton control=(MaterialButton)button(panel,getString(string),false,()->{
            settingsPage=page;
            scrollY=0;
            refresh();
        });
        control.setIconResource(icon);
        control.setIconPadding(dp(16));
        control.setMinHeight(dp(66));
    }
    private int pageName() {
        return settingsPage==1?R.string.flow_navigation:settingsPage==2?R.string.flow_skin:
                settingsPage==3?R.string.flow_offline:R.string.flow_me;
    }
    private void morePage() {
        if(settingsPage==0) {
        if(server!=null) {
            label(panel,getString(R.string.flow_profile_scope),20);
            label(panel,server.label(),15);
            if(server.features.trusted)label(panel,getString(R.string.flow_trusted),15);
            if(server.features.transfer)button(panel,getString(R.string.flow_listen),true,()->FlowScreens.listen(this,server));
            button(panel,getResources().getStringArray(R.array.flow_sections)[3],false,()->{
                more=false; section=3; offset=0; refresh();
            });
            button(panel,getString(R.string.flow_dashboard),false,()->{
                if(server!=null && server.active()) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(server.base+"/"))); }
                    catch(android.content.ActivityNotFoundException ex){ Toast.makeText(this,server.base,Toast.LENGTH_LONG).show(); }
                }
            });
            button(panel,getString(R.string.flow_disconnect),false,()->{
                prefs.edit().remove("last_address").apply();
                FlowConnection.disconnect();
                FlowTrust.forget(this);
                navigate(0);
            });
        } else {
            button(panel,getString(R.string.flow_connect),true,()->FlowConnection.show(this));
        }
        label(panel,getString(R.string.flow_device_scope),20);
        preferenceLink(1,R.string.flow_navigation,R.drawable.ic_flow_wave);
        preferenceLink(2,R.string.flow_skin,R.drawable.ic_tune_24dp);
        preferenceLink(3,R.string.flow_offline,R.drawable.ic_flow_save);
        MaterialButton all=(MaterialButton)button(panel,getString(R.string.pref_title),false,
                ()->startActivity(new Intent(this,SettingsActivity.class)));
        all.setIconResource(R.drawable.ic_settings_24dp);
        all.setIconPadding(dp(16));
        all.setMinHeight(dp(66));
        label(panel,getString(R.string.app_name)+" · "+BuildConfig.VERSION_NAME,14);
        } else if(settingsPage==1) {
        toggle(panel,R.string.flow_library_first,"library_first",!BuildConfig.DEBUG);
        label(panel,getString(R.string.flow_start_page),17);
        LinearLayout destinations=strip();
        int[] pages={R.string.flow_tab_watch,R.string.flow_tab_browse,R.string.flow_tab_queue,R.string.flow_tab_saved};
        for(int i=0;i<pages.length;i++){
            final int tab=i;
            button(destinations,getString(pages[i]),prefs.getInt("start",0)==tab,()->{
                prefs.edit().putInt("start",tab).apply();
                scrollY=scroll.getScrollY(); refresh();
            });
        }
        toggle(panel,R.string.flow_compact,"compact",false);
        toggle(panel,R.string.flow_home_queue,"show_queue",true);
        toggle(panel,R.string.flow_home_recent,"show_recent",true);
        } else if(settingsPage==2) {
        appearance();
        if(android.os.Build.VERSION.SDK_INT>=31) toggle(panel,R.string.flow_dynamic,"dynamic",false);
        toggle(panel,R.string.flow_reduced,"reduce_motion",false);
        toggle(panel,R.string.flow_contrast,"contrast",false);
        } else {
        toggle(panel,R.string.flow_auto,"auto_copy",false);
        toggle(panel,R.string.flow_auto_switch,"auto_switch",false);
        toggle(panel,R.string.flow_background,"background",false);
        if (server!=null && server.features.reconcile || prefs.getBoolean("sync_copy",false)) {
            toggle(panel,R.string.flow_copy_sync,"sync_copy",false);
            label(panel,getString(R.string.flow_copy_scope),15);
            if (server!=null && server.features.reconcile && prefs.getBoolean("sync_copy",false))
                button(panel,getString(R.string.flow_sync_now), false,()->syncCopies(true));
        }
        label(panel,getString(R.string.flow_storage_limit),16);
        LinearLayout budget=strip();
        for(int limit:new int[]{0,4,8,16,32,64,128}){
            button(budget,limit==0?getString(R.string.flow_no_limit):getString(R.string.flow_offline_budget,limit),
                prefs.getInt("budget",0)==limit,()->{
                    prefs.edit().putInt("budget",limit).apply();
                    scrollY=scroll.getScrollY();refresh();
                });
        }
        }
        scroll.post(()->scroll.scrollTo(0,scrollY));
    }

    private void navigation(boolean dark) {
        boolean wide=getResources().getConfiguration().screenWidthDp>=600;
        LinearLayout shell=new LinearLayout(this);
        shell.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        shell.setBackgroundColor(background);
        NavigationBarView nav=wide ? new com.google.android.material.navigationrail.NavigationRailView(this)
            : new com.google.android.material.bottomnavigation.BottomNavigationView(this);
        int[] icons={R.drawable.ic_play_arrow_24dp,R.drawable.ic_movie_24dp,R.drawable.ic_queue_24dp,
            R.drawable.ic_flow_save,R.drawable.ic_tune_24dp};
        int[] names={R.string.flow_tab_watch,R.string.flow_tab_browse,R.string.flow_tab_queue,
            R.string.flow_tab_saved,R.string.flow_tab_me};
        for(int t=0;t<icons.length;t++){
            if(compact() && (t==2||t==3))continue;
            nav.getMenu().add(0,t+1,t,names[t]).setIcon(icons[t]);
        }
        nav.setSelectedItemId(compact() && (offline || section==2)?1:destination()+1);
        boolean scale=getResources().getConfiguration().fontScale>1.28f;
        nav.setLabelVisibilityMode(scale || (!wide && getResources().getConfiguration().screenWidthDp<355)
            ? NavigationBarView.LABEL_VISIBILITY_UNLABELED : NavigationBarView.LABEL_VISIBILITY_LABELED);
        nav.setBackgroundColor(surface);
        nav.setItemActiveIndicatorColor(android.content.res.ColorStateList.valueOf(accent));
        nav.setItemIconTintList(new android.content.res.ColorStateList(
            new int[][]{{android.R.attr.state_checked},{}},new int[]{FlowDesign.on(accent),ink}));
        nav.setItemTextColor(android.content.res.ColorStateList.valueOf(ink));
        nav.setOnItemSelectedListener(item->{int t=item.getItemId()-1;nav.post(()->{if(nav.isAttachedToWindow())navigate(t);});return true;});
        nav.setOnItemReselectedListener(item->navigate(item.getItemId()-1));
        ViewCompat.setOnApplyWindowInsetsListener(nav,(v,i)->i);
        ViewCompat.setOnApplyWindowInsetsListener(shell,(view,insets)->{
            Insets i=insets.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout()
                    |WindowInsetsCompat.Type.ime());
            view.setPadding(i.left,i.top,i.right,i.bottom);
            nav.setVisibility(!wide && insets.isVisible(WindowInsetsCompat.Type.ime())?View.GONE:View.VISIBLE);
            return insets;
        });
        if(wide) shell.addView(nav,-2,-1);
        shell.addView(scroll,new LinearLayout.LayoutParams(wide?0:-1,wide?-1:0,1));
        if(!wide) shell.addView(nav,-1,-2);
        scroll.setPadding(dp(14),dp(8),dp(14),dp(22));
        scroll.setClipToPadding(false);
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int inset=Math.max(dp(14),(r-l-dp(824))/2);
            if(inset!=v.getPaddingLeft())v.setPadding(inset,dp(8),inset,dp(22));
        });
        setContentView(shell);
        FlowDesign.enter(panel,8);
        androidx.core.view.WindowInsetsControllerCompat bars=androidx.core.view.WindowCompat.getInsetsController(getWindow(),shell);
        bars.setAppearanceLightStatusBars(!dark);
        bars.setAppearanceLightNavigationBars(!dark);
    }

    private void top() {
        LinearLayout tools=row(panel);
        if (launcher() && !offline && !more && section==0 && hash.isEmpty()) {
            tools.addView(new FlowDesign.Wave(this,accent),dp(44),dp(44));
        } else icon(tools,R.drawable.ic_arrow_back_24dp,R.string.button_back,this::back);
        TextView heading=label(tools,getString(R.string.home_title),18);
        heading.setSingleLine();
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        if(server!=null && server.features.addMedia)
            icon(tools,R.drawable.ic_flow_add,R.string.flow_add,()->startActivity(new Intent(this,FlowImportActivity.class)));
        if (launcher())
            icon(tools,R.drawable.ic_movie_24dp,R.string.flow_start_local,this::localMedia);
        if(!more && (server!=null || offline))
            icon(tools,R.drawable.ic_flow_refresh,R.string.flow_refresh_hint,this::refresh);
        if(compact() && !more) {
            LinearLayout extra=strip();
            button(extra,getString(R.string.flow_tab_queue),section==2&&!offline,()->navigate(2));
            button(extra,getString(R.string.flow_offline),offline,()->navigate(3));
        }
        if(offline){showOffline();return;}
        if(more){label(panel,getString(pageName()),30);morePage();return;}
        if(server==null){
            if (section > 2) section = 0;
            offset=parentOffset=scrollY=0;
            hash=query=parentQuery=title="";
            LinearLayout hero=new LinearLayout(this);
            hero.setOrientation(LinearLayout.VERTICAL);
            hero.setPadding(dp(20),dp(22),dp(20),dp(22));
            hero.setBackground(FlowDesign.tile(ColorUtils.blendARGB(background,accent,.15f),dp(32)));
            LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,-2);
            hp.setMargins(0,dp(20),0,dp(12));
            panel.addView(hero,hp);
            if (!launcher() || section!=0) hero.addView(new FlowDesign.Wave(this,accent),dp(76),dp(76));
            label(hero,section == 0 ? getString(R.string.flow_hub) : getResources().getStringArray(R.array.flow_sections)[section],32);
            label(hero,getString(section == 0 ? R.string.flow_connect_hint : R.string.flow_server_unavailable),17);
            button(hero,getString(R.string.flow_connect),true,()->FlowConnection.show(this));
            button(hero,getString(R.string.flow_discovery),false,()->FlowDiscovery.show(this));
            MaterialButton local=(MaterialButton)button(panel,getString(R.string.flow_start_local),false,this::localMedia);
            local.setIconResource(R.drawable.ic_movie_24dp);
            local.setIconPadding(dp(14));
            MaterialButton saved=(MaterialButton)button(panel,getString(R.string.flow_offline),false,()->navigate(3));
            saved.setIconResource(R.drawable.ic_flow_save);
            saved.setIconPadding(dp(14));
            label(panel,getString(R.string.flow_discovery_summary),15);
            return;
        }
        String[] names=getResources().getStringArray(R.array.flow_sections);
        label(panel,hash.isEmpty()?names[section]:title,hash.isEmpty()?32:24);
        if(section==1){
            search();
            if(server.features.browse)filters=strip();
        }
        LinearLayout items=new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        panel.addView(items,-1,-2);
        String path=ROUTES[section]+"?limit="+LIMIT+"&offset="+offset+"&hash="+Uri.encode(hash)+"&q="+Uri.encode(query);
        if (section==1 && server.features.browse) path+="&detail=1&filter="+
                (hash.isEmpty()?(prefs.getBoolean("favorites",false)?"favorites":""):filter)+
                "&group="+Uri.encode(group)+"&sort="+(prefs.getBoolean("recent",false)?"recent":"title");
        request(items,path,null,page->showItems(items,page),this::refresh);
        if(section==0 && offset==0){
            if(prefs.getBoolean("show_queue",true))shelf(false);
            if(server.features.browse && prefs.getBoolean("show_recent",true))shelf(true);
        }
    }

    private void shelf(boolean recent) {
        LinearLayout shelf=new LinearLayout(this);
        shelf.setOrientation(LinearLayout.VERTICAL);
        panel.addView(shelf,-1,-2);
        String path=recent?"library?limit=6&sort=recent&detail=1":"queue?limit=3";
        request(shelf,path,null,result->{
            JSONArray items=result.optJSONArray("items");
            if(items==null || items.length()==0)return;
            label(shelf,getString(recent?R.string.flow_recent:R.string.flow_up_next),22);
            for(int i=0;i<items.length();i++){
                JSONObject entry=items.optJSONObject(i);
                if(entry==null)continue;
                String h=entry.optString("hash"), name=entry.optString("title");
                int index=entry.optInt("index");
                if (!recent) {
                    MaterialButton next=(MaterialButton)button(shelf,name,false,()->chooseSource(server,h,index,name,0));
                    next.setIconResource(R.drawable.ic_play_arrow_24dp);
                    next.setMaxLines(2);
                    next.setEllipsize(android.text.TextUtils.TruncateAt.END);
                } else {
                    LinearLayout line=row(shelf);
                    MaterialButton b=(MaterialButton)button(line,name,false,()->{
                        section=1;hash=h;title=name;offset=parentOffset=0;query=parentQuery=group=filter="";refresh();
                    });
                    b.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
                    b.setMaxLines(3);b.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    if (entry.optBoolean("art")&&server.features.art) bindPoster(line,b,h);
                    else b.setIconResource(R.drawable.ic_movie_24dp);
                }
            }
        },this::refresh);
    }
    private void filterControls(JSONObject page) {
        filters.removeAllViews();
        if(hash.isEmpty()) {
            boolean grid=prefs.getBoolean("grid",true);
            button(filters,getString(grid?R.string.flow_list:R.string.flow_grid),false,()->{
                prefs.edit().putBoolean("grid",!grid).apply();refresh();
            });
            boolean favorites=prefs.getBoolean("favorites",false);
            button(filters,getString(R.string.flow_favs),favorites,()->{
                prefs.edit().putBoolean("favorites",!favorites).apply();offset=0;refresh();
            });
            boolean recent=prefs.getBoolean("recent",false);
            button(filters,getString(recent?R.string.flow_newest:R.string.flow_alpha),recent,()->{
                prefs.edit().putBoolean("recent",!recent).apply();offset=0;refresh();
            });
            JSONArray groups=page.optJSONArray("groups");
            if (!group.isEmpty() || (groups!=null&&groups.length()>0)){
                ArrayList<String> options=new ArrayList<>();
                options.add(getString(R.string.flow_all));
                if(groups!=null)for(int i=0;i<groups.length();i++)options.add(groups.optString(i));
                button(filters,group.isEmpty()?getString(R.string.flow_groups):group,!group.isEmpty(),()->
                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.flow_groups).setItems(options.toArray(new String[0]),(dialog,which)->{
                            group=which==0?"":options.get(which);offset=0;refresh();
                        }).show());
            }
        } else {
            String[] keys={"","started","unwatched","completed"};
            int[] texts={R.string.flow_all,R.string.flow_started,R.string.flow_not_watched,R.string.flow_completed};
            for(int i=0;i<keys.length;i++){
                String key=keys[i];
                button(filters,getString(texts[i]),filter.equals(key),()->{filter=key;offset=0;refresh();});
            }
        }
    }

    private LinearLayout strip() {
        HorizontalScrollView view = new HorizontalScrollView(this);
        LinearLayout line = new LinearLayout(this);
        view.addView(line);
        panel.addView(view, -1, -2);
        return line;
    }

    private static final String[] MODES = {"phone","light","dark","amoled"};
    private SharedPreferences defaults() {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(this);
    }
    private int currentMode() {
        String value=defaults().getString(AppTheme.PREF_KEY,"dark");
        for(int i=0;i<MODES.length;i++) if(MODES[i].equals(value))return i;
        return 2;
    }
    private void setMode(int choice) {
        if(choice<0 || choice>=MODES.length) return;
        defaults().edit().putString(AppTheme.PREF_KEY,MODES[choice]).apply();
        AppTheme.apply(this);
    }
    private void appearance() {
        for (String key : new String[]{"skin", "mode"}) {
            String[] names = getResources().getStringArray(key.equals("skin")
                    ? R.array.flow_skins : R.array.flow_appearance_modes);
            LinearLayout line = strip();
            for (int i = 0; i < names.length; i++) {
                int choice = i;
                int selected = key.equals("mode") ? currentMode() : prefs.getInt(key, 0);
                button(line, names[i], i == selected, () -> {
                    if (selected==choice) return;
                    scrollY=scroll.getScrollY();
                    oldSkin = prefs.getInt("skin", 0);
                    oldMode = currentMode();
                    if(key.equals("mode")) setMode(choice);
                    else prefs.edit().putInt(key, choice).apply();
                    refresh();
                });
            }
        }
        if (oldSkin >= 0) button(panel, getString(R.string.flow_skin_undo), false, () -> {
            prefs.edit().putInt("skin", oldSkin).apply();
            oldSkin = -1;
            setMode(oldMode);
            refresh();
        });
        label(panel,getString(R.string.pref_accent),16);
        LinearLayout accents=strip();
        String[] colors=Accent.keys(), names=getResources().getStringArray(R.array.accent_entries);
        for(int i=0;i<colors.length && i<names.length;i++) {
            String key=colors[i];
            boolean selected=key.equals(Accent.stored(this)) && !prefs.getBoolean("dynamic",false);
            int tone=Accent.colorOf(this,key);
            MaterialButton swatch=(MaterialButton)button(accents,names[i],selected,()->{
                if(selected)return;
                scrollY=scroll.getScrollY();
                prefs.edit().putBoolean("dynamic",false).apply();
                defaults().edit().putString(Accent.PREF_KEY,key).apply();
                recreate();
            });
            swatch.setBackgroundTintList(android.content.res.ColorStateList.valueOf(tone));
            swatch.setTextColor(FlowDesign.on(tone));
            swatch.setSelected(selected);
            if(selected) {
                swatch.setText("✓ "+names[i]);
                swatch.setStrokeColor(android.content.res.ColorStateList.valueOf(ink));
                swatch.setStrokeWidth(dp(2));
            }
        }
    }

    void refresh() {
        paused = true;
        saving = false;
        transferId++;
        generation++;
        if (server != FlowConnection.connected()) posters.evictAll();
        server = FlowConnection.connected();
        canvas();
        top();
    }

    private void search() {
        LinearLayout search = row(panel);
        EditText box = new EditText(this);
        box.setSingleLine();
        box.setHint(R.string.flow_search_hint);
        box.setTextColor(ink);
        box.setHintTextColor(ColorUtils.blendARGB(background, ink, .72f));
        box.setText(query);
        box.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
        Runnable submit = () -> {
            query = box.getText().toString().trim();
            offset = 0;
            refresh();
        };
        box.setOnEditorActionListener((v, id, event) -> {
            if (id != EditorInfo.IME_ACTION_SEARCH) return false;
            submit.run();
            return true;
        });
        box.setBackground(FlowDesign.tile(surface,dp(32)));
        box.setPaddingRelative(dp(20),dp(12),dp(12),dp(12));
        box.setMinHeight(dp(54));
        icon(search,R.drawable.ic_search_24dp,R.string.flow_search_go,submit);
    }

    private interface Render { void show(JSONObject result); }

    private void request(LinearLayout target, String path, JSONObject body, Render render, Runnable retry) {
        int ticket = generation;
        FlowConnection owner = server;
        target.removeAllViews();
        TextView status = label(target, getString(R.string.flow_loading), 15);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        worker.execute(() -> {
            if (ticket != generation) return;
            try {
                JSONObject result = owner.call(path, body);
                runOnUiThread(() -> {
                    if (ticket != generation || isFinishing()) return;
                    if (owner != FlowConnection.connected()) { refresh(); return; }
                    target.removeAllViews();
                    render.show(result);
                    FlowDesign.enter(target,5);
                });
            } catch (Exception ex) {
                int code = ex instanceof FlowConnection.Status ? ((FlowConnection.Status) ex).code : 0;
                runOnUiThread(() -> {
                    if (ticket != generation || isFinishing()) return;
                    if (owner != FlowConnection.connected()) { refresh(); return; }
                    status.setText(code == 409 ? R.string.flow_conflict :
                        code == 403 ? R.string.flow_restricted : R.string.flow_problem);
                    button(target, getString(R.string.flow_retry), false, retry);
                });
            }
        });
    }

    private void bindPoster(LinearLayout row, MaterialButton folder, String key) {
        final int ticket = generation;
        final FlowConnection owner = server;
        final ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int tone=ColorUtils.blendARGB(surface,accent,.09f+.04f*Math.floorMod(folder.getText().hashCode(),4));
        GradientDrawable backdrop=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{tone,ColorUtils.blendARGB(tone,background,.65f)});
        backdrop.setCornerRadius(dp(17));
        image.setBackground(backdrop);
        image.setClipToOutline(true);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        boolean tile=row.getOrientation()==LinearLayout.VERTICAL;
        row.addView(image, 0, new LinearLayout.LayoutParams(tile?-1:dp(60),tile?dp(200):dp(88)));
        if(tile) {
            image.setOnClickListener(v->folder.performClick());
            image.setFocusable(false);
            FlowSurface.motion(image,false);
        }
        image.setImageResource(R.drawable.ic_movie_24dp);
        image.setScaleType(ImageView.ScaleType.CENTER);
        image.setImageTintList(android.content.res.ColorStateList.valueOf(FlowDesign.on(tone)));
        folder.setIcon(null);
        LinearLayout.LayoutParams fill = (LinearLayout.LayoutParams) folder.getLayoutParams();
        fill.weight = tile?0:1;
        fill.width = tile?-1:0;
        folder.setMinHeight(dp(tile?68:88));
        folder.setLayoutParams(fill);
        class VisiblePoster implements android.view.ViewTreeObserver.OnScrollChangedListener,
                View.OnAttachStateChangeListener {
            boolean started;
            void render(android.graphics.Bitmap bitmap) {
                image.setImageTintList(null);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setImageBitmap(bitmap);
            }
            void detach() {
                android.view.ViewTreeObserver tree = row.getViewTreeObserver();
                if (tree.isAlive()) tree.removeOnScrollChangedListener(this);
                row.removeOnAttachStateChangeListener(this);
            }
            public void onViewDetachedFromWindow(View v) { detach(); }
            public void onViewAttachedToWindow(View v) {
                row.getViewTreeObserver().addOnScrollChangedListener(this);
                row.post(this::onScrollChanged);
            }
            public void onScrollChanged() {
                if (started || ticket != generation || !row.isShown()
                        || !row.getGlobalVisibleRect(new android.graphics.Rect())) return;
                started = true;
                detach();
                android.graphics.Bitmap hit = posters.get(key);
                if (hit != null) { render(hit); return; }
                if(key.isEmpty())return;
                artwork.execute(() -> {
                    if (ticket != generation || !owner.active()) return;
                    try {
                        android.graphics.Bitmap bitmap = owner.poster(key);
                        if (bitmap == null) return;
                        runOnUiThread(() -> {
                            if (ticket != generation || !owner.active() || isFinishing()) return;
                            posters.put(key, bitmap);
                            render(bitmap);
                            FlowDesign.enter(image, 3);
                        });
                    } catch (Exception ignored) { /* Keep the local media icon. */ }
                });
            }
        }
        VisiblePoster loader = new VisiblePoster();
        row.addOnAttachStateChangeListener(loader);
        if (row.isAttachedToWindow()) loader.onViewAttachedToWindow(row);
    }

    private void showItems(LinearLayout container, JSONObject page) {
        JSONArray items = page.optJSONArray("items");
        int count = items == null ? 0 : Math.min(LIMIT, items.length());
        label(container, count == 0 ? getString(section==0?R.string.flow_empty_continue:section==2?R.string.flow_empty_queue:R.string.flow_empty)
                : getString(R.string.flow_items, page.optInt("total")), 15);
        if(section==1 && server.features.browse)filterControls(page);
        int width=getResources().getConfiguration().screenWidthDp;
        int cols=section==1 && hash.isEmpty() && server.features.browse && prefs.getBoolean("grid",true)
                && getResources().getConfiguration().fontScale<=1.3f ? Math.max(2,Math.min(5,(width-(width>=600?110:20))/154)):1;
        LinearLayout groupRow=null;
        for (int i = 0; i < count; i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String h = item.optString("hash", hash);
            int n = item.optInt("index");
            String name = item.optString("path", item.optString("title", ""));
            if (name.isEmpty()) name = "#" + n;
            String display = name;
            if (section == 1 && hash.isEmpty()) {
                LinearLayout line;
                if(cols==1)line=row(container);
                else {
                    if(i%cols==0||groupRow==null){
                        groupRow=row(container);
                        groupRow.setGravity(Gravity.TOP);
                        groupRow.setWeightSum(cols);
                    }
                    line=new LinearLayout(this);
                    line.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(0,-2,1);
                    cell.setMargins(dp(4),dp(6),dp(4),dp(6));
                    groupRow.addView(line,cell);
                }
                MaterialButton folder=(MaterialButton)button(line, display + "\n" + getString(R.string.flow_items, item.optInt("files")), false, () -> {
                    parentQuery = query;
                    catalogY=scroll.getScrollY();
                    filter="";
                    parentOffset = offset;
                    title = display;
                    hash = h;
                    query = "";
                    offset = 0;
                    refresh();
                });
                folder.setIconResource(R.drawable.ic_movie_24dp);
                folder.setIconPadding(dp(14));
                folder.setMaxLines(4);
                folder.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams fill = (LinearLayout.LayoutParams) folder.getLayoutParams();
                fill.width = 0;
                fill.weight = 1;
                folder.setLayoutParams(fill);
                if (item.optBoolean("favorite")) folder.setText("★ "+folder.getText());
                if (cols>1 || server.features.art && item.optBoolean("art"))
                    bindPoster(line,folder,server.features.art&&item.optBoolean("art")?h:"");
                if(cols>1){
                    folder.setTextSize(15);folder.setPaddingRelative(dp(9),dp(8),dp(9),dp(8));
                    folder.setMaxLines(3);folder.setCornerRadius(dp(15));
                }
                continue;
            }
            long pos = item.optLong("position_ms") / 1000;
            boolean hero = section == 0 && i == 0 && offset == 0;
            String caption = hero ? getString(R.string.flow_resume_title, display) : display;
            if(item.optBoolean("watched"))caption+="\n"+getString(R.string.flow_completed);
            else if (pos > 0) caption += "\n" + DateUtils.formatElapsedTime(pos);
            else if (item.optLong("size") > 0) caption += "\n" + bytes(item.optLong("size"));
            LinearLayout line = row(container);
            FlowConnection owner = server;
            Button play = button(line, caption, hero, () -> {
                if (owner.active()) chooseSource(owner, h, n, display, item.optLong("size"));
                else refresh();
            });
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) play.getLayoutParams();
            p.width = 0;
            p.weight = 1;
            ((MaterialButton)play).setIconResource(R.drawable.ic_play_arrow_24dp);
            if(hero) {
                play.setMinHeight(dp(112));
                ((MaterialButton)play).setIconSize(dp(34));
                ((MaterialButton)play).setIconPadding(dp(15));
            }
            play.setMaxLines(4);
            play.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (owner.features.shelf || owner.features.health || owner.features.offline) {
                Button more = icon(line,R.drawable.ic_flow_more,R.string.flow_more_options,() -> details(h,n,display));
                more.setContentDescription(getString(R.string.flow_more_actions, display));
            }
        }
        LinearLayout pages = new LinearLayout(this);
        pages.setOrientation(LinearLayout.VERTICAL);
        container.addView(pages);
        if (offset > 0) button(pages, getString(R.string.flow_previous), false, () -> {
            offset = Math.max(0, offset - LIMIT); refresh();
        });
        if (offset + count < page.optInt("total") && count > 0)
            button(pages, getString(R.string.flow_more), false, () -> { offset += count; refresh(); });
        int y = scrollY;
        scrollY = 0;
        ScrollView current = scroll;
        current.post(() -> current.scrollTo(0, y));
    }

    // A saved copy takes precedence only after an explicit choice. Standalone
    // playback does not silently start writing to a paired account.
    private void chooseSource(FlowConnection owner, String hash, int index, String display, long length) {
        int ticket = generation;
        File file = new File(root, hash + "-" + index + ".job");
        if (!FlowOffline.valid(hash, index, Math.max(1, length)) || !file.isFile()) {
            owner.play(this, hash, index, display);
            return;
        }
        worker.execute(() -> {
            FlowOffline local = null;
            try {
                FlowOffline v = FlowOffline.read(file);
                if (v.finished() && (length == 0 || v.length == length)) local = v;
            } catch (IOException ignored) {}
            FlowOffline saved = local;
            runOnUiThread(() -> {
                if (ticket != generation || isFinishing() || isDestroyed()) return;
                if (saved == null) { owner.play(this, hash, index, display); return; }
                if (prefs.getBoolean("auto_copy",false)) {transfer(saved,true);return;}
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(display)
                        .setMessage(R.string.flow_source_hint)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setNeutralButton(R.string.flow_offline, (d, w) -> transfer(saved, true))
                        .setPositiveButton(R.string.flow_source_server, (d, w) -> owner.play(this, hash, index, display))
                        .show();
            });
        });
    }

    private String bytes(long value) { return Formatter.formatShortFileSize(this, value); }

    private void details(String h, int n, String name) {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(15), dp(12), dp(15), dp(12));
        content.setBackgroundColor(background);
        ScrollView wrapper = new ScrollView(this);
        wrapper.addView(content);
        androidx.appcompat.app.AlertDialog dialog = new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setView(wrapper).setNegativeButton(android.R.string.cancel, null).create();
        label(content, name, 18);
        button(content, getString(R.string.flow_watch), true, () -> {
            dialog.dismiss();
            if (server != null && server.active()) server.play(this, h, n, name);
            else refresh();
        });
        LinearLayout health = new LinearLayout(this), shelf = new LinearLayout(this);
        health.setOrientation(LinearLayout.VERTICAL);
        shelf.setOrientation(LinearLayout.VERTICAL);
        content.addView(health);
        content.addView(shelf);
        dialog.show();
        if (server.features.offline) {
            LinearLayout export = new LinearLayout(this);
            export.setOrientation(LinearLayout.VERTICAL);
            content.addView(export);
            button(export, getString(R.string.flow_save_video), false, () -> {
                dialog.dismiss();
                offline = true;
                refresh();
                previewSave(h, n);
            });
        }
        if (server.features.health) loadHealth(health, h, n);
        if (server.features.shelf) loadShelf(shelf,h,n,null);
        if(server.features.editShelf){
            LinearLayout marks=new LinearLayout(this);
            marks.setOrientation(LinearLayout.VERTICAL);
            content.addView(marks);
            progressActions(marks,h,n,null);
        }
        dialog.setOnDismissListener(d -> {
            if (!offline && section == 2 && !isFinishing() && !isDestroyed()) {
                scrollY = scroll.getScrollY();
                refresh();
            }
        });
    }

    private void loadHealth(LinearLayout line, String h, int index) {
        Runnable reload = () -> loadHealth(line, h, index);
        request(line, "device/health?hash=" + Uri.encode(h) + "&index=" + index, null, state -> {
            label(line, getString(R.string.flow_health, state.optString("state"),
                    bytes(state.optLong("bytes_per_second")), state.optInt("peers"),
                    state.optInt("seeders"), bytes(state.optLong("preloaded_bytes")),
                    bytes(state.optLong("preload_bytes"))), 15);
            button(line, getString(R.string.flow_refresh), false, reload);
        }, reload);
    }

    private void progressActions(LinearLayout line,String hash,int index,JSONObject change){
        request(line,change==null?"progress?hash="+hash+"&index="+index:"corrections",change,response->{
            JSONObject mark=change==null?response:response.optJSONObject("progress");
            if(mark==null || !mark.has("revision"))return;
            boolean watched=mark.optBoolean("watched");
            for(String type:new String[]{watched?"unwatched":"watched","restart","undo"}){
                if(type.equals("undo") && change==null)continue;
                int text=type.equals("undo")?R.string.flow_undo_mark:type.equals("restart")?
                    R.string.flow_restart:watched?R.string.flow_mark_new:R.string.flow_mark_done;
                button(line,getString(text),false,()->{
                    try{
                        progressActions(line,hash,index,new JSONObject().put("hash",hash).put("index",index)
                            .put("expected_revision",mark.getLong("revision")).put("action",type));
                    }catch(Exception e){progressActions(line,hash,index,null);}
                });
            }
        },()->progressActions(line,hash,index,null));
    }

    private void loadShelf(LinearLayout line, String h, int index, JSONObject change) {
        request(line, "device/shelf", change, state -> {
            if (!server.features.editShelf || !state.optBoolean("editable") || !state.has("revision")) {
                label(line, getString(R.string.flow_read_only), 15);
                return;
            }
            for (String field : new String[]{"favorites", "queue"}) {
                boolean fav = "favorites".equals(field);
                String key = fav ? h : h + ":" + index;
                JSONArray entries = state.optJSONArray(field);
                if (entries == null) continue;
                boolean selected = false;
                for (int i = 0; i < entries.length(); i++) selected |= key.equals(entries.optString(i));
                if (!fav && selected && server.features.order) {
                    String[] fields={"queue_first","queue_up","queue_down"};
                    int[] labels={R.string.flow_queue_first,R.string.flow_queue_up,R.string.flow_queue_down};
                    for (int i=0;i<fields.length;i++) {
                        String op=fields[i];
                        button(line,getString(labels[i]),false,()->{
                            try { loadShelf(line,h,index,new JSONObject().put("field",op).put("enabled",true)
                                    .put("revision",state.getLong("revision")).put("hash",h).put("index",index)); }
                            catch (Exception e){loadShelf(line,h,index,null);}
                        });
                    }
                }
                boolean desired = !selected;
                int text = fav ? (desired ? R.string.flow_fav_on : R.string.flow_fav_off)
                        : (desired ? R.string.flow_queue_on : R.string.flow_queue_off);
                button(line, getString(text), false, () -> {
                    try {
                        loadShelf(line, h, index, new JSONObject().put("field", field)
                                .put("revision", state.getLong("revision")).put("hash", h)
                                .put("index", index).put("enabled", desired));
                    } catch (org.json.JSONException malformed) { loadShelf(line, h, index, null); }
                });
            }
        }, () -> loadShelf(line, h, index, null));
    }

    private void previewSave(String h, int n) {
        LinearLayout preview = new LinearLayout(this);
        preview.setOrientation(LinearLayout.VERTICAL);
        panel.addView(preview, 2);
        if (server == null || !server.features.offline) { refresh(); return; }
        request(preview, FlowOffline.query(h, n), null, metadata -> {
            try {
                if (!h.equals(metadata.getString("hash")) || n != metadata.getInt("index")
                        || metadata.getInt("chunk") != FlowOffline.CHUNK) throw new IOException();
                FlowOffline job = new FlowOffline(root, h, n, metadata.getString("path"), metadata.getLong("length"));
                job.includeCaption = metadata.optBoolean("caption");
                if (!job.journal.exists()) showJob(preview, job);
            } catch (Exception e) { label(preview, getString(R.string.flow_save_problem), 15); }
        }, this::refresh);
    }

    private String exportJournal;
    private final androidx.activity.result.ActivityResultLauncher<String> exportFile =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream"), destination -> {
        String journal=exportJournal;
        exportJournal=null;
        if (destination==null)return;
        if (journal==null || !journal.matches("[a-f0-9]{40,64}-[1-9][0-9]{0,8}\\.job")
                || !"content".equals(destination.getScheme()) || destination.getAuthority()==null
                || destination.getAuthority().startsWith(getPackageName()) || !FlowOffline.BUSY.compareAndSet(false,true)) {
            Toast.makeText(this,R.string.flow_export_error,Toast.LENGTH_LONG).show();
            return;
        }
        java.util.concurrent.atomic.AtomicBoolean cancel=new java.util.concurrent.atomic.AtomicBoolean();
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        androidx.appcompat.app.AlertDialog dialog=new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.flow_copy_export).setView(bar).setCancelable(false)
                .setNegativeButton(android.R.string.cancel,(d,w)->cancel.set(true)).show();
        new Thread(()->{
            boolean ok=false;
            try {
                FlowOffline job=FlowOffline.read(new File(root,journal));
                if(!job.finished())throw new IOException();
                try(java.io.OutputStream out=getContentResolver().openOutputStream(destination,"w")){
                    if(out==null)throw new IOException();
                    job.exportTo(out,new FlowOffline.Watch(){
                        public void check() throws IOException{
                            if(cancel.get() || isDestroyed() || isFinishing())throw new IOException();
                        }
                        public void progress(long amount){
                            int fraction=(int)(1000L*amount/job.length);
                            bar.post(()->bar.setProgress(fraction));
                        }
                    });
                }
                ok=true;
            }catch(Exception ignored){}finally{FlowOffline.BUSY.set(false);}
            boolean success=ok;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;
                dialog.dismiss();
                Toast.makeText(this,success?R.string.flow_export_done:R.string.flow_export_error,Toast.LENGTH_LONG).show();
            });
        },"Flow export").start();
    });

    private void showOffline() {
        label(panel, getString(R.string.flow_offline), 28);
        label(panel, getString(R.string.flow_saved_hint), 15);
        if(FlowDownloadService.running()){
            button(panel,getString(R.string.flow_stop_save),true,()->{FlowDownloadService.pause();refresh();});
            int stamp=generation;
            TextView status = label(panel, getString(R.string.flow_offline_running), 15);
            status.post(new Runnable() {
                @Override public void run() {
                    if (stamp != generation || !offline || isFinishing()) return;
                    if (!FlowDownloadService.running()) {
                        scrollY = scroll.getScrollY();
                        refresh();
                        return;
                    }
                    long[] progress = FlowDownloadService.progress();
                    if (progress != null && progress[1] > 0) {
                        status.setText(getString(R.string.flow_download_counts,
                                Formatter.formatShortFileSize(status.getContext(), progress[0]),
                                Formatter.formatShortFileSize(status.getContext(), progress[1])));
                    }
                    status.postDelayed(this, 1000);
                }
            });
        }
        int ticket = generation;
        LinearLayout jobs = new LinearLayout(this);
        jobs.setOrientation(LinearLayout.VERTICAL);
        panel.addView(jobs);
        worker.execute(() -> {
            if (ticket != generation) return;
            ArrayList<FlowOffline> list = new ArrayList<>();
            File[] files = root.listFiles((dir, name) -> name.endsWith(".job"));
            if (files != null) for (File file : files) {
                try { list.add(FlowOffline.read(file)); } catch (IOException ignored) {}
            }
            runOnUiThread(() -> {
                if (ticket != generation || isFinishing()) return;
                if(list.isEmpty() && jobs.getParent()==panel && panel.getChildCount()<=4)
                    label(jobs, getString(R.string.flow_empty_download), 15);
                long used=0;
                for (FlowOffline job:list) used+=job.saved();
                label(jobs,getString(R.string.flow_storage_used,bytes(used)),15);
                for (FlowOffline job : list) showJob(jobs, job);
            });
        });
    }

    private void showJob(LinearLayout container, FlowOffline job) {
        label(container, job.name, 17);
        label(container, getString(R.string.flow_progress_bytes, bytes(job.saved()), bytes(job.length),
                bytes(getNoBackupFilesDir().getUsableSpace())), 15);
        if (job.includeCaption) label(container, getString(R.string.flow_saved_caption), 15);
        if (!job.finished() && job.includeCaption) button(container, getString(R.string.flow_video_only), false, () -> {
            job.includeCaption = false;
            transfer(job, false);
        });
        if (job.finished()) {
            button(container, getString(R.string.flow_watch), true, () -> transfer(job, true));
            button(container,getString(R.string.flow_copy_export),false,()->{
                exportJournal=job.journal.getName();
                String name=new File(job.name).getName().replaceAll("[^\\p{L}\\p{N}_. -]","_");
                try { exportFile.launch(name); }
                catch (android.content.ActivityNotFoundException e) {
                    exportJournal=null;
                    Toast.makeText(this,R.string.flow_export_error,Toast.LENGTH_LONG).show();
                }
            });
        }
        else if (server != null && server.features.offline) {
            button(container, getString(job.journal.exists() ? R.string.flow_resume_save : R.string.flow_save_video),
                    true, () -> transfer(job, false));
        } else button(container, getString(R.string.flow_connect), false, () -> { offline = false; refresh(); });
        if (job.journal.exists()) button(container, getString(R.string.flow_remove_save), false, () ->
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(R.string.flow_remove_save)
                .setMessage(job.name).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.delete_confirmation, (d, w) -> {
                    if (!FlowOffline.BUSY.compareAndSet(false, true)) {
                        Toast.makeText(this, R.string.flow_save_busy, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try { job.remove(); refresh(); }
                    catch (IOException e) { Toast.makeText(this, R.string.flow_save_problem, Toast.LENGTH_LONG).show(); }
                    finally { FlowOffline.BUSY.set(false); }
                }).show());
    }

    private boolean unmetered() {
        android.net.ConnectivityManager network = getSystemService(android.net.ConnectivityManager.class);
        if (network == null || network.isActiveNetworkMetered()) return false;
        android.net.NetworkCapabilities caps = network.getNetworkCapabilities(network.getActiveNetwork());
        return caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
    }

    private void transfer(FlowOffline job, boolean play) {
        FlowConnection owner = server;
        if (!play && !unmetered()) {
            Toast.makeText(this, R.string.flow_save_wifi, Toast.LENGTH_LONG).show();
            return;
        }
        if (!play && getNoBackupFilesDir().getUsableSpace() < job.length - job.saved() + FlowOffline.RESERVE) {
            Toast.makeText(this, R.string.flow_save_space, Toast.LENGTH_LONG).show();
            return;
        }
        if(!play && !FlowDownloadService.fits(root,job,prefs.getInt("budget",0))){
            Toast.makeText(this,R.string.flow_limit_exceeded,Toast.LENGTH_LONG).show();
            return;
        }
        if(!play && prefs.getBoolean("background",false) &&
                androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()){
            if(FlowDownloadService.start(this,owner,job)){offline=true;refresh();}
            else Toast.makeText(this,R.string.flow_save_busy,Toast.LENGTH_SHORT).show();
            return;
        }
        if (!FlowOffline.BUSY.compareAndSet(false, true)) {
            Toast.makeText(this, R.string.flow_save_busy, Toast.LENGTH_SHORT).show();
            return;
        }
        int ticket = ++transferId;
        generation++;
        saving = true;
        paused = false;
        panel.removeAllViews();
        label(panel, job.name, 19);
        TextView status = label(panel, getString(R.string.flow_checking), 16);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress((int)(1000L * job.saved() / job.length));
        panel.addView(bar, -1, -2);
        button(panel, getString(play ? android.R.string.cancel : R.string.flow_stop_save), false, this::refresh);
        FlowOffline.Watch watch = new FlowOffline.Watch() {
            public void check() throws IOException {
                if (ticket != transferId || paused || (!play && (owner == null || !owner.active() || !unmetered())))
                    throw new IOException();
            }
            public void progress(long saved) {
                runOnUiThread(() -> {
                    if (ticket != transferId || paused) return;
                    bar.setProgress((int)(1000L * saved / job.length));
                    status.setText(saved == job.length ? getString(R.string.flow_checking)
                            : getString(R.string.flow_progress_bytes, bytes(saved), bytes(job.length),
                                    bytes(root.getUsableSpace())));
                });
            }
        };
        // A separate worker always releases the busy flag, even if rotation
        // cancels the library's request queue before this job starts.
        new Thread(() -> {
            boolean ok = false;
            try {
                watch.check();
                if (!root.isDirectory() && !root.mkdirs()) throw new IOException();
                if (play) {
                    if (!job.finished()) throw new IOException();
                    job.verify(job.media, watch);
                } else {
                    JSONObject meta = owner.call(FlowOffline.query(job.hash, job.index), null);
                    if (job.length != meta.getLong("length") || !job.hash.equals(meta.getString("hash"))
                            || job.index != meta.getInt("index") || !job.name.equals(meta.getString("path"))
                            || meta.getInt("chunk") != FlowOffline.CHUNK) throw new IOException();
                    job.transfer(owner, watch);
                    if (FlowCopySync.enabled(this)) FlowCopySync.enroll(job,owner);
                }
                ok = true;
            } catch (Exception ignored) {
                // Never include token-bearing network exceptions in an Android report.
            } finally { FlowOffline.BUSY.set(false); }
            boolean captionOK = ok && play && job.includeCaption && job.captionValid();
            boolean success = ok;
            runOnUiThread(() -> {
                if (ticket != transferId || isFinishing() || isDestroyed()) return;
                boolean stop = paused;
                refresh();
                if (stop) return;
                if (!success) Toast.makeText(this, R.string.flow_save_problem, Toast.LENGTH_LONG).show();
                else if (play) {
                    Intent intent = new Intent(this, PlayerActivity.class).setAction(Intent.ACTION_VIEW)
                            .setDataAndType(Uri.fromFile(job.media), "video/*")
                            .putExtra(PlayerActivity.API_TITLE, job.name);
                    if (captionOK) intent.putExtra("subs", new Uri[]{Uri.fromFile(job.caption)})
                            .putExtra("flow_copy_from_ms", job.captionFrom)
                            .putExtra("flow_copy_delay_ms", job.captionDelay);
                    else if (job.includeCaption) Toast.makeText(this, R.string.flow_caption_failed, Toast.LENGTH_LONG).show();
                    startActivity(intent);
                }
            });
        }, "Flow offline").start();
    }
}
