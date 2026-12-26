package com.wjnocal.novelreader;

import android.app.*;
import android.text.InputType;
import android.widget.*;
import android.view.View;
import com.wjnocal.novelreader.online.*;
import java.util.concurrent.Executor;

final class ComicSettings {
    private final Activity host;
    private final ComicSources sources;
    private final Executor worker;
    private final Runnable refresh;
    ComicSettings(Activity host, ComicSources sources, Executor executor, Runnable refresh) {
        this.host=host;
        this.sources=sources;
        worker=executor;
        this.refresh=refresh;
    }

    void show() {
        LinearLayout body=Ink.column(host);
        Dialog dialog=Ink.sheet(host,body);
        body.addView(Ink.text(host,"漫画源管理",22,Ink.TEXT,true));
        TextView hint=Ink.text(host,"启用 Bangumi 后，进入 MangaDex 详情会按作品名查询中文资料。",13,Ink.MUTED,false);
        Ink.pad(hint,0,8,0,10);
        Ink.pad(body,16,4,16,8);
        body.addView(hint);
        for (String id:sources.sources(false)) {
            LinearLayout row=Ink.row(host);
            String type=ComicSources.ART.equals(id) && sources.hasArtToken()?"标签":ComicSources.BGM.equals(id)?"资料":ComicSources.DEX.equals(id)?"中文":
                    ComicSources.SERVER.equals(id)?"自建":"网页";
            CheckBox toggle=new CheckBox(host);
            toggle.setText(ComicSources.name(id)+" · "+type);
            toggle.setTextColor(Ink.TEXT);
            toggle.setChecked(sources.enabled(id));
            toggle.setOnCheckedChangeListener((button,checked)->{
                if (checked && id.equals(ComicSources.SERVER) && sources.server().isEmpty()) {
                    button.setChecked(false);
                    dialog.dismiss();
                    configure();
                } else sources.enable(id,checked);
            });
            row.addView(toggle,Ink.flex());
            if(id.equals(ComicSources.DEX)||id.equals(ComicSources.SERVER)||id.equals(ComicSources.BGM)||
                    id.equals(ComicSources.ART)&&sources.hasArtToken()) {
                long latency=ChapterCatalog.prefs(host).getLong("latency."+id,0);
                TextView check=Ink.action(host,latency==0?"测试":latency<0?"重试":latency+" ms",false,v->{
                    TextView label=(TextView)v;
                    label.setText("测试中");v.setEnabled(false);
                    worker.execute(()->{
                        long before=android.os.SystemClock.elapsedRealtime();
                        long result=-1;
                        try {
                            sources.search(id,id.equals(ComicSources.SERVER)?"":"manga",0,"");
                            result=android.os.SystemClock.elapsedRealtime()-before;
                        } catch(Exception ignored){}
                        long elapsed=result;
                        ChapterCatalog.prefs(host).edit().putLong("latency."+id,elapsed).apply();
                        host.runOnUiThread(()->{
                            label.setText(elapsed<0?"失败":elapsed+" ms");
                            label.setEnabled(true);
                        });
                    });
                });
                Ink.pad(check,6,0,6,0);
                check.setTextSize(12);
                row.addView(check);
            }
            row.addView(Ink.action(host,"置顶",false,v->{
                sources.promote(id);
                dialog.dismiss();
                show();
            }));
            body.addView(row,Ink.size(host,-1,52));
        }
        body.addView(Ink.action(host,"Kavita · OPDS 书库",false,v->{dialog.dismiss();kavita();}));
        body.addView(Ink.action(host,"Komga · 服务器与账号",false,v->{dialog.dismiss();configure();}));
        body.addView(Ink.action(host,"DeviantArt · 标签 API 授权",false,v->{dialog.dismiss();artAccess();}));
        body.addView(Ink.action(host,"网页账号 · 登录与管理",false,v->{
            dialog.dismiss();
            new AlertDialog.Builder(host).setItems(new String[]{"Pixiv","DeviantArt","Bangumi"},(d,i)->
                    ComicWeb.open(host,new String[]{"https://www.pixiv.net/","https://www.deviantart.com/","https://bgm.tv/"}[i])).show();
        }));
        CheckBox reminders=new CheckBox(host);
        android.content.SharedPreferences prefs=host.getSharedPreferences("comic_sources",0);
        if (android.os.Build.VERSION.SDK_INT>=29) body.addView(Ink.action(host,"漫画文字 · 简繁转换",false,v->
                new AlertDialog.Builder(host).setTitle("标题、简介和章节名").setSingleChoiceItems(
                        new String[]{"保持原文","简体中文","繁体中文"},prefs.getInt("comicScript",0),(d,i)->{
                            prefs.edit().putInt("comicScript",i).apply(); d.dismiss();
                        }).show()));
        body.addView(Ink.action(host,"简介翻译 · LibreTranslate",false,v->{
            EditText url=new EditText(host);
            url.setHint("HTTPS 服务根地址");
            url.setText(prefs.getString("translator",""));
            new AlertDialog.Builder(host).setTitle("自选翻译服务")
                    .setMessage("打开详情时将无中文的 MangaDex 公开简介发送给此服务。仅支持无需密钥的服务。")
                    .setView(url).setNegativeButton("取消",null)
                    .setNeutralButton("关闭翻译",(d,i)->prefs.edit().remove("translator").apply())
                    .setPositiveButton("启用",(d,i)->{
                        try {prefs.edit().putString("translator",KomgaSource.normalize(url.getText().toString())).apply();}
                        catch (IllegalArgumentException e) {Toast.makeText(host,e.getMessage(),android.widget.Toast.LENGTH_SHORT).show();}
                    }).show();
        }));
        reminders.setText("定时追更 · 约每 6 小时");
        reminders.setTextColor(Ink.TEXT);
        reminders.setChecked(prefs.getBoolean("reminders",false));
        reminders.setOnCheckedChangeListener((v,b)->{
            prefs.edit().putBoolean("reminders",b).apply();
            ComicJobs.schedule(host,true);
            if (b && android.os.Build.VERSION.SDK_INT>=33 && host.checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                host.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},4173);
        });
        CheckBox wifi=new CheckBox(host);
        wifi.setText("仅在 Wi-Fi 下追更"); wifi.setTextColor(Ink.TEXT);
        wifi.setChecked(prefs.getBoolean("updatesWifi",false));
        wifi.setOnCheckedChangeListener((v,b)->{prefs.edit().putBoolean("updatesWifi",b).apply(); ComicJobs.schedule(host,true);});
        body.addView(wifi);
        body.addView(reminders);
        TextView cache=Ink.action(host,"漫画图片缓存",false,v->new AlertDialog.Builder(host)
                .setMessage("清除漫画图片缓存？书架、封面和阅读进度会保留。")
                .setNegativeButton("取消",null).setPositiveButton("清除",(d,i)->worker.execute(()->{
                    ComicImages.manage(host,true);
                    host.runOnUiThread(()->((TextView)v).setText("图片缓存已清除"));
                })).show());
        body.addView(cache);
        worker.execute(()->{
            long n=ComicImages.manage(host,false);
            host.runOnUiThread(()->cache.setText("清除漫画图片缓存 · "+(n/1048576)+" MB"));
        });
        body.addView(Ink.action(host,"完成",true,v->dialog.dismiss()));
        dialog.setOnDismissListener(d->refresh.run());
        dialog.show();
    }

    private EditText field(LinearLayout parent,String hint,String initial) {
        EditText input=new EditText(host);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setText(initial);
        input.setSaveEnabled(false);
        parent.addView(input);
        return input;
    }

    private void artAccess() {
        LinearLayout form=Ink.column(host);
        Ink.pad(form,22,12,22,0);
        String state=sources.hasArtToken()?"已设置。过期后请重新填写。":"可选。留空时仅使用网页入口。";
        form.addView(Ink.text(host,state+"仅填写你自己获准使用的 OAuth 访问令牌，切勿填写密码。",14,Ink.MUTED,false));
        EditText token=field(form,"Access Token","");
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(host).setTitle("DeviantArt · 标签检索").setView(form)
                .setNegativeButton("取消",null)
                .setNeutralButton("移除授权",(d,i)->{sources.artToken("");refresh.run();})
                .setPositiveButton("保存",(d,i)->{
                    String value=token.getText().toString().trim();
                    if (value.isEmpty()) return;
                    try {
                        sources.artToken(value);
                        refresh.run();
                    } catch (IllegalStateException ex) {
                        Toast.makeText(host,"无法安全保存授权",Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    private void kavita() {
        EditText field=new EditText(host);
        field.setSaveEnabled(false);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setHint("HTTPS OPDS 地址");
        new AlertDialog.Builder(host).setTitle("Kavita 个人书库")
                .setMessage("从 Kavita 第三方客户端设置复制 OPDS 地址。留空打开已连接书库。移除连接会清除本地授权地址。")
                .setView(field).setNegativeButton("取消",null)
                .setNeutralButton("移除连接",(d,i)->KavitaSource.forget(host))
                .setPositiveButton("浏览",(d,i)->{
                    String endpoint=field.getText().toString().trim();
                    try {
                        KavitaSource source=endpoint.isEmpty()?KavitaSource.current(host):new KavitaSource(host,endpoint);
                        browse(source,null,new java.util.ArrayList<>());
                    } catch(Exception error) {Toast.makeText(host,"请检查 OPDS 地址",Toast.LENGTH_LONG).show();}
                }).show();
    }
    private void browse(KavitaSource source,KavitaSource.Entry node,java.util.List<KavitaSource.Entry> stack) {
        Toast.makeText(host,"正在读取 Kavita…",Toast.LENGTH_SHORT).show();
        worker.execute(()->{
            try {
                java.util.List<KavitaSource.Entry> entries=source.list(node);
                if(node==null)source.save();
                String[] names=new String[entries.size()];
                for(int i=0;i<entries.size();i++){
                    KavitaSource.Entry item=entries.get(i);
                    names[i]=item.title+(item.count>0?" · "+item.count+" 页":"  ›");
                }
                host.runOnUiThread(()->{
                    if(host.isDestroyed())return;
                    AlertDialog.Builder dialog=new AlertDialog.Builder(host).setTitle(node==null?"Kavita":node.title)
                            .setNegativeButton("关闭",null).setItems(names,(d,i)->{
                                KavitaSource.Entry item=entries.get(i);
                                if(item.count==0){stack.add(node);browse(source,item,stack);return;}
                                try {host.startActivity(MangaDetailActivity.createIntent(host,source.id,source.remember(item)));}
                                catch(Exception e) {Toast.makeText(host,"保存目录失败",Toast.LENGTH_SHORT).show();}
                            });
                    if(entries.isEmpty()) dialog.setMessage("没有可用的 OPDS 分页漫画或子目录");
                    if(!stack.isEmpty())dialog.setNeutralButton("上一级",(d,i)->browse(source,stack.remove(stack.size()-1),stack));
                    dialog.show();
                });
            } catch(Exception e){host.runOnUiThread(()->Toast.makeText(host,"Kavita 连接失败，请检查地址或授权",Toast.LENGTH_LONG).show());}
        });
    }

    private void configure() {
        LinearLayout form=Ink.column(host);
        Ink.pad(form,22,8,22,0);
        EditText base=field(form,"https://服务器地址",sources.server());
        base.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText username=field(form,"邮箱，使用 API Key 时留空",sources.user());
        username.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText key=field(form,"密码或 API Key","");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        TextView status=Ink.text(host,"仅连接 HTTPS。切换服务器后需重新输入凭据。",13,Ink.MUTED,false);
        form.addView(status);
        AlertDialog dialog=new AlertDialog.Builder(host).setTitle("Komga").setView(form)
                .setPositiveButton("连接并保存",null).setNegativeButton("取消",null)
                .setNeutralButton("移除连接",(d,i)->{sources.forget();refresh.run();}).create();
        dialog.show();
        dialog.getButton(-1).setOnClickListener(v->{
            String url=base.getText().toString(), user=username.getText().toString(), secret=key.getText().toString();
            v.setEnabled(false);
            status.setText("正在验证服务器…");
            worker.execute(()->{
                try {
                    new KomgaSource(url,user,secret).find("",0,"");
                    if (!dialog.isShowing()) return;
                    sources.configure(url,user,secret);
                    host.runOnUiThread(()->{
                        dialog.dismiss();
                        refresh.run();
                        Toast.makeText(host,"Komga 已连接",Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception error) {
                    host.runOnUiThread(()->{
                        v.setEnabled(true);
                        status.setText("连接失败，请检查 HTTPS 地址、账号和凭据");
                    });
                }
            });
        });
    }
}
