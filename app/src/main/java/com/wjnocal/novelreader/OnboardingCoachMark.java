package com.wjnocal.novelreader;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.wjnocal.novelreader.OnboardingManager.Step;

import static com.wjnocal.novelreader.Ink.*;

/** The cutout is visual only. Even a tap inside it must not execute the highlighted action. */
public final class OnboardingCoachMark extends FrameLayout {
    private View target;
    private final ViewGroup card;
    private final ScrollView explanation;
    private final boolean pinnedActions;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shade = new Path();
    private final RectF hole = new RectF();
    private final Rect bounds = new Rect();
    private final int[] origin = new int[2];
    private final ViewTreeObserver.OnPreDrawListener track = this::position;
    private OnBackPressedCallback back;
    private ViewGroup behind;
    private int accessibility, focusability;
    private Runnable refresh;
    private boolean closed,completed;

    View highlightedView() { return target; }

    public static boolean visible(AppCompatActivity host) {
        ViewGroup root = host.findViewById(android.R.id.content);
        return root.getChildAt(root.getChildCount() - 1) instanceof OnboardingCoachMark;
    }

    public static void show(AppCompatActivity host, Step step, View target, Runnable refresh) {
        if (host.isFinishing() || host.isDestroyed() || visible(host)) return;
        ViewGroup root = host.findViewById(android.R.id.content);
        OnboardingCoachMark mark = new OnboardingCoachMark(host, root, step, target, refresh,null);
        root.addView(mark, new ViewGroup.LayoutParams(-1, -1));
        mark.getViewTreeObserver().addOnPreDrawListener(mark.track);
        ViewCompat.requestApplyInsets(mark);
    }

    static final class Slide {
        final String section,title,body,next;
        final int index,total;
        final Runnable back,forward,skip;
        Slide(String section,String title,String body,String next,int index,int total,Runnable back,Runnable forward,Runnable skip){
            this.section=section;this.title=title;this.body=body;this.next=next;
            this.index=index;this.total=total;this.back=back;this.forward=forward;this.skip=skip;
        }
    }

    static void showSlide(AppCompatActivity host,View target,Slide slide) {
        if(host.isFinishing()||host.isDestroyed()||visible(host))return;
        ViewGroup root=host.findViewById(android.R.id.content);
        OnboardingCoachMark mark=new OnboardingCoachMark(host,root,null,target,null,slide);
        root.addView(mark,new ViewGroup.LayoutParams(-1,-1));
        mark.getViewTreeObserver().addOnPreDrawListener(mark.track);
        ViewCompat.requestApplyInsets(mark);
    }

    private void act(Runnable action) {
        if(closed)return;
        closed=true;
        ((ViewGroup)getParent()).removeView(this);
        action.run();
    }

    public OnboardingCoachMark(android.content.Context context) {
        super(context);
        setClickable(true);
        setWillNotDraw(false);
        setFocusableInTouchMode(true);
        ViewCompat.setOnApplyWindowInsetsListener(this, (view, insets) -> {
            androidx.core.graphics.Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        pinnedActions = TabletLayout.enabled(context)
                || context.getResources().getConfiguration().screenHeightDp < 520;
        explanation = new ScrollView(context);
        explanation.setVerticalScrollBarEnabled(false);
        if (pinnedActions) {
            card = column(context);
            // The explanation may shrink, but the navigation buttons must stay on screen.
            card.addView(explanation, new LinearLayout.LayoutParams(-1, -2, 1));
        } else {
            card = explanation;
        }
        card.setBackground(Ink.card(context,24));
        card.setClipToOutline(true);
        card.setElevation(dp(context,6));
        addView(card);
    }

    private OnboardingCoachMark(AppCompatActivity host, ViewGroup root, Step step, View target, Runnable refresh,Slide slide) {
        this(host);
        this.target = target;
        this.refresh = refresh;
        behind = (ViewGroup) root.getChildAt(0);
        accessibility = behind.getImportantForAccessibility();
        behind.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        focusability = behind.getDescendantFocusability();
        behind.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        Runnable cancel=()->{
            if(slide==null)advance(null,false);
            else act(slide.skip);
        };
        back = new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { cancel.run(); }
        };
        host.getOnBackPressedDispatcher().addCallback(host, back);
        boolean welcome = slide==null && step.welcome();
        boolean later = OnboardingManager.deferredReader(host) != null;
        int start = slide!=null?0:welcome ? 0 : step.reader() ? Step.MENU.ordinal() : Step.DISCOVER.ordinal();
        int end = slide!=null?slide.total:welcome ? Step.DISCOVER.ordinal() : step.reader() ? Step.SETTINGS.ordinal()+1 : Step.MENU.ordinal();
        int index = slide!=null?slide.index:step.ordinal()-start;
        String count = end==0?"":step == Step.EMPTY ? "最后一步" : (index+1) + " / " + (end-start);
        String section = slide!=null?slide.section:welcome ? "初识 Zeroria" : step.reader() ? "阅读操作" : "操作引导";

        LinearLayout panel = column(host);
        pad(panel, 20, 18, 20, pinnedActions ? 0 : 16);
        explanation.addView(panel);
        LinearLayout head = row(host);
        TextView label = text(host, section, 13, ACCENT, true);
        if (welcome) {
            label.setCompoundDrawables(icon(host, step.icon, ACCENT, 20), null, null, null);
            label.setCompoundDrawablePadding(dp(host, 8));
        }
        head.addView(label, flex());
        head.addView(text(host, count, 13, MUTED, true));
        panel.addView(head);
        if(slide!=null && end==0)panel.addView(ComicTutorial.illustration(host),size(host,-1,96));
        if (end>start && step!=Step.EMPTY) {
            LinearLayout meter = row(host);
            pad(meter, 0, pinnedActions ? 10 : 16, 0, 4);
            for (int i=0; i<end-start; i++) {
                View segment = new View(host);
                segment.setBackground(shape(host, i<=index ? ACCENT : LINE, 2));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(host, 4), 1);
                if (i>0) p.leftMargin = dp(host, 5);
                meter.addView(segment, p);
            }
            panel.addView(meter);
        }
        String title=slide!=null?slide.title:step.title;
        TextView heading = text(host, title, welcome ? 26 : 21, TEXT, true);
        pad(heading, 0, 10, 0, 6);
        ViewCompat.setAccessibilityHeading(heading, true);
        panel.addView(heading);
        TextView body = text(host, slide!=null?slide.body:step.body, 15, TEXT, false);
        body.setLineSpacing(dp(host, 4), 1);
        pad(body, 0, 0, 0, pinnedActions ? 8 : 16);
        panel.addView(body);
        TextView skip = action(host, "跳过", false, v -> cancel.run());
        skip.setBackground(null);
        skip.setTextColor(MUTED);
        pad(skip, 0, 8, 0, 8);
        skip.setMinHeight(dp(host,48));
        skip.setMinWidth(dp(host,48));
        TextView prev=null;
        if (slide!=null?slide.back!=null:welcome && index>0) {
            prev = action(host, "上一步", false, v -> {
                if(slide!=null)act(slide.back);
                else advance(Step.values()[index-1],false);
            });
            pad(prev,6,8,6,8);
        }
        boolean last = step == Step.SETTINGS || step == Step.EMPTY;
        TextView next = action(host, slide!=null?slide.next:last ? "完成" : "下一步", true, v -> {
            if(slide!=null){act(slide.forward);return;}
            completed=last;
            if (step == Step.EMPTY) advance(Step.MENU, true);
            else advance(last ? null : Step.values()[step.ordinal()+1], later && !last);
        });
        pad(next,6,8,6,8);
        LinearLayout buttons = prev == null ? actionRow(skip, next) : actionRow(skip, prev, next);
        if (pinnedActions) {
            pad(buttons, 20, 4, 20, 14);
            card.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        } else {
            panel.addView(buttons);
        }
        ViewCompat.setAccessibilityPaneTitle(this, title);
        reveal(card);
    }

    private void advance(Step step, boolean deferred) {
        if (closed) return;
        closed = true;
        if(step==null && !completed)new ComicGuideProgress(getContext()).baseSkipped();
        OnboardingManager.save(getContext(), step, deferred);
        ((ViewGroup)getParent()).removeView(this);
        refresh.run();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        requestFocus();
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(track);
        if (back != null) back.remove();
        if (behind != null) {
            behind.setImportantForAccessibility(accessibility);
            behind.setDescendantFocusability(focusability);
        }
        super.onDetachedFromWindow();
    }

    // Layout, page transitions and ScrollView offsets can change after the first frame.
    private boolean position() {
        int gap = dp(getContext(), 16);
        int left = getPaddingLeft()+gap, right = getWidth()-getPaddingRight()-gap;
        int top = getPaddingTop()+gap, bottom = getHeight()-getPaddingBottom()-gap;
        if (right <= left || bottom <= top) return true;
        hole.setEmpty();
        if(target!=null&&!target.isAttachedToWindow()&&"comicGuideTab".equals(target.getTag()))
            target=behind.findViewWithTag("comicGuideTab");
        if (target != null && target.isShown() && target.getHeight()>0) {
            if (!target.getGlobalVisibleRect(bounds) || bounds.height()<target.getHeight()) {
                target.requestRectangleOnScreen(new Rect(0,0,target.getWidth(),target.getHeight()), true);
            }
            if (target.getGlobalVisibleRect(bounds)) {
                getLocationInWindow(origin);
                bounds.offset(-origin[0], -origin[1]);
                hole.set(bounds);
                hole.inset(-dp(getContext(), 4), -dp(getContext(), 4));
                hole.intersect(3, 3, getWidth()-3, getHeight()-3);
            }
        }
        boolean shortWindow = pinnedActions && bottom - top < dp(getContext(), 600);
        int width = Math.min(right-left, dp(getContext(), shortWindow ? 496 : 420));
        int x = (left+right-width)/2;
        int above = (int)hole.top-gap-top;
        int below = bottom-(int)hole.bottom-gap;
        int room = hole.isEmpty() ? bottom-top : Math.max(above, below);
        int before = (int) hole.left - gap - left;
        int after = right - gap - (int) hole.right;
        boolean beside = !hole.isEmpty() && room < dp(getContext(), 270)
                && Math.max(before, after) >= dp(getContext(), 320);
        if (beside) {
            width = Math.min(width, Math.max(before, after));
            x = before > after ? (int) hole.left - gap - width : (int) hole.right + gap;
            room = bottom - top;
        }
        card.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(1, room), MeasureSpec.AT_MOST));
        int h = card.getMeasuredHeight();
        int y = hole.isEmpty() || beside ? (top+bottom-h)/2 : above>below ?
                (int)hole.top-gap-h : (int)hole.bottom+gap;
        card.layout(x,y,x+width,y+h);
        if (!lastHole.equals(hole)) {
            lastHole.set(hole);
            invalidate();
        }
        return true;
    }

    private final RectF lastHole = new RectF();

    @Override protected void onDraw(Canvas canvas) {
        shade.reset();
        shade.setFillType(Path.FillType.EVEN_ODD);
        shade.addRect(0,0,getWidth(),getHeight(), Path.Direction.CW);
        int radius = dp(getContext(), 18);
        if (!hole.isEmpty()) shade.addRoundRect(hole, radius, radius, Path.Direction.CW);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xAA10131C);
        canvas.drawPath(shade, paint);
        if (!hole.isEmpty()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(getContext(), 2));
            paint.setColor(WHITE);
            canvas.drawRoundRect(hole, radius, radius, paint);
        }
    }
}
