package com.brouken.player;

import android.animation.*;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.view.*;
import android.view.animation.PathInterpolator;
import android.widget.*;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.button.MaterialButton;
import static com.brouken.player.FlowDesign.dp;

/** Opaque surfaces over video. Window gradients are a single drawable, never a live blur. */
public final class FlowSurface {
    final int bg, ink, muted, accent, card, raised, radius, skin;
    private final Context c;
    private final boolean contrast;
    static String identity(Context c) {
        SharedPreferences p=c.getSharedPreferences("flow_hub",0);
        return Accent.stored(c)+"/"+p.getInt("skin",0)+"/"+p.getBoolean("contrast",false)
                +"/"+p.getBoolean("dynamic",false)+"/"+AppTheme.isAmoled(c)+"/"+p.getBoolean("reduce_motion",false);
    }
    public FlowSurface(Context c) {
        this.c=c;
        SharedPreferences p=c.getSharedPreferences("flow_hub",0);
        boolean dark=AppTheme.isNight(c) || AppTheme.isAmoled(c);
        contrast=p.getBoolean("contrast",false);
        skin=p.getInt("skin",0);
        accent=Accent.color(c)|0xff000000;
        ink=dark?(contrast?Color.WHITE:0xfff8f6fa):(contrast?Color.BLACK:0xff1b1921);
        int base=dark?0xff101016:0xfffbf9ff;
        bg=contrast?(dark?Color.BLACK:Color.WHITE):AppTheme.isAmoled(c)?Color.BLACK:
                FlowDesign.blendSurface(base,accent,skin==1?.09f:.033f);
        card=FlowDesign.blendSurface(bg,ink,skin==2?.055f:.084f);
        raised=FlowDesign.blendSurface(card,accent,contrast?.03f:.105f);
        muted=FlowDesign.blendSurface(bg,ink,contrast?.92f:.76f);
        radius=dp(c,skin==2?9:skin==1?26:21);
    }
    public Drawable backdrop() {
        return skin!=1||contrast||bg==Color.BLACK?new ColorDrawable(bg):
                new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{
                    FlowDesign.blendSurface(bg,accent,.22f),bg,FlowDesign.blendSurface(bg,0xff8980ff,.12f)});
    }
    private Drawable cell(int color, int r, int stroke, int gutter) {
        GradientDrawable shape=FlowDesign.tile(color,r);
        if(stroke!=0)shape.setStroke(dp(c,3),stroke);
        return new InsetDrawable(shape,gutter,dp(c,2),gutter,dp(c,2));
    }
    private Drawable state(int color,int r,int gutter){
        StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},cell(raised,r,ink,gutter));
        states.addState(new int[]{android.R.attr.state_selected},cell(raised,r,0,gutter));
        states.addState(new int[]{},cell(color,r,0,gutter));
        return new RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink,36)),states,cell(Color.WHITE,r,0,gutter));
    }
    public void pressable(View view) {
        boolean icon=view instanceof ImageButton;
        int left=view.getPaddingLeft(),top=view.getPaddingTop(),right=view.getPaddingRight(),bottom=view.getPaddingBottom();
        view.setBackground(state(icon?Color.TRANSPARENT:card,icon?dp(c,24):radius,dp(c,2)));
        view.setPadding(left,top,right,bottom);
        view.setFocusable(true);
        motion(view,false);
    }
    public void entrance(View body,TextView title){
        FlowDesign.type(title,21);
        title.setTextColor(ink);
        FlowDesign.enter(body,8);
    }
    static FlowSurface settingsPage(androidx.appcompat.app.AppCompatActivity a,int layout) {
        FlowSurface ui=new FlowSurface(a);
        LinearLayout page=new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setFitsSystemWindows(true);
        page.setBackground(ui.backdrop());
        com.google.android.material.appbar.MaterialToolbar toolbar=new com.google.android.material.appbar.MaterialToolbar(a);
        toolbar.setTitleTextColor(ui.ink);
        toolbar.setNavigationIconTint(ui.ink);
        page.addView(toolbar,-1,-2);
        View body=a.getLayoutInflater().inflate(layout,page,false);
        body.setFitsSystemWindows(false);
        page.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        a.setContentView(page);
        a.setSupportActionBar(toolbar);
        FlowDesign.enter(body,8);
        return ui;
    }
    void orderRow(View row) {
        android.content.res.Configuration config=c.getResources().getConfiguration();
        if(config.screenWidthDp<390 || config.fontScale>1.25f) {
            LinearLayout group=(LinearLayout)row;
            LinearLayout labels=new LinearLayout(c), actions=new LinearLayout(c);
            labels.setGravity(Gravity.CENTER_VERTICAL);
            actions.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            while(group.getChildCount()>0) {
                View child=group.getChildAt(0);
                group.removeViewAt(0);
                int id=child.getId();
                boolean control=id==R.id.row_up || id==R.id.row_down || id==R.id.row_shown;
                (control?actions:labels).addView(child);
            }
            group.setOrientation(LinearLayout.VERTICAL);
            group.addView(labels,-1,-2);
            group.addView(actions,-1,-2);
        }
        row.setBackground(cell(card,radius,0,dp(c,6)));
        row.setPadding(dp(c,16),dp(c,10),dp(c,10),dp(c,10));
        TextView title=row.findViewById(R.id.row_name);
        TextView note=row.findViewById(R.id.row_note);
        title.setTextColor(labels(ink));
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        note.setTextColor(labels(muted));
        for(int id:new int[]{R.id.row_up,R.id.row_down}) {
            ImageButton arrow=row.findViewById(id);
            pressable(arrow);
            arrow.setImageTintList(labels(ink));
        }
    }
    static void motion(View v,boolean main){
        if(!FlowDesign.motion(v.getContext())) { v.setStateListAnimator(null);return; }
        StateListAnimator states=new StateListAnimator();
        for(int i=0;i<3;i++){
            float scale=i==0?(main?.89f:.97f):i==1&&main?1.045f:1f;
            AnimatorSet pair=new AnimatorSet();
            pair.playTogether(ObjectAnimator.ofFloat(v,View.SCALE_X,scale),ObjectAnimator.ofFloat(v,View.SCALE_Y,scale));
            pair.setInterpolator(new PathInterpolator(.2f,0,0,1));
            pair.setDuration(i==0?150:210);
            states.addState(i==0?new int[]{android.R.attr.state_pressed}:i==1?
                    new int[]{android.R.attr.state_focused}:new int[]{},pair);
        }
        v.setStateListAnimator(states);
    }
    void home(HomeActivity a) {
        View root=a.findViewById(R.id.home_root);
        root.setBackground(backdrop());
        TextView title=a.findViewById(R.id.home_title);
        FlowDesign.type(title,24);
        title.setTextColor(ink);
        MaterialButton hub=a.findViewById(R.id.flow_library);
        hub.setCornerRadius(radius);
        hub.setIconSize(dp(a,26));
        hub.setIconGravity(MaterialButton.ICON_GRAVITY_START);
        hub.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        int fill=FlowDesign.blendSurface(card,accent,.27f);
        hub.setBackgroundTintList(ColorStateList.valueOf(fill));
        hub.setTextColor(FlowDesign.on(fill));
        hub.setIconTint(ColorStateList.valueOf(FlowDesign.on(fill)));
        hub.setStrokeColor(new ColorStateList(new int[][]{{android.R.attr.state_focused},{}},new int[]{ink,Color.TRANSPARENT}));
        hub.setStrokeWidth(dp(a,2));
        hub.setMinHeight(dp(a,60));
        motion(hub,false);
        for(int id:new int[]{R.id.home_more,R.id.home_sort_button,R.id.home_servers,R.id.home_network_button,
                R.id.home_settings_button,R.id.home_view_button,R.id.home_search_button,R.id.home_up}){
            ImageButton button=a.findViewById(id);
            button.setBackground(state(Color.TRANSPARENT,dp(a,24),dp(a,2)));
            button.setImageTintList(ColorStateList.valueOf(ink));
            motion(button,false);
        }
        FlowDesign.enter(root,6);
    }
    View item(View v,boolean tile){
        View target=v.findViewById(R.id.folder_body);
        if(target==null)target=v;
        int start=target.getPaddingStart(),top=target.getPaddingTop(),end=target.getPaddingEnd(),bottom=target.getPaddingBottom();
        target.setBackground(state(card,radius,dp(c,tile?0:6)));
        target.setPaddingRelative(start,top,end,bottom);
        target.setMinimumHeight(Math.max(target.getMinimumHeight(),dp(c,56)));
        if(tile)target.setClipToOutline(true);
        motion(target,false);
        for(int id:new int[]{R.id.video_name,R.id.folder_name,R.id.tile_name,R.id.folder_meta,R.id.video_meta,R.id.tile_meta}){
            TextView label=v.findViewById(id);
            if(label==null)continue;
            boolean meta=id==R.id.folder_meta||id==R.id.video_meta||id==R.id.tile_meta;
            label.setTextColor(meta?muted:ink);
            if(!meta)label.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        }
        return v;
    }
    void preferences(RecyclerView list){
        list.setClipToPadding(false);
        list.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        RecyclerView.OnChildAttachStateChangeListener listener=new RecyclerView.OnChildAttachStateChangeListener(){
            @Override public void onChildViewAttachedToWindow(View row) {
                TextView title=row.findViewById(android.R.id.title);
                if (title==null)return;
                if(!row.isClickable()&&!row.isFocusable()){
                    if(row.isEnabled())title.setTextColor(ink);
                    return;
                }
                int l=row.getPaddingLeft(),r=row.getPaddingRight();
                int t=Math.max(dp(c,10),row.getPaddingTop()),b=Math.max(dp(c,10),row.getPaddingBottom());
                row.setBackground(state(card,radius,dp(c,8)));
                row.setPadding(Math.max(l,dp(c,20)),t,Math.max(r,dp(c,20)),b);
                row.setMinimumHeight(Math.max(row.getMinimumHeight(),dp(c,62)));
                title.setSingleLine(false);
                title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
                title.setTextColor(labels(ink));
                TextView summary=row.findViewById(android.R.id.summary);
                if(summary!=null)summary.setTextColor(labels(muted));
                motion(row,false);
            }
            @Override public void onChildViewDetachedFromWindow(View row){}
        };
        list.addOnChildAttachStateChangeListener(listener);
        for(int i=0;i<list.getChildCount();i++)listener.onChildViewAttachedToWindow(list.getChildAt(i));
        FlowDesign.enter(list,7);
    }
    ColorStateList labels(int color){
        return new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},
                new int[]{ColorUtils.setAlphaComponent(color,142),color});
    }
}
