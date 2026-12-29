package com.wjnocal.novelreader;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.ColorUtils;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.DailyReadingEntity;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ReadingStatsActivity extends AppCompatActivity {
    private static final String PREFS_NAME = "reader_stats";
    private static final String KEY_TOTAL_READING_MILLIS = "totalReadingMillis";
    private static final int MODE_DAY = 0;
    private static final int MODE_WEEK = 1;
    private static final int MODE_MONTH = 2;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private AppDatabase database;
    private SharedPreferences prefs;
    private LinearLayout content;
    private LinearLayout chartContainer;
    private final List<DailyReadingEntity> allDaily = new ArrayList<>();
    private int chartMode = MODE_DAY;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        database = AppDatabase.getInstance(this);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        setContentView(Ink.screen(this,TabletLayout.center(createContentView(), TabletLayout.LIST_WIDTH),3));
        hideSystemBars();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadStats();
        hideSystemBars();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemBars();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdown();
    }

    private ScrollView createContentView() {
        ScrollView scrollView = new ScrollView(this);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setFillViewport(true);
        scrollView.setBackgroundColor(Ink.PAPER);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        Ink.pad(content, 18, 14, 18, 24);
        scrollView.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        return scrollView;
    }

    private void loadStats() {
        content.removeAllViews();
        addHeader();
        addLoading();
        executor.execute(() -> {
            List<DailyReadingEntity> recent = database.dailyReadingDao().getRecent(7);
            List<DailyReadingEntity> all = database.dailyReadingDao().getAll();
            int finished = database.bookDao().countFinished();
            int reading = database.bookDao().countReading();
            long totalMillis = prefs.getLong(KEY_TOTAL_READING_MILLIS, 0L);
            List<com.wjnocal.novelreader.data.BookEntity> books=database.bookDao().getAll();
            runOnUiThread(() -> {if(!isDestroyed())renderStats(recent, all, finished, reading, totalMillis, books);});
        });
    }

    private void renderStats(List<DailyReadingEntity> recent, List<DailyReadingEntity> all, int finished, int reading, long totalMillis, List<com.wjnocal.novelreader.data.BookEntity> books) {
        allDaily.clear();
        allDaily.addAll(all);
        content.removeAllViews();
        addHeader();

        LinearLayout summary = Ink.column(this);
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Ink.FILL, ColorUtils.blendARGB(Ink.FILL, Ink.PANEL, .48f)});
        background.setCornerRadius(dp(22));
        summary.setBackground(background);
        Ink.pad(summary, 18, 18, 18, 18);
        LinearLayout.LayoutParams summaryParams = Ink.size(this,-1,-2);
        summaryParams.setMargins(0,dp(12),0,dp(16));
        content.addView(summary,summaryParams);

        long today=getTodayMillis(recent);
        int goal=prefs.getInt("dailyGoalMinutes",30);
        boolean compact = getResources().getConfiguration().fontScale > 1.2f
                || getResources().getConfiguration().screenWidthDp < 350;
        LinearLayout hero=Ink.row(this);
        LinearLayout details=Ink.column(this);
        details.addView(Ink.text(this,"今日阅读",15,Ink.WHITE,true));
        boolean stackTarget = compact || today >= 60000000L;
        LinearLayout duration = stackTarget ? Ink.column(this) : Ink.row(this);
        duration.setGravity(android.view.Gravity.BOTTOM);
        duration.addView(Ink.text(this,ReadingDuration.minutes(today),36,Ink.WHITE,true));
        TextView target = Ink.text(this,goal > 0 ? (stackTarget ? "目标 " : "/ ") + goal + " 分钟" : "分钟",14,Ink.WHITE,false);
        Ink.pad(target,stackTarget ? 0 : 6,0,0,stackTarget ? 0 : 4);
        duration.addView(target);
        details.addView(duration);
        hero.addView(details,Ink.flex());
        if (goal > 0) {
            float fraction = Math.min(1f,today/(60000f*goal));
            String percent = ReadingDuration.percent(today, goal) + "%";
            View dial = new View(this) {
                private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
                private final RectF frame = new RectF();
                @Override protected void onDraw(Canvas canvas) {
                    pen.setStyle(Paint.Style.STROKE);
                    pen.setStrokeWidth(dp(6));
                    pen.setStrokeCap(Paint.Cap.ROUND);
                    frame.set(dp(5),dp(5),getWidth()-dp(5),getHeight()-dp(5));
                    pen.setColor(0x35ffffff);
                    canvas.drawOval(frame,pen);
                    pen.setColor(Ink.WHITE);
                    canvas.drawArc(frame,-90,360*fraction,false,pen);
                    pen.setStyle(Paint.Style.FILL);
                    pen.setTextSize(dp(14));
                    pen.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(percent,frame.centerX(),frame.centerY()-(pen.ascent()+pen.descent())/2,pen);
                }
            };
            dial.setContentDescription("今日目标已完成 " + percent);
            hero.addView(dial,Ink.size(this,72,72));
        }
        summary.addView(hero);
        View divider = new View(this);
        divider.setBackgroundColor(0x3affffff);
        LinearLayout.LayoutParams line = Ink.size(this,-1,-2);
        line.height = Math.max(1, Ink.dp(this, .5f));
        line.setMargins(0,dp(14),0,dp(12));
        summary.addView(divider,line);
        String[] labels={"累计阅读","连续阅读","在读 / 读完"};
        String[] values={ReadingDuration.summary(totalMillis),countReadingStreak(all)+" 天",reading+" / "+finished};
        boolean stacked = compact || values[0].length()>7;
        LinearLayout facts=stacked ? Ink.column(this) : Ink.row(this);
        if (!stacked) facts.setGravity(android.view.Gravity.TOP);
        for(int i=0;i<labels.length;i++){
            LinearLayout cell=stacked ? Ink.row(this) : Ink.column(this);
            TextView label = Ink.text(this,labels[i],13,Ink.WHITE,false);
            TextView value = Ink.text(this,values[i],15,Ink.WHITE,true);
            if(stacked) {
                Ink.pad(cell,0,4,0,4);
                cell.addView(label,Ink.flex());
                value.setGravity(android.view.Gravity.END);
                cell.addView(value,new LinearLayout.LayoutParams(0,-2,1.5f));
                facts.addView(cell);
            } else {
                cell.addView(label);
                Ink.pad(value,0,3,0,0);
                cell.addView(value);
                facts.addView(cell,Ink.flex());
            }
        }
        summary.addView(facts);
        addChartSection();
        TextView header=Ink.text(this,"最近阅读",20,Ink.TEXT,true);
        Ink.pad(header,2,20,0,10);
        content.addView(header);
        LinearLayout recentRows=Ink.column(this);
        recentRows.setBackground(Ink.card(this,20));
        content.addView(recentRows);
        int count=0;
        for(com.wjnocal.novelreader.data.BookEntity book:books){
            if(book.updatedAt<=book.createdAt && book.currentChapterIndex==0 && book.currentPageStartOffset==0 && book.scrollY==0)continue;
            LinearLayout row=Ink.row(this);
            Ink.pad(row,14,12,14,12);
            android.widget.ImageView icon = new android.widget.ImageView(this);
            icon.setImageDrawable(Ink.icon(this, book.isComic()?2:0, Ink.ACCENT, 18));
            icon.setBackground(Ink.shape(this,Ink.SOFT,12));
            Ink.pad(icon,9,9,9,9);
            row.addView(icon,Ink.size(this,36,36));
            LinearLayout info=Ink.column(this);
            Ink.pad(info,12,0,8,0);
            TextView title=Ink.text(this,book.title,16,Ink.TEXT,true);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.addView(title);
            String position = book.isComic()?book.comicPosition():"第 "+(book.currentChapterIndex+1)+" 章";
            TextView progress=Ink.text(this,position,13,Ink.MUTED,false);
            Ink.pad(progress,0,3,0,0);
            info.addView(progress);
            row.addView(info,Ink.flex());
            android.widget.ImageView arrow = new android.widget.ImageView(this);
            arrow.setImageDrawable(Ink.icon(this,20,Ink.MUTED,16));
            row.addView(arrow,Ink.size(this,16,16));
            Ink.ripple(row);
            row.setOnClickListener(v->startActivity(com.wjnocal.novelreader.ui.ReaderActivity.createIntent(this,book.id)));
            recentRows.addView(row);
            if(++count>=6)break;
        }
        if (count == 0) {
            TextView hint=Ink.text(this,"翻开第一本书后，阅读记录会显示在这里。",14,Ink.MUTED,false);
            Ink.pad(hint,16,18,16,18);
            recentRows.addView(hint);
        }
    }

    private void addHeader() {
        TextView title=Ink.text(this,"阅读足迹",28,Ink.TEXT,true);
        title.setMinHeight(dp(48));
        Ink.pad(title,2,0,0,0);
        content.addView(title);
    }

    private void addLoading() {
        TextView loading = Ink.text(this, "正在整理阅读记录…", 16, Ink.MUTED, false);
        Ink.pad(loading, 0, 26, 0, 0);
        content.addView(loading);
    }

    private void addChartSection() {
        LinearLayout header = Ink.row(this);
        TextView section = Ink.text(this, "阅读时长", 20, Ink.TEXT, true);
        Ink.pad(section, 2, 0, 0, 0);
        header.addView(section, Ink.flex());
        LinearLayout tabs = Ink.row(this);
        tabs.setBackground(Ink.card(this, 17));
        Ink.pad(tabs, 4, 4, 4, 4);
        String[] names = {"日", "周", "月"};
        for (int i=0; i<names.length; i++) {
            final int mode=i;
            TextView tab=Ink.text(this,names[mode],15,Ink.TEXT,true);
            tab.setGravity(android.view.Gravity.CENTER);
            tab.setMinHeight(dp(48));
            Ink.ripple(tab);
            tab.setOnClickListener(v -> {
                if (chartMode == mode) return;
                chartMode = mode;
                styleTabs(tabs);
                updateChart();
                Ink.reveal(chartContainer);
            });
            tabs.addView(tab, Ink.size(this,48,-2));
        }
        styleTabs(tabs);
        if (getResources().getConfiguration().fontScale > 1.45f
                && getResources().getConfiguration().screenWidthDp < 400) {
            header.setOrientation(LinearLayout.VERTICAL);
            section.setLayoutParams(Ink.size(this,-1,-2));
            Ink.pad(section,2,0,0,8);
        }
        header.addView(tabs);
        content.addView(header);
        chartContainer = Ink.column(this);
        chartContainer.setBackground(Ink.card(this, 20));
        Ink.pad(chartContainer, 12, 14, 12, 12);
        LinearLayout.LayoutParams params=Ink.size(this,-1,-2);
        params.topMargin=dp(10);
        content.addView(chartContainer, params);
        updateChart();
    }

    private void styleTabs(LinearLayout tabs) {
        for(int i=0; i<tabs.getChildCount(); i++){
            TextView tab=(TextView)tabs.getChildAt(i);
            tab.setSelected(chartMode==i);
            tab.setBackground(chartMode==i ? Ink.shape(this,Ink.SOFT,13) : null);
            tab.setTextColor(chartMode==i ? Ink.ACCENT : Ink.MUTED);
        }
    }

    private void updateChart() {
        chartContainer.removeAllViews();
        List<ChartEntry> entries = buildChartEntries(chartMode);
        if (entries.isEmpty()) {
            TextView empty = Ink.text(this, "暂无记录", 16, Ink.MUTED, false);
            empty.setCompoundDrawables(null, Ink.icon(this, 3, Ink.ACCENT, 34), null, null);
            empty.setCompoundDrawablePadding(dp(10));
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setPadding(0, dp(62), 0, dp(62));
            chartContainer.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            return;
        }
        long total = 0;
        StringBuilder description = new StringBuilder();
        for (ChartEntry entry : entries) {
            total += entry.millis;
            description.append(entry.label).append("  ").append(ReadingDuration.summary(entry.millis)).append("，");
        }
        TextView caption = Ink.text(this, "合计 " + ReadingDuration.summary(total), 14, Ink.TEXT, true);
        Ink.pad(caption, 4, 0, 4, 8);
        chartContainer.addView(caption);
        BarChartView chart = new BarChartView(this);
        chart.setContentDescription(description);
        chart.setEntries(entries);
        chartContainer.addView(chart, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(174)
        ));
    }

    private List<ChartEntry> buildChartEntries(int mode) {
        if (allDaily.isEmpty()) {
            return Collections.emptyList();
        }
        switch (mode) {
            case MODE_WEEK:
                return buildWeekEntries();
            case MODE_MONTH:
                return buildMonthEntries();
            case MODE_DAY:
            default:
                return buildDayEntries();
        }
    }

    private List<ChartEntry> buildDayEntries() {
        List<ChartEntry> entries = new ArrayList<>();
        java.util.Map<String,Long> days=new java.util.HashMap<>();
        for (DailyReadingEntity day:allDaily)days.put(day.date,day.readingMillis);
        Calendar date=Calendar.getInstance();
        date.add(Calendar.DAY_OF_YEAR,-6);
        SimpleDateFormat fmt=new SimpleDateFormat("yyyy-MM-dd",Locale.US);
        for (int i=0;i<7;i++){
            String day=fmt.format(date.getTime());
            entries.add(new ChartEntry(day.substring(5),days.getOrDefault(day,0L)));
            date.add(Calendar.DAY_OF_YEAR,1);
        }
        return entries;
    }

    private List<ChartEntry> buildWeekEntries() {
        List<ChartEntry> entries = new ArrayList<>();
        SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        Calendar currentWeek = null;
        long millis = 0L;
        for (DailyReadingEntity day : allDaily) {
            Calendar week = calendarFor(day.date, dateFormat);
            if (week == null) {
                continue;
            }
            week.setFirstDayOfWeek(Calendar.MONDAY);
            week.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY);
            clearTime(week);
            if (currentWeek == null || !sameDay(currentWeek, week)) {
                if (currentWeek != null) {
                    entries.add(new ChartEntry(monthDayLabel(currentWeek), millis));
                }
                currentWeek = (Calendar) week.clone();
                millis = 0L;
            }
            millis += day.readingMillis;
        }
        if (currentWeek != null) {
            entries.add(new ChartEntry(monthDayLabel(currentWeek), millis));
        }
        return tail(entries, 8);
    }

    private List<ChartEntry> buildMonthEntries() {
        List<ChartEntry> entries = new ArrayList<>();
        SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        Calendar currentMonth = null;
        long millis = 0L;
        for (DailyReadingEntity day : allDaily) {
            Calendar month = calendarFor(day.date, dateFormat);
            if (month == null) {
                continue;
            }
            month.set(Calendar.DAY_OF_MONTH, 1);
            clearTime(month);
            if (currentMonth == null || currentMonth.get(Calendar.YEAR) != month.get(Calendar.YEAR)
                    || currentMonth.get(Calendar.MONTH) != month.get(Calendar.MONTH)) {
                if (currentMonth != null) {
                    entries.add(new ChartEntry(monthLabel(currentMonth), millis));
                }
                currentMonth = (Calendar) month.clone();
                millis = 0L;
            }
            millis += day.readingMillis;
        }
        if (currentMonth != null) {
            entries.add(new ChartEntry(monthLabel(currentMonth), millis));
        }
        return tail(entries, 8);
    }

    private List<ChartEntry> tail(List<ChartEntry> entries, int limit) {
        if (entries.size() <= limit) {
            return entries;
        }
        return new ArrayList<>(entries.subList(entries.size() - limit, entries.size()));
    }

    private long getTodayMillis(List<DailyReadingEntity> recent) {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date());
        for (DailyReadingEntity day : recent) {
            if (today.equals(day.date)) {
                return day.readingMillis;
            }
        }
        return 0L;
    }

    private int countReadingStreak(List<DailyReadingEntity> recent) {
        Set<String> activeDays = new HashSet<>();
        for (DailyReadingEntity day : recent) {
            if (day.readingMillis > 0) {
                activeDays.add(day.date);
            }
        }
        Calendar calendar = Calendar.getInstance();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        int streak = 0;
        while (activeDays.contains(format.format(calendar.getTime()))) {
            streak++;
            calendar.add(Calendar.DAY_OF_YEAR, -1);
        }
        return streak;
    }

    private Calendar calendarFor(String date, SimpleDateFormat format) {
        try {
            Calendar calendar = Calendar.getInstance();
            calendar.setTime(format.parse(date));
            return calendar;
        } catch (ParseException e) {
            return null;
        }
    }

    private void clearTime(Calendar calendar) {
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
    }

    private boolean sameDay(Calendar left, Calendar right) {
        return left.get(Calendar.YEAR) == right.get(Calendar.YEAR)
                && left.get(Calendar.DAY_OF_YEAR) == right.get(Calendar.DAY_OF_YEAR);
    }

    private String monthDayLabel(Calendar calendar) {
        return new SimpleDateFormat("MM-dd", Locale.US).format(calendar.getTime());
    }

    private String monthLabel(Calendar calendar) {
        return new SimpleDateFormat("yy-MM", Locale.US).format(calendar.getTime());
    }


    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void hideSystemBars() { Ink.bars(this); }

    private static class ChartEntry {
        final String label;
        final long millis;

        ChartEntry(String label, long millis) {
            this.label = label;
            this.millis = millis;
        }
    }

    private class BarChartView extends View {
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint axisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private List<ChartEntry> entries = Collections.emptyList();

        BarChartView(android.content.Context context) {
            super(context);
            barPaint.setColor(Ink.ACCENT);
            textPaint.setColor(Ink.MUTED);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(dp(11));
            axisPaint.setColor(Ink.LINE);
            axisPaint.setStrokeWidth(Math.max(1, Ink.dp(context, .5f)));
        }

        void setEntries(List<ChartEntry> entries) {
            this.entries = entries == null ? Collections.emptyList() : entries;
            invalidate();
        }

        private float fraction=1f;
        private android.animation.ValueAnimator animator;

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!Ink.motionEnabled(getContext())) return;
            animator=android.animation.ValueAnimator.ofFloat(0f,1f);
            animator.setDuration(280);
            animator.setInterpolator(new android.view.animation.DecelerateInterpolator());
            animator.addUpdateListener(a->{
                fraction=(float)a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override protected void onDetachedFromWindow() {
            if(animator!=null) animator.cancel();
            fraction=1f;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (entries.isEmpty()) {
                return;
            }
            int left = dp(3);
            int right = getWidth() - dp(3);
            int top = dp(20);
            int bottom = getHeight() - dp(28);
            for(int i=0;i<4;i++){
                float y=bottom-(bottom-top)*i/3f;
                canvas.drawLine(left,y,right,y,axisPaint);
            }

            long max = 0L;
            for (ChartEntry entry : entries) {
                max = Math.max(max, entry.millis);
            }
            long scale = Math.max(60_000L, max);

            float slot = (right - left) / (float) entries.size();
            float barWidth = Math.min(dp(30), slot * 0.52f);
            float minLabelWidth=textPaint.measureText("00-00")+dp(2);
            textPaint.setTextScaleX(Math.min(1f,slot/minLabelWidth));
            for (int i = 0; i < entries.size(); i++) {
                ChartEntry entry = entries.get(i);
                float centerX = left + slot * i + slot / 2f;
                float percent = entry.millis == 0 ? 0 : Math.max(0.04f, entry.millis / (float) scale);
                float barHeight = (bottom - top) * percent * fraction;
                boolean peak = max > 0 && entry.millis == max;
                barPaint.setColor(peak ? Ink.ACCENT : ColorUtils.blendARGB(Ink.SOFT,Ink.ACCENT,.55f));
                textPaint.setColor(peak ? Ink.ACCENT : Ink.MUTED);
                rect.set(centerX - barWidth / 2f, bottom - barHeight, centerX + barWidth / 2f, bottom);
                canvas.drawRoundRect(rect, dp(8), dp(8), barPaint);
                canvas.drawText(ReadingDuration.chart(entry.millis), centerX, rect.top - dp(7), textPaint);
                canvas.drawText(entry.label, centerX, getHeight() - dp(6), textPaint);
            }
            textPaint.setTextScaleX(1f);
        }
    }
}
