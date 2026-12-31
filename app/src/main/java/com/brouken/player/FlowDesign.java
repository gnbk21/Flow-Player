package com.brouken.player;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.*;
import android.view.animation.PathInterpolator;
import android.widget.*;
import androidx.core.graphics.ColorUtils;
import com.google.android.material.button.MaterialButton;

/** Shared geometry, contrast and short, cancellable transitions for companion screens. */
final class FlowDesign {
    static int dp(Context c, int units) {
        return Math.round(c.getResources().getDisplayMetrics().density * units);
    }
    // AndroidX truncates the interpolated alpha. Even two opaque inputs can yield
    // 254 (e.g. at 0.04f). Only use this for solid theme colors, never overlays.
    static int blendSurface(int from, int to, float ratio) {
        return ColorUtils.setAlphaComponent(ColorUtils.blendARGB(from, to, ratio), 255);
    }

    static int on(int color) {
        // Contrast requires an opaque background, including for imported swatches.
        int opaque = ColorUtils.setAlphaComponent(color, 255);
        return ColorUtils.calculateContrast(Color.BLACK, opaque) >= 4.5 ? Color.BLACK : Color.WHITE;
    }
    static boolean motion(Context c) {
        return Build.VERSION.SDK_INT >= 26 && ValueAnimator.areAnimatorsEnabled()
            && !c.getSharedPreferences("flow_hub",0).getBoolean("reduce_motion", false);
    }
    static void enter(View v, int offset) {
        if (!motion(v.getContext())) return;
        v.animate().cancel();
        v.setTranslationY(dp(v.getContext(),offset));
        v.setAlpha(.4f);
        v.animate().translationY(0).alpha(1).setDuration(205)
            .setInterpolator(new PathInterpolator(.2f,0,0,1)).start();
    }
    static void type(TextView label, int size) {
        label.setTextSize(size);
        label.setTypeface(Typeface.create(size >= 16 ? "sans-serif-medium" : "sans-serif",Typeface.NORMAL));
        if (size >= 19) label.setLetterSpacing(-.028f);
        if (size >= 24) androidx.core.view.ViewCompat.setAccessibilityHeading(label,true);
    }
    static GradientDrawable tile(int color, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radius);
        return shape;
    }
    static MaterialButton action(Context c, int fill, int radius, boolean large) {
        MaterialButton b = new MaterialButton(c);
        int text = on(fill);
        b.setTextColor(text);
        b.setIconTint(ColorStateList.valueOf(text));
        b.setRippleColor(ColorStateList.valueOf(ColorUtils.setAlphaComponent(text,40)));
        b.setBackgroundTintList(ColorStateList.valueOf(fill));
        b.setInsetTop(0);
        b.setInsetBottom(0);
        b.setCornerRadius(radius);
        b.setStrokeColor(new ColorStateList(new int[][]{{android.R.attr.state_focused},{}},
            new int[]{text,Color.TRANSPARENT}));
        b.setStrokeWidth(dp(c,2));
        b.setAllCaps(false);
        b.setLetterSpacing(0);
        b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        b.setPaddingRelative(dp(c,16),dp(c,large?17:12),dp(c,16),dp(c,large?17:12));
        b.setMinHeight(dp(c,large?60:50));
        b.setMinWidth(dp(c,48));
        b.setTextSize(large ? 18 : 16);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        // Animate the pressed state for touch, keyboard and TV remote activation alike.
        if (motion(c)) {
            android.animation.StateListAnimator states = new android.animation.StateListAnimator();
            for (boolean pressed : new boolean[]{true, false}) {
                float scale = pressed ? .973f : 1f;
                android.animation.AnimatorSet pair = new android.animation.AnimatorSet();
                pair.playTogether(android.animation.ObjectAnimator.ofFloat(b, View.SCALE_X, scale),
                        android.animation.ObjectAnimator.ofFloat(b, View.SCALE_Y, scale));
                pair.setDuration(pressed ? 150 : 205);
                pair.setInterpolator(new PathInterpolator(.2f,0,0,1));
                states.addState(pressed ? new int[]{android.R.attr.state_pressed} : new int[]{}, pair);
            }
            b.setStateListAnimator(states);
        } else b.setStateListAnimator(null);
        return b;
    }
    static final class Wave extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        final int seed;
        Shader gradient;
        Wave(Context c,int color) { super(c); seed=color; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight) {
            if (width<1 || height<1) return;
            gradient = new LinearGradient(0,0,width,height,seed,
                FlowDesign.blendSurface(seed,0xff8872ff,.55f), Shader.TileMode.CLAMP);
            path.reset();
            for(int i=0;i<=240;i++) {
                double a=Math.PI*i/120, r=height*(.414+.058*Math.sin(10*a));
                float x=(float)(width*.5+r*Math.cos(a)),y=(float)(height*.5+r*Math.sin(a));
                if(i==0) path.moveTo(x,y); else path.lineTo(x,y);
            }
            path.close();
        }
        @Override protected void onDraw(Canvas canvas) {
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(gradient);
            canvas.drawPath(path,paint);
            int h=getHeight();
            paint.setShader(null);
            paint.setColor(on(seed));
            paint.setStrokeWidth(h*.035f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStyle(Paint.Style.STROKE);
            for(int n=-1;n<=1;n++) {
                float x=getWidth()*.5f,y=h*(.5f+.09f*n);
                canvas.drawLine(x-h*.13f,y+h*.02f,x-h*.05f,y-h*.02f,paint);
                canvas.drawLine(x-h*.05f,y-h*.02f,x+h*.05f,y+h*.02f,paint);
                canvas.drawLine(x+h*.05f,y+h*.02f,x+h*.13f,y-h*.02f,paint);
            }
        }
    }
}
