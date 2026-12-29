package com.wjnocal.novelreader;

import android.app.*;
import android.text.InputType;
import android.widget.*;
import android.view.View;
import com.wjnocal.novelreader.online.*;
import java.util.concurrent.Executor;

final class ComicSettings {
    private final Activity host;
    private final LocalNetworkAccess network;
    private final ComicSources sources;
    private final Executor worker;
    private final Runnable refresh;
    private Dialog activeEditor;

    void resizeEditor() {
        if (activeEditor == null) return;
        View content = host.findViewById(android.R.id.content);
        TabletLayout.positionEditor(activeEditor, content,
                androidx.core.view.ViewCompat.getRootWindowInsets(content));
    }
    ComicSettings(Activity host, ComicSources sources, Executor executor, Runnable refresh, LocalNetworkAccess network) {
        this.network = network;
        this.host=host;
        this.sources=sources;
        worker=executor;
        this.refresh=refresh;
    }

    /** Credential forms can scroll independently of the keyboard, including at large text sizes. */
    private final class Form {
        final LinearLayout body=Ink.column(host);
        final boolean tablet = TabletLayout.enabled(host);
        final Dialog dialog=tablet ? Ink.floating(host,false) : Ink.sheet(host,body);
        final TextView note;
        Form(String title,String hint){
            Ink.pad(body,20,10,20,10);
            body.addView(Ink.text(host,title,22,Ink.TEXT,true));
            note=Ink.text(host,hint,14,Ink.MUTED,false);
            note.setLineSpacing(Ink.dp(host,3),1);
            Ink.pad(note,0,8,0,5);
            body.addView(note);
        }
        EditText field(String label,String hint,String initial,int variation) {
            TextView heading=Ink.text(host,label,14,Ink.TEXT,true);
            Ink.pad(heading,0,10,0,6);
            body.addView(heading);
            EditText input=new EditText(host);
            input.setId(View.generateViewId());
            heading.setLabelFor(input.getId());
            input.setInputType(InputType.TYPE_CLASS_TEXT|variation|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            input.setSingleLine(true);
            input.setHint(hint);
            input.setText(initial);
            input.setTextColor(Ink.TEXT);
            input.setHintTextColor(Ink.MUTED);
            input.setTextSize(15);
            input.setBackground(Ink.card(host,14));
            input.setMinHeight(Ink.dp(host,50));
            Ink.pad(input,14,10,14,10);
            input.setSaveEnabled(false);
            input.setOnFocusChangeListener((v,focused)->{
                android.graphics.drawable.GradientDrawable outline=Ink.card(host,14);
                if(focused)outline.setStroke(Ink.dp(host,1.5f),Ink.ACCENT);
                v.setBackground(outline);
                if (tablet && focused) TabletLayout.revealInput(v);
            });
            body.addView(input);
            return input;
        }
        void show(String action,View.OnClickListener onClick,String remove,Runnable onRemove){
            LinearLayout actions=Ink.actionRow(Ink.action(host,"取消",false,v->dialog.dismiss()),
                    Ink.action(host,action,true,onClick));
            if (tablet) {
                TabletLayout.editorFrame(dialog,body,actions);
                activeEditor = dialog;
                dialog.setOnDismissListener(d -> {
                    if (activeEditor == dialog) activeEditor = null;
                });
            } else {
                Ink.pad(actions,0,16,0,0);
                body.addView(actions);
            }
            if(onRemove!=null) {
                TextView clear=Ink.text(host,remove,14,Ink.danger(),true);
                clear.setGravity(android.view.Gravity.CENTER);
                clear.setMinHeight(Ink.dp(host,48));
                Ink.ripple(clear);
                clear.setOnClickListener(v->{dialog.dismiss();onRemove.run();refresh.run();});
                body.addView(clear);
            }
            dialog.show();
            if (tablet) resizeEditor();
        }
    }

    void translate() {
        android.content.SharedPreferences prefs=ChapterCatalog.prefs(host);
        Form form=new Form("自选翻译服务","打开详情时将无中文的 MangaDex 公开简介发送给此服务。在 Pixiv 详情主动点翻译时，还会发送当前作品的公开标题、简介及标签。仅支持无需密钥的服务。");
        EditText url=form.field("HTTPS 服务根地址","https://",prefs.getString("translator",""),InputType.TYPE_TEXT_VARIATION_URI);
        form.show("启用",v->{
            try {
                prefs.edit().putString("translator",KomgaSource.normalize(url.getText().toString())).apply();
                form.dialog.dismiss();
                refresh.run();
            } catch (IllegalArgumentException e) {
                url.setError(e.getMessage());
                url.requestFocus();
            }
        },"关闭翻译",prefs.contains("translator")?()->prefs.edit().remove("translator").apply():null);
    }

    void kavita() {
        Form form=new Form("Kavita 个人书库","从 Kavita 第三方客户端设置复制 OPDS 地址。留空打开已连接书库。移除连接会清除本地授权地址。");
        EditText field=form.field("HTTPS OPDS 地址","https://","",InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.show("浏览",v->{
            String endpoint=field.getText().toString().trim();
            try {
                KavitaSource source=endpoint.isEmpty()?KavitaSource.current(host):new KavitaSource(host,endpoint);
                if (network.needsPermission() && LocalNetworkAccess.isLocalHost(source.serverHost())) {
                    network.request(() -> { if (form.dialog.isShowing()) v.performClick(); });
                    return;
                }
                form.dialog.dismiss();
                browse(source,null,new java.util.ArrayList<>());
            } catch(Exception error) {
                field.setError("请检查 OPDS 地址");
                field.requestFocus();
            }
        },"移除连接",ChapterCatalog.prefs(host).contains("opds")?()->KavitaSource.forget(host):null);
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
                    androidx.appcompat.app.AlertDialog.Builder dialog=Ink.alert(host).setTitle(node==null?"Kavita":node.title)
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
        Form form=new Form("Komga","仅连接 HTTPS。切换服务器后需重新输入凭据。");
        EditText base=form.field("服务器地址","https://",sources.server(),InputType.TYPE_TEXT_VARIATION_URI);
        EditText username=form.field("邮箱","使用 API Key 时留空",sources.user(),InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText key=form.field("密码或 API Key","请输入凭据","",InputType.TYPE_TEXT_VARIATION_PASSWORD);
        TextView status=Ink.text(host,"",14,Ink.MUTED,false);
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Ink.pad(status,0,8,0,0);
        form.body.addView(status);
        Dialog dialog=form.dialog;
        form.show("连接并保存",v->{
            String url=base.getText().toString(), user=username.getText().toString(), secret=key.getText().toString();
            if (network.defer(url, () -> { if (dialog.isShowing()) v.performClick(); })) return;
            v.setEnabled(false);
            status.setText("正在验证服务器…");
            status.setVisibility(View.VISIBLE);
            status.setTextColor(Ink.ACCENT);
            v.setAlpha(.6f);
            worker.execute(()->{
                try {
                    new KomgaSource(host,url,user,secret).find("",0,"");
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
                        v.setAlpha(1f);
                        status.setTextColor(Ink.danger());
                        status.setText(R.string.comic_connection_failed);
                    });
                }
            });
        },"移除连接",sources.server().isEmpty()?null:sources::forget);
    }
}
