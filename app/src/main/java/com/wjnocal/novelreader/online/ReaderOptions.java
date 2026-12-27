package com.wjnocal.novelreader.online;

import android.app.*;
import android.content.*;
import android.view.*;
import android.widget.*;
import com.wjnocal.novelreader.Ink;

final class ReaderOptions {
    final SharedPreferences prefs;
    final Activity host;
    final String prefix;
    ReaderOptions(Activity a,long book) {
        host=a; prefs=ChapterCatalog.prefs(a); prefix="reader."+book+".";
    }
    boolean on(String key) { return prefs.getBoolean(prefix+key,false); }
    int value(String key) {return prefs.getInt(prefix+key,0);}
    int background(){return new int[]{0xff101014,0xfff7f6f2,Ink.PAPER}[value("paper")];}
    void apply() {
        Window window=host.getWindow();
        if (on("awake")) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp=window.getAttributes();
        lp.screenBrightness=value("light")==0?-1:Math.max(.03f,value("light")/100f);
        window.setAttributes(lp);
    }
    private void toggle(LinearLayout box,String key,String text) {
        CheckBox button=new CheckBox(host); button.setTextColor(Ink.TEXT); button.setText(text);
        button.setChecked(on(key));
        button.setOnCheckedChangeListener((v,b)->prefs.edit().putBoolean(prefix+key,b).apply());
        box.addView(button);
    }
    private void choice(LinearLayout box,String key,String heading,String... options) {
        LinearLayout row=Ink.row(host);
        row.addView(Ink.text(host,heading,15,Ink.TEXT,true),Ink.size(host,108,50));
        TextView choice=Ink.action(host,options[value(key)]+" ▾",false,null);
        choice.setOnClickListener(v->new AlertDialog.Builder(host).setTitle(heading)
                .setSingleChoiceItems(options,value(key),(d,i)->{
                    prefs.edit().putInt(prefix+key,i).apply();
                    choice.setText(options[i]+" ▾");
                    d.dismiss();
                }).show());
        row.addView(choice,Ink.flex()); box.addView(row);
    }
    void show(Runnable done) {
        LinearLayout box=Ink.column(host);
        Ink.pad(box,16,12,16,10);
        Dialog sheet=Ink.sheet(host,box);
        box.addView(Ink.text(host,"阅读设置",22,Ink.TEXT,true));
        box.addView(Ink.text(host,"亮度 · 最左跟随系统",13,Ink.MUTED,false));
        SeekBar light=new SeekBar(host);
        light.setMax(100); light.setProgress(value("light"));
        light.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar v){}
            public void onStopTrackingTouch(SeekBar v){}
            public void onProgressChanged(SeekBar v,int n,boolean user){
                if(user) {prefs.edit().putInt(prefix+"light",n).apply();apply();}
            }
        });
        box.addView(light,Ink.size(host,-1,46));
        choice(box,"paper","背景","深黑","米白","跟随主题");
        choice(box,"fit","单页缩放","智能适应","适应宽度","适应高度","原始比例");
        choice(box,"gap","页间距","无","小","中","大");
        choice(box,"speed","自动滚动","关闭","慢速","中速","快速");
        choice(box,"orientation","屏幕方向","跟随系统","横屏","竖屏");
        toggle(box,"awake","阅读时保持屏幕常亮");
        toggle(box,"volume","使用音量键翻页");
        toggle(box,"crop","裁剪白边");
        if(host.getIntent().getBooleanExtra("pixivReader",false)){
            choice(box,"pixivQuality","图片画质","标准","省流","高清原图");
            toggle(box,"noAutoStrip","关闭长图自动纵向阅读");
        }else toggle(box,"economy","MangaDex 节流画质");
        toggle(box,"clock","显示时间和电量");
        toggle(box,"noPage","隐藏页码");
        toggle(box,"cross","滚动到底后继续下一话");
        box.addView(Ink.action(host,"完成",true,v->sheet.dismiss()));
        sheet.setOnDismissListener(d->{apply();done.run();});
        sheet.show();
    }
}
