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

    void translate() {
        android.content.SharedPreferences prefs=ChapterCatalog.prefs(host);
        EditText url=new EditText(host);
        url.setHint("HTTPS 服务根地址");
        url.setText(prefs.getString("translator",""));
        new AlertDialog.Builder(host).setTitle("自选翻译服务")
                .setMessage("打开详情时将无中文的 MangaDex 公开简介发送给此服务。在 Pixiv 详情主动点翻译时，还会发送当前作品的公开标题、简介及标签。仅支持无需密钥的服务。")
                .setView(url).setNegativeButton("取消",null)
                .setNeutralButton("关闭翻译",(d,i)->{prefs.edit().remove("translator").apply();refresh.run();})
                .setPositiveButton("启用",(d,i)->{
                    try {
                        prefs.edit().putString("translator",KomgaSource.normalize(url.getText().toString())).apply();
                        refresh.run();
                    } catch (IllegalArgumentException e) {
                        Toast.makeText(host,e.getMessage(),Toast.LENGTH_SHORT).show();
                    }
                }).show();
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

    void artAccess() {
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

    void kavita() {
        EditText field=new EditText(host);
        field.setSaveEnabled(false);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setHint("HTTPS OPDS 地址");
        new AlertDialog.Builder(host).setTitle("Kavita 个人书库")
                .setMessage("从 Kavita 第三方客户端设置复制 OPDS 地址。留空打开已连接书库。移除连接会清除本地授权地址。")
                .setView(field).setNegativeButton("取消",null)
                .setNeutralButton("移除连接",(d,i)->{KavitaSource.forget(host);refresh.run();})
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
                    if(host.isDestroyed()||host.isFinishing())return;
                    if(node==null)refresh.run();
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

    void configure() {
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
