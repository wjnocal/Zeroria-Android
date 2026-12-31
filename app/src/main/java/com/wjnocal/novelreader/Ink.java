package com.wjnocal.novelreader;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import androidx.core.graphics.PathParser;
import androidx.core.view.*;
import java.util.*;

public final class Ink {
    // App chrome and reading paper are deliberately separate preferences.
    public static int PAPER, SURFACE, TEXT, MUTED, LINE, ACCENT, FILL, SOFT, PANEL, PANEL_CONTROL, LIGHT_ACCENT;
    public static final int SEAL=0xffbc4d38, WHITE=0xffffffff;
    private static boolean dark;
    private static final String[] TITLES={"跟随系统","墨灰","海蓝","靛紫","玫瑰","陶土"};
    private static final int[] COLORS={0xff4466a1,0xff4e5361,0xff245fae,0xff7051ae,0xffa03366,0xff994928};
    private static final String THEME="ui_palette";

    private static int selected(Context c) {
        int n=c.getSharedPreferences(THEME,0).getInt("choice",0);
        return n>=0 && n<TITLES.length?n:0;
    }

    private static int seed(Context c,int index) {
        if(index!=0)return COLORS[index];
        if(android.os.Build.VERSION.SDK_INT>=31)
            return c.getColor(android.R.color.system_accent1_600);
        android.util.TypedValue value=new android.util.TypedValue();
        android.content.res.Resources.Theme system=c.getResources().newTheme();
        system.applyStyle(android.R.style.Theme_DeviceDefault_Light,false);
        if(system.resolveAttribute(android.R.attr.colorAccent,value,true)){
            if(value.resourceId!=0)return c.getColor(value.resourceId);
            if(value.type>=android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
                    value.type<=android.util.TypedValue.TYPE_LAST_COLOR_INT)return value.data;
        }
        return COLORS[0];
    }

    private static int mix(int from,int to,float amount){
        // Palette entries are opaque. Floating-point truncation in blendARGB can produce alpha 254.
        return androidx.core.graphics.ColorUtils.blendARGB(from,to,amount) | 0xff000000;
    }
    private static int readable(int color,int surface, int end){
        for(int i=0;i<18 && androidx.core.graphics.ColorUtils.calculateContrast(color,surface)<4.6;i++)
            color=mix(color,end,.09f);
        return color;
    }

    public static void configure(Context c) {
        dark=(c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                ==android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int base=seed(c,selected(c))|0xff000000;
        PAPER=mix(dark?0xff111215:0xfffafaf9,base,dark?.025f:.026f);
        SURFACE=dark?mix(0xff202126,base,.035f):WHITE;
        TEXT=dark?0xfff4f4f6:0xff202027;
        MUTED=dark?0xffb9b9c3:0xff64646d;
        LINE=mix(SURFACE,TEXT,dark?.13f:.095f);
        FILL=readable(base,WHITE,Color.BLACK);
        LIGHT_ACCENT=mix(base,WHITE,.72f);
        SOFT=mix(SURFACE,base,dark?.23f:.105f);
        ACCENT=readable(dark?LIGHT_ACCENT:base,SOFT,dark?WHITE:Color.BLACK);
        PANEL=mix(0xff1b1b1f,FILL,.28f);
        PANEL_CONTROL=mix(PANEL,WHITE,.15f);
    }

    static String choiceName(Context c){ return TITLES[selected(c)]; }
    static void chooseTheme(Activity host) {
        LinearLayout box=column(host);pad(box,18,16,18,12);
        Dialog dialog=sheet(host,box);
        box.addView(text(host,"界面颜色",23,TEXT,true));
        TextView hint=text(host,"浅色与深色随系统切换，阅读纸张单独设置。",14,MUTED,false);
        pad(hint,0,6,0,16);box.addView(hint);
        int chosen=selected(host);
        for(int i=0;i<TITLES.length;i+=3) {
            LinearLayout line=row(host);box.addView(line);
            for(int j=i;j<i+3;j++){
                final int index=j;
                LinearLayout item=column(host);item.setGravity(Gravity.CENTER);pad(item,0,10,0,10);
                int fill=readable(seed(host,j)|0xff000000,WHITE,Color.BLACK);
                TextView swatch=text(host,j==chosen?"✓":"",22,WHITE,true);
                swatch.setGravity(Gravity.CENTER);swatch.setBackground(shape(host,fill,24));
                item.addView(swatch,size(host,46,46));
                TextView name=text(host,TITLES[j],14,TEXT,j==chosen);
                pad(name,0,7,0,0);item.addView(name);
                item.setSelected(j==chosen);item.setContentDescription(TITLES[j]);
                item.setOnClickListener(v->{
                    dialog.dismiss();
                    if(index==chosen)return;
                    host.getSharedPreferences(THEME,0).edit().putInt("choice",index).apply();
                    configure(host);
                    host.recreate();
                });
                ripple(item);line.addView(item,flex());
            }
        }
        box.addView(action(host,"关闭",false,v->dialog.dismiss()));
        dialog.show();
    }

    private Ink() {}
    public static int dp(Context c, float d) {return Math.round(d*c.getResources().getDisplayMetrics().density);}
    public static GradientDrawable shape(Context c, int color, float radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color); bg.setCornerRadius(dp(c,radius));
        return bg;
    }
    public static void pad(View v,int l,int t,int r,int b) {
        Context c=v.getContext(); v.setPadding(dp(c,l),dp(c,t),dp(c,r),dp(c,b));
    }
    public static LinearLayout row(Context c) {
        LinearLayout v=new LinearLayout(c); v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    public static LinearLayout column(Context c) {
        LinearLayout v=new LinearLayout(c);v.setOrientation(LinearLayout.VERTICAL);return v;
    }
    public static LinearLayout.LayoutParams size(Context c,int w,int h) {
        return new LinearLayout.LayoutParams(w>0?dp(c,w):w,h>0?dp(c,h):h);
    }
    public static LinearLayout.LayoutParams spacer() {return new LinearLayout.LayoutParams(0,1,1);}
    public static LinearLayout.LayoutParams flex() {return new LinearLayout.LayoutParams(0,-2,1);}
    public static TextView text(Context c,String value,int sp,int color,boolean bold) {
        TextView v=new TextView(c);v.setText(value);v.setTextSize(sp);v.setTextColor(color);
        if(bold)v.setTypeface(sp>=22?Typeface.SERIF:Typeface.DEFAULT,Typeface.BOLD);
        if (sp>=22 && bold) ViewCompat.setAccessibilityHeading(v,true);
        v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    public static GradientDrawable card(Context c, int radius) {
        GradientDrawable bg=shape(c,SURFACE,radius);
        bg.setStroke(Math.max(1,dp(c,.65f)),LINE);
        return bg;
    }

    public static int danger() { return dark ? 0xffffaaa0 : 0xffab322a; }

    public static boolean motionEnabled(Context c) {
        if (android.os.Build.VERSION.SDK_INT>=26) return android.animation.ValueAnimator.areAnimatorsEnabled();
        return android.provider.Settings.Global.getFloat(c.getContentResolver(),
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f)>0f;
    }

    public static void reveal(View view) {
        view.animate().cancel();
        if (!motionEnabled(view.getContext())) {
            view.setAlpha(1f);
            view.setTranslationY(0);
            return;
        }
        boolean tablet = TabletLayout.enabled(view.getContext());
        view.setAlpha(tablet ? .65f : .35f);
        view.setTranslationY(dp(view.getContext(), tablet ? 5 : 8));
        view.animate().alpha(1f).translationY(0).setStartDelay(0).setDuration(tablet ? 220 : 190)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
    }

    public static TextView action(Context c,String value,boolean primary,View.OnClickListener listener){
        TextView v=text(c,value,15,primary?WHITE:ACCENT,true);
        styleAction(v,primary);
        v.setOnClickListener(listener);
        return v;
    }

    static void styleAction(TextView v,boolean primary) {
        Context c=v.getContext();
        v.setGravity(Gravity.CENTER);
        v.setTextSize(15);
        v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        v.setTextColor(primary?WHITE:ACCENT);
        pad(v,14,10,14,10);
        v.setMinHeight(dp(c,48));
        v.setMinWidth(dp(c,48));
        v.setBackground(shape(c,primary?FILL:SOFT,14));
        ripple(v,primary?WHITE:ACCENT,14);
    }

    /** Fit the actual translated labels, icons and font metrics, including inside a narrow dialog. */
    public static LinearLayout actionRow(TextView... buttons) {
        if (buttons.length==0) throw new IllegalArgumentException("No actions");
        Context c=buttons[0].getContext();
        LinearLayout row=new LinearLayout(c) {
            private final int gap=dp(c,8);
            @Override protected void onMeasure(int widthSpec,int heightSpec) {
                int available=MeasureSpec.getSize(widthSpec)-getPaddingLeft()-getPaddingRight();
                int widest=0,count=0;
                for (int i=0;i<getChildCount();i++) {
                    TextView b=(TextView)getChildAt(i);
                    if(b.getVisibility()==GONE) continue;
                    int w=(int)Math.ceil(android.text.Layout.getDesiredWidth(b.getText(),b.getPaint()));
                    widest=Math.max(widest,Math.max(b.getMinWidth(),w+b.getCompoundPaddingLeft()+b.getCompoundPaddingRight()));
                    count++;
                }
                boolean stack=MeasureSpec.getMode(widthSpec)!=MeasureSpec.UNSPECIFIED &&
                        count>1 && widest*count+gap*(count-1)>available;
                setOrientation(stack?VERTICAL:HORIZONTAL);
                boolean first=true;
                for (int i=0;i<getChildCount();i++) {
                    View b=getChildAt(i);
                    if(b.getVisibility()==GONE) continue;
                    LayoutParams p=(LayoutParams)b.getLayoutParams();
                    p.width=stack?LayoutParams.MATCH_PARENT:0;
                    p.weight=stack?0:1;
                    p.setMarginStart(first||stack?0:gap);
                    p.resolveLayoutDirection(getLayoutDirection());
                    p.topMargin=first||!stack?0:gap;
                    first=false;
                }
                super.onMeasure(widthSpec,heightSpec);
            }
        };
        row.setBaselineAligned(false);
        for(TextView button:buttons)row.addView(button,flex());
        return row;
    }

    public static void ripple(View v) { ripple(v,ACCENT,16); }

    private static void ripple(View v,int color,int radius) {
        int ink=androidx.core.graphics.ColorUtils.setAlphaComponent(color,color==WHITE?62:38);
        v.setForeground(new RippleDrawable(android.content.res.ColorStateList.valueOf(ink),
                null,shape(v.getContext(),WHITE,radius)));
    }

    public static void bars(Activity a) {
        Window w=a.getWindow();
        WindowInsetsControllerCompat ctl=WindowCompat.getInsetsController(w,w.getDecorView());
        ctl.setAppearanceLightStatusBars(!dark);ctl.setAppearanceLightNavigationBars(!dark);
        w.setBackgroundDrawable(new ColorDrawable(PAPER));
    }
    public static void safe(View root) {
        safe(root, null);
    }

    static void safe(View root, java.util.function.Consumer<Boolean> keyboard) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, i) -> {
            androidx.core.graphics.Insets b = i.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            TabletLayout.resizeEditor(v);
            if (keyboard != null) keyboard.accept(i.isVisible(WindowInsetsCompat.Type.ime()));
            return i;
        });
    }
    private static final String[] paths={
        "M4 3 V21 M9 3 V21 M14 4 L20 20 M3 6 H5 M8 17 H10 M15 8 L17 7",
        "M12 2 A10 10 0 1 0 12 22 A10 10 0 1 0 12 2 M16 8 L13 13 L8 16 L11 11 Z",
        "M3 3 H10 V10 H3 Z M14 3 H21 V10 H14 Z M3 14 H10 V21 H3 Z M14 14 H21 V21 H14 Z",
        "M4 20 V13 H7 V20 Z M11 20 V8 H14 V20 Z M18 20 V3 H21 V20 Z",
        "M12 3 A4.5 4.5 0 1 0 12 12 A4.5 4.5 0 1 0 12 3 M4 21 C4 12 20 12 20 21 Z",
        "M10 3 A7 7 0 1 0 10 17 A7 7 0 1 0 10 3 M15 15 L21 21",
        "M12 4 V20 M4 12 H20",
        "M3 12 H4 M11.5 12 H12.5 M20 12 H21",
        "M19 5 L5 19 M5 5 L19 19",
        "M20 10 A8 8 0 1 0 19 17 M20 4 V10 H14",
        "M15 5 L8 12 L15 19",
        "M6 3 H18 Q19 3 19 4 V21 L12 16 L5 21 V4 Q5 3 6 3 Z",
        "M20 10 A8 8 0 1 0 19 16 M20 4 V10 H14",
        "M3 7 H7 M11 7 H21 M3 17 H13 M17 17 H21 M7 7 A2 2 0 1 0 11 7 A2 2 0 1 0 7 7 M13 17 A2 2 0 1 0 17 17 A2 2 0 1 0 13 17",
        "M6 9 L12 15 L18 9",
        "M6 18 L18 6 M7 6 H18 V17",
        "M7 20V4L3 8M7 4L11 8M17 4V20L13 16M17 20L21 16",
        "M4 15V20H20V15M12 3V15L7 10M12 15L17 10",
        "M3 6H10L12 8H21V20H3Z",
        "M4 5H20V11H4ZM4 14H20V20H4ZM7 8H8M7 17H8",
        "M9 5L16 12L9 19",
        "M7 4L20 12L7 20Z",
        "M4 7H20M4 12H20M4 17H20",
        "M4 12L10 18L20 6",
        "M3 5V10H8 M3 10A9 9 0 1 1 5 18 M12 7V12L15 14",
        "M4 21V4H19L16 9L19 14H4",
        "M3 12H21 M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2 M12 2C5 7 5 17 12 22C19 17 19 7 12 2",
        "M4 15V20H20V15 M12 15V3L7 8M12 3L17 8",
        "M3 6H21M9 6V3H15V6M5 6L6 21H18L19 6M10 10V17M14 10V17",
        "M4 4H20V20H4Z M4 16L10 10L15 15L17 13L20 16M15 8H16",
        "M5 3H19V21H5Z M9 8H15M9 12H15M9 16H12",
        "M4 16L16 4Q17 3 18 4L20 6Q21 7 20 8L8 20L3 21ZM14 6L18 10",
        "M9 3H18L17 9L20 14H6L10 9ZM13 14L9 22",
        "M9 5H19V15H9ZM5 9V19H15",
        "M4 5Q8 3 12 6Q16 3 20 5V20Q16 18 12 21Q8 18 4 20ZM12 6V21",
        "M6 6H20M16 2L20 6L16 10 M18 18H4M8 14L4 18L8 22"
    };
    public static Drawable icon(Context c,int n,int color,int d) {
        Path path=PathParser.createPathFromPathData(paths[n]);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(n==7?3.2f:2.1f);
        paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
        Drawable result=new Drawable(){
            public void draw(Canvas canvas){canvas.save();canvas.translate(getBounds().left,getBounds().top);
                canvas.scale(getBounds().width()/24f,getBounds().height()/24f);canvas.drawPath(path,paint);canvas.restore();}
            public void setAlpha(int a){paint.setAlpha(a);}
            public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
            public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        };
        result.setBounds(0,0,dp(c,d),dp(c,d));return result;
    }
    public static void tool(TextView v,int n,String label){
        Context c=v.getContext();v.setText("");v.setContentDescription(label);v.setGravity(Gravity.CENTER);
        v.setBackground(card(c,16));
        v.setCompoundDrawables(null,icon(c,n,TEXT,22),null,null);
        pad(v,0,13,0,0);
        LinearLayout.LayoutParams params=size(c,48,48);
        params.setMarginStart(dp(c,6));
        v.setLayoutParams(params);
        ripple(v);
        ViewCompat.setTooltipText(v,label);
    }
    static final String[] labels={"书架","发现","广场","足迹","我的"};
    public static void navigate(Activity a,int to){
        Intent i;
        if(to==0||to==4)i=new Intent(a,MainActivity.class).putExtra("section",to)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        else if(to==1)i=new Intent(a,OnlineSearchActivity.class);
        else if(to==2)i=new Intent(a,PlazaActivity.class);
        else i=new Intent(a,ReadingStatsActivity.class);
        SelectionMotion.departure(a,i);
        a.startActivity(i);
        if(!(a instanceof MainActivity))a.finish();
        boolean animate=motionEnabled(a);
        a.overridePendingTransition(animate?R.anim.ink_tab_in:0,animate?R.anim.ink_tab_out:0);
    }
    public static void nav(Activity a,LinearLayout bar,int active){
        bar.removeAllViews();
        bar.setElevation(dp(a,2));
        bar.setMinimumHeight(dp(a,66));
        pad(bar,5,5,5,5);
        bar.setGravity(Gravity.CENTER);
        bar.setBaselineAligned(false);
        for(int n=0;n<labels.length;n++){
            final int index=n;
            boolean selected=n==active;
            int color=selected?ACCENT:MUTED;
            TextView tab=text(a,labels[n],12,color,selected);
            tab.setGravity(Gravity.CENTER);
            tab.setSelected(selected);
            tab.setCompoundDrawables(null,icon(a,n,color,22),null,null);
            tab.setCompoundDrawablePadding(dp(a,3));
            tab.setMinHeight(dp(a,54));
            pad(tab,0,6,0,4);
            if(!selected)tab.setOnClickListener(v->navigate(a,index));
            ripple(tab,color,20);
            bar.addView(tab,flex());
        }
        SelectionMotion.navigation(a,bar,active);
    }

    public static LinearLayout screen(Activity a,View body,int active){
        bars(a);
        LinearLayout root=column(a);
        root.setBackgroundColor(PAPER);
        root.setClipToPadding(false);
        safe(root);
        root.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout bar=row(a);
        nav(a,bar,active);
        LinearLayout.LayoutParams p=size(a,-1,-2);
        p.setMargins(dp(a,16),dp(a,6),dp(a,16),dp(a,10));
        root.addView(TabletLayout.center(bar, TabletLayout.NAV_WIDTH),p);
        return root;
    }

    // Native choice lists keep their scrolling, keyboard support and selection semantics.
    public static androidx.appcompat.app.AlertDialog.Builder alert(Context c) {
        return new com.google.android.material.dialog.MaterialAlertDialogBuilder(c) {
            @Override public androidx.appcompat.app.AlertDialog create() {
                androidx.appcompat.app.AlertDialog dialog=super.create();
                Window window=dialog.getWindow();
                if(window!=null) styleWindow(window,false);
                dialog.setOnShowListener(ignored->{
                    for(int id:new int[]{DialogInterface.BUTTON_NEGATIVE,DialogInterface.BUTTON_NEUTRAL,
                            DialogInterface.BUTTON_POSITIVE}){
                        Button b=dialog.getButton(id);
                        if(b==null || b.getVisibility()!=View.VISIBLE)continue;
                        b.setMinHeight(dp(c,48));
                        b.setAllCaps(false);
                        b.setTextColor(ACCENT);
                    }
                    ListView items=dialog.getListView();
                    if(items!=null)items.setSelector(new ColorDrawable(SOFT));
                });
                return dialog;
            }
        }.setBackground(shape(c,SURFACE,DIALOG_RADIUS_DP));
    }

    private static final int DIALOG_RADIUS_DP = 26;

    private static void styleWindow(Window w,boolean bottom){
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(dark?.48f:.32f);
        w.setWindowAnimations(motionEnabled(w.getContext()) ?
                (bottom?R.style.InkSheetMotion:R.style.InkDialogMotion):0);
    }

    private static final int SHEET_GAP_DP=10;

    private static int sheetWidth(Context c,int available) {
        return Math.min(dp(c,560),Math.max(0,available-dp(c,2*SHEET_GAP_DP)));
    }

    public static Dialog floating(Activity a,boolean bottom){
        Dialog dialog=new Dialog(a) {
            @Override protected void onStart() {
                super.onStart();
                // Installing the decor may reset LayoutParams to WRAP_CONTENT on some devices.
                Window w=getWindow();
                int width=a.getResources().getDisplayMetrics().widthPixels;
                WindowManager.LayoutParams lp=w.getAttributes();
                lp.width=bottom?sheetWidth(a,width):Math.min(dp(a,460),width-dp(a,36));
                lp.height=WindowManager.LayoutParams.WRAP_CONTENT;
                lp.gravity=bottom?Gravity.BOTTOM:Gravity.CENTER;
                lp.y=bottom?dp(a,SHEET_GAP_DP):0;
                w.setAttributes(lp);
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                styleWindow(w,bottom);
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        return dialog;
    }

    static LinearLayout dialogFrame(Context c,boolean bottom){
        LinearLayout outer=new LinearLayout(c){
            @Override protected void onMeasure(int width,int height){
                int max=(int)(getResources().getDisplayMetrics().heightPixels*(bottom?.9f:.84f));
                if(MeasureSpec.getMode(height)!=MeasureSpec.UNSPECIFIED)
                    max=Math.min(max,MeasureSpec.getSize(height));
                super.onMeasure(width,MeasureSpec.makeMeasureSpec(max,MeasureSpec.AT_MOST));
            }
        };
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackground(shape(c,bottom?PAPER:SURFACE,DIALOG_RADIUS_DP));
        outer.setClipToOutline(true);
        return outer;
    }

    public static Dialog sheet(Activity a,View body){
        ScrollView scroll=new ScrollView(a);
        scroll.addView(body);
        return sheetFrame(a,scroll);
    }

    /** Show the actual, unopened sheet under the coach mark, including its handle and scroll view. */
    static View previewSheet(Activity host,Dialog sheet) {
        ViewGroup content=sheet.findViewById(android.R.id.content);
        View panel=content.getChildAt(0);
        content.removeView(panel);
        FrameLayout layer=new FrameLayout(host) {
            @Override protected void onMeasure(int width,int height) {
                int available=MeasureSpec.getSize(width)-getPaddingLeft()-getPaddingRight();
                panel.getLayoutParams().width=sheetWidth(host,available);
                super.onMeasure(width,height);
            }
        };
        // This layer is a sibling of the app content. Apply insets once and leave focus to the guide.
        safe(layer);
        layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        layer.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin=dp(host,SHEET_GAP_DP);
        layer.addView(panel,lp);
        ViewGroup root=host.findViewById(android.R.id.content);
        root.addView(layer,new ViewGroup.LayoutParams(-1,-1));
        return layer;
    }

    /** For bodies with their own scrolling content and fixed controls. */
    public static Dialog sheetFrame(Activity a,View body) {
        Dialog dialog=floating(a,true);
        LinearLayout outer=dialogFrame(a,true);
        pad(outer,0,10,0,10);
        View handle=new View(a);
        handle.setBackground(shape(a,mix(SURFACE,MUTED,.45f),2));
        LinearLayout.LayoutParams p=size(a,36,4);
        p.gravity=Gravity.CENTER_HORIZONTAL;
        p.bottomMargin=dp(a,4);
        outer.addView(handle,p);
        outer.addView(body,size(a,-1,-2));
        dialog.setContentView(outer);
        return dialog;
    }

    public static class Prompt {
        final Activity host;String title="",message="",yes="",no="";View extra;
        DialogInterface.OnClickListener positive,negative;DialogInterface.OnCancelListener cancel;
        public Prompt(Activity a){host=a;}
        public Prompt setTitle(String s){title=s;return this;}
        public Prompt setMessage(String s){message=s;return this;}
        public Prompt setView(View v){extra=v;return this;}
        public Prompt setPositiveButton(String s,DialogInterface.OnClickListener l){yes=s;positive=l;return this;}
        public Prompt setNegativeButton(String s,DialogInterface.OnClickListener l){no=s;negative=l;return this;}
        public Prompt setOnCancelListener(DialogInterface.OnCancelListener l){cancel=l;return this;}
        public Dialog create(){
            LinearLayout box=column(host);
            pad(box,20,12,20,10);
            if(!android.text.TextUtils.isEmpty(title))box.addView(text(host,title,22,TEXT,true));
            if(!android.text.TextUtils.isEmpty(message)){
                TextView m=text(host,message,15,MUTED,false);
                m.setLineSpacing(dp(host,5),1);
                pad(m,0,10,0,12);
                box.addView(m);
            }
            if(extra!=null)box.addView(extra);
            Dialog d=sheet(host,box);
            d.setOnCancelListener(cancel);
            TextView ok=action(host,yes,true,v->{d.dismiss();if(positive!=null)positive.onClick(d,-1);});
            TextView back=action(host,no,false,v->{d.dismiss();if(negative!=null)negative.onClick(d,-2);});
            LinearLayout actions=actionRow(back,ok);
            if(no.isEmpty())back.setVisibility(View.GONE);
            if(yes.isEmpty())ok.setVisibility(View.GONE);
            pad(actions,0,10,0,0);
            box.addView(actions);
            return d;
        }
        public void show(){create().show();}
    }
}
