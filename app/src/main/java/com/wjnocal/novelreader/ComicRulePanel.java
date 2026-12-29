package com.wjnocal.novelreader;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.widget.AppCompatCheckBox;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.wjnocal.novelreader.online.ComicPublicHttp;
import com.wjnocal.novelreader.online.ComicRule;
import com.wjnocal.novelreader.online.ComicRuleChecks;
import com.wjnocal.novelreader.online.ComicRuleStore;
import com.wjnocal.novelreader.online.ComicRuleStore.Change;
import com.wjnocal.novelreader.online.ComicRuleStore.Entry;
import com.wjnocal.novelreader.online.ComicRuleStore.Preview;
import com.wjnocal.novelreader.online.ComicRuleStore.Subscription;
import com.wjnocal.novelreader.online.ComicSources;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import static com.wjnocal.novelreader.Ink.*;
import static com.wjnocal.novelreader.ComicUi.group;
import static com.wjnocal.novelreader.ComicUi.option;
import static com.wjnocal.novelreader.online.ComicRuleChecks.*;

/** Local document access, subscription review and recovery share one panel on phone and tablet. */
final class ComicRulePanel {
    private final ComicSettingsActivity host;
    private final ComicSources sources;
    private final ComicRuleStore store;
    private final SharedPreferences prefs;
    private final Runnable refresh;
    private final Executor worker;
    private final ActivityResultLauncher<String[]> open;
    private final ActivityResultLauncher<String> create;
    private String target;
    private String progress="";
    private Dialog visible;
    private int generation;

    ComicRulePanel(ComicSettingsActivity host, ComicSources sources, Executor worker,
                   Runnable refresh, Bundle state) {
        this.host=host; this.sources=sources; this.worker=worker; this.refresh=refresh;
        store=ComicRuleStore.get(host);
        prefs=options(host);
        target=state==null?null:state.getString("ruleTarget");
        open=host.registerForActivityResult(new ActivityResultContracts.OpenDocument(),uri->{
            String old=target;
            target=null;
            if (uri!=null) run("正在检查规则…",()->store.file(read(uri),old),this::review);
        });
        create=host.registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"),uri->{
            if (uri==null) return;
            run("正在保存模板…",()->{
                try (OutputStream output=host.getContentResolver().openOutputStream(uri,"wt")) {
                    if (output==null) throw new IOException("无法写入所选文件");
                    output.write(ComicRule.template().getBytes(StandardCharsets.UTF_8));
                }
                return "模板已保存";
            },this::toast);
        });
    }

    void save(Bundle state) { state.putString("ruleTarget",target); }
    void close() {
        generation++;
        if (visible!=null) visible.dismiss();
    }

    private byte[] read(Uri uri) throws IOException {
        if (!"content".equals(uri.getScheme())) throw new IOException("请用系统文件选择器打开规则");
        try (InputStream in=host.getContentResolver().openInputStream(uri);
             ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            if (in==null) throw new IOException("无法读取所选文件");
            byte[] buffer=new byte[8192];
            int count;
            while ((count=in.read(buffer))!=-1) {
                if (out.size()+count>2*1024*1024) throw new IOException("规则文件超过 2 MiB");
                out.write(buffer,0,count);
            }
            return out.toByteArray();
        } catch (java.io.FileNotFoundException e) { throw new IOException("无法打开所选文件"); }
    }

    private void toast(String s) { Toast.makeText(host,s,Toast.LENGTH_SHORT).show(); }

    /** No network or file I/O runs on the main thread. Discard stale dialogs after rotation. */
    private <T> void run(String title, Callable<T> operation, Consumer<T> done) {
        if (!progress.isEmpty()) { toast(progress); return; }
        int request=++generation;
        progress=title;
        refresh.run();
        worker.execute(()->{
            T result=null;
            String error="";
            try { result=operation.call(); }
            catch (Exception e) {
                // A provider or network exception may contain a private URL or a content URI.
                String message=e.getMessage();
                error=e.getClass()==IOException.class && message!=null && message.length()<160
                        && !message.contains("://") && !message.contains("?") ? message : "请求失败，请检查文件或网络连接";
            }
            T value=result;
            String failure=error;
            host.runOnUiThread(()->{
                if (request!=generation || host.isDestroyed() || host.isFinishing()) return;
                progress="";
                refresh.run();
                if (!failure.isEmpty()) {
                    alert(host).setTitle("未应用更改").setMessage(failure)
                            .setPositiveButton("知道了",null).show();
                } else done.accept(value);
            });
        });
    }

    private void pick(String key) {
        target=key;
        open.launch(new String[]{"application/json","text/plain","application/octet-stream","text/json"});
    }

    private void setting(LinearLayout box,String label,String summary,boolean enabled,Consumer<Boolean> save) {
        MaterialSwitch button=new MaterialSwitch(host);
        ComicUi.styleSwitch(button);
        button.setContentDescription(label);
        button.setChecked(enabled);
        button.setOnClickListener(v->{save.accept(button.isChecked());refresh.run();});
        option(box,-1,label,summary,null).addView(button);
    }

    private TextView note(LinearLayout box,String s,int color) {
        TextView v=text(host,s,14,color,false);
        pad(v,4,10,4,6);
        v.setLineSpacing(dp(host,3),1f);
        box.addView(v);
        return v;
    }

    String summary() {
        if (!progress.isEmpty()) return progress;
        if (!store.problem().isEmpty()) return store.problem();
        int pending=0;
        if (prefs.getBoolean("pending."+OFFICIAL,false)) pending++;
        for (Subscription s:store.subscriptions())
            if (prefs.getBoolean("pending."+s.id,false)) pending++;
        if (pending>0) return pending+" 个目录有更新待确认";
        int n=store.subscriptions().size();
        return n==0?"检查更新、导入文件或添加订阅":"已订阅 "+n+" 个目录 · 检查更新与导入";
    }

    void render(LinearLayout body) {
        if (!store.problem().isEmpty()) note(body,store.problem(),danger());
        if (!progress.isEmpty()) note(body,progress,ACCENT);
        LinearLayout box=group(body,"官方漫画源");
        String checked=ComicRuleChecks.summary(host,OFFICIAL);
        option(box,9,"检查官方更新",checked.isEmpty()?"只接受通过官方签名验证的目录":checked,()->check(OFFICIAL));
        LinearLayout add=group(body,"添加自定义源");
        option(add,19,"导入规则文件","单源 JSON 或多源规则包",()->pick(null));
        option(add,17,"粘贴规则","预览规则内容和站点权限",()->input(false));
        option(add,15,"添加订阅","用 HTTPS 地址订阅漫画源",()->input(true));
        List<Subscription> feeds=store.subscriptions();
        if (!feeds.isEmpty()) {
            LinearLayout list=group(body,"我的订阅");
            for (Subscription feed:feeds) {
                String status=ComicRuleChecks.summary(host,feed.id);
                int n=0;
                for (String key:store.keys()) if (feed.id.equals(store.entry(key).owner)) n++;
                String trusted=feed.publisher.isEmpty()?"未签名":"已固定签名";
                String label=trusted+" · "+n+" 个来源 · 版本 "+feed.revision
                        +(status.isEmpty()?"":"\n"+status);
                option(list,15,feed.host,label,()->subscription(feed));
            }
        }
        LinearLayout options=group(body,"更新偏好");
        setting(options,"自动检查","进入应用时每天最多一次，检查官方目录和已添加的订阅",
                prefs.getBoolean(CHECK,false),b->prefs.edit().putBoolean(CHECK,b).apply());
        if (prefs.getBoolean(CHECK,false))
            setting(options,"自动安装已验证更新","仅限已信任的签名和原有权限，未签名规则始终需要确认",
                    prefs.getBoolean(INSTALL,false),b->prefs.edit().putBoolean(INSTALL,b).apply());
        option(group(body,"编写规则"),13,"保存 JSON 模板","替换示例域名和字段后即可导入",()->create.launch("comic-rule.json"));
        note(body,"订阅地址只保存在这台设备上。自定义源默认单独搜索，可在来源详情中开启聚合搜索。",MUTED);
    }

    void detail(LinearLayout body,String key) {
        Entry row=store.entry(key);
        if (row==null) return;
        if (!progress.isEmpty()) note(body,progress,ACCENT);
        LinearLayout box=group(body,"规则与权限");
        if (ComicSources.requiresConsent(key)) {
            setting(box,"参与全部来源搜索","开启后，聚合搜索会把关键词发送到此站点",
                    sources.aggregatePreference(key),allow->sources.aggregate(row,allow));
        }
        String description=row.badge()+" · 版本 "+row.rule.version;
        if (row.paused) description+=" · 自动安装已暂停";
        option(box,13,"当前规则",description+"\n"+android.text.TextUtils.join("、",row.rule.hosts),null);
        if (row.file()) {
            setting(box,"兼容 VPN 虚拟地址","仅在使用可信 VPN 且域名解析为 Fake-IP 时开启，仅限此源已确认的域名。",
                    sources.vpnAllowed(row),allow->sources.allowVpn(row,allow));
            option(box,19,"用文件更新此源","只接受相同标识的兼容新版",()->pick(key));
        } else if (row.official() || store.subscribed(row.owner)) {
            option(box,9,"检查规则更新",row.official()?"官方目录":"所属订阅",()->check(row.owner));
        } else note(body,"已退订，保留最后可用的规则。",MUTED);
        if (row.previous!=null && row.previous.version<row.rule.version) {
            option(box,9,"回退到上一版","版本 "+row.previous.version,()->restore(row,false));
        }
        if (ComicRuleStore.bundled(key) && row.rule.version>1) {
            option(box,9,"恢复内置版本","保留书架和阅读进度",()->restore(row,true));
        }
        if (!row.official() && !store.subscribed(row.owner))
            option(box,13,"移除来源","仅限书架中没有作品的来源",()->remove(row));
        if (ComicSources.localOnly(key)) note(body,"仅本机 · 此来源的收藏与进度暂不通过 WebDAV 同步。",MUTED);
        note(body,row.rule.attribution(),MUTED);
    }

    private void remove(Entry row) {
        alert(host).setTitle("移除这个漫画源？")
                .setMessage("将删除本机的规则和回退副本。以后重新添加会作为新来源。")
                .setNegativeButton("取消",null).setPositiveButton("确认移除",(dialog,which)->
                    run("正在检查收藏…",()->{
                        com.wjnocal.novelreader.data.AppDatabase db =
                                com.wjnocal.novelreader.data.AppDatabase.getInstance(host);
                        for (com.wjnocal.novelreader.data.MangaRemoteBook book:db.mangaRemoteBookDao().all())
                            if (row.key.equals(book.sourceId))
                                throw new IOException("书架仍有此来源的作品，可先关闭来源，收藏与进度会保留");
                        store.removeUnused(row);
                        sources.forgetOptions(row.key);
                        return "已移除来源";
                    },this::toast)).show();
    }

    private void restore(Entry row,boolean builtin) {
        ComicRule target=builtin?null:row.previous;
        String notice="恢复后暂停此来源的自动安装，已有书架和阅读进度会保留。";
        if (target!=null) {
            notice+="\n\n恢复后允许访问  "+android.text.TextUtils.join("、",target.hosts);
            if (!row.official() && row.previousSigner.isEmpty()) notice+="\n此版本未签名，请确认你信任它。";
            if (ComicSources.requiresConsent(row.key)) notice+=row.file()
                    ?"\n聚合搜索和 VPN 虚拟地址兼容将关闭。":"\n聚合搜索将关闭。";
        }
        alert(host).setTitle(builtin?"恢复内置规则？":"回退漫画规则？")
                .setMessage(notice)
                .setNegativeButton("取消",null).setPositiveButton("确认恢复",(d,i)->
                    run("正在恢复…",()->{store.restore(row,builtin);return "已恢复规则";},this::toast)).show();
    }

    private void check(String owner) {
        run("正在检查更新…",()->{
            try {
                Preview p=store.check(owner);
                record(host,p,0);
                return p;
            } catch (IOException e) {
                record(host,owner,"检查失败，保留当前版本");
                if (OFFICIAL.equals(owner) && String.valueOf(e.getMessage()).contains("404"))
                    throw new IOException("官方漫画目录暂未发布，内置规则可以继续使用");
                throw e;
            }
        },this::review);
    }

    private void subscription(Subscription feed) {
        String identity=feed.publisher.isEmpty()?"未签名，更新前需要手动确认":"已固定发布者公钥指纹\n"+feed.publisher;
        alert(host).setTitle(feed.host).setMessage(identity)
                .setPositiveButton("检查更新",(d,i)->check(feed.id))
                .setNegativeButton("取消",null).setNeutralButton("退订",(d,i)->
                    alert(host).setTitle("停止订阅？").setMessage("将移除订阅地址，保留已添加的来源、收藏和阅读进度。")
                        .setNegativeButton("取消",null).setPositiveButton("确认退订",(dialog,which)->
                            run("正在退订…",()->{store.unsubscribe(feed.id);return "已退订";},this::toast)).show()).show();
    }

    private void show(Dialog dialog,LinearLayout content,TextView submit) {
        visible=dialog;
        TextView cancel=action(host,"取消",false,v->dialog.dismiss());
        TabletLayout.editorFrame(dialog,content,actionRow(cancel,submit));
        dialog.setOnDismissListener(d->{if (visible==dialog) visible=null;});
        TabletLayout.showEditor(host,dialog,true);
    }

    private void input(boolean subscription) {
        Dialog dialog=floating(host,false);
        LinearLayout content=column(host);
        content.addView(text(host,subscription?"添加漫画订阅":"粘贴漫画规则",21,TEXT,true));
        note(content,subscription?"仅向该地址请求规则，确认后才访问漫画网站。"
                :"支持 Zeroria 漫画规则 v1。粘贴后先检查格式和域名。",MUTED);
        EditText field=new EditText(host);
        field.setBackground(card(host,14));
        field.setHint(subscription?"https://…":"输入 JSON 内容");
        field.setContentDescription(subscription?"漫画订阅地址":"漫画规则内容");
        field.setTextSize(15);
        field.setTextColor(TEXT);
        field.setHintTextColor(MUTED);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS|
                (subscription?InputType.TYPE_TEXT_VARIATION_URI:InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        field.setSingleLine(subscription);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
                | (android.os.Build.VERSION.SDK_INT>=26?android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING:0)
                | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        boolean compact=host.getResources().getConfiguration().screenHeightDp<500;
        field.setMaxLines(subscription?1:compact?3:7);
        field.setMinLines(subscription||compact?1:4);
        field.setMinHeight(dp(host,50));
        field.setSaveEnabled(false);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(subscription?4097:262145)});
        pad(field,12,12,12,12);
        content.addView(field);
        if (!subscription) note(content,"超过 256 KiB 的规则请使用文件导入。",MUTED);
        TextView submit=action(host,"预览",true,v->{
            String value=field.getText().toString();
            if (value.trim().isEmpty()) { field.setError("请输入内容");return; }
            if (value.length()>(subscription?4096:262144)) { field.setError("内容太长");return; }
            if (subscription) {
                try { ComicPublicHttp.host(value.trim()); }
                catch (IOException e) { field.setError(e.getMessage()); return; }
            }
            dialog.dismiss();
            if (subscription) run("正在获取订阅…",()->store.subscribe(value),this::review);
            else run("正在检查规则…",()->store.file(value.getBytes(StandardCharsets.UTF_8),null),this::review);
        });
        show(dialog,content,submit);
    }

    private static String details(Change change) {
        ComicRule rule=change.rule;
        String domains=android.text.TextUtils.join("、",rule.imageHosts);
        StringBuilder result=new StringBuilder(change.notice).append(" · ");
        if (change.old!=null && !change.same) result.append("v").append(change.old.rule.version).append(" → ");
        result.append("v").append(rule.version).append("\n").append(rule.origin);
        result.append("\n能力  搜索、目录、在线阅读");
        if (!domains.isEmpty()) result.append("\n图片  ").append(domains);
        if (change.old!=null && !change.same) {
            Set<String> added=new LinkedHashSet<>(rule.hosts), removed=new LinkedHashSet<>(change.old.rule.hosts);
            added.removeAll(change.old.rule.hosts);
            removed.removeAll(rule.hosts);
            if (!added.isEmpty()) result.append("\n新增  ").append(android.text.TextUtils.join("、",added));
            if (!removed.isEmpty()) result.append("\n移除  ").append(android.text.TextUtils.join("、",removed));
            if (change.expanded && ComicSources.requiresConsent(change.key))
                result.append(change.old.file()?"\n更新后聚合搜索和 VPN 虚拟地址兼容将关闭":"\n更新后聚合搜索将关闭");
            if (change.expanded && added.isEmpty()) result.append("\n请求权限有变化，请核对");
            if (!change.expanded && removed.isEmpty()) result.append("\n规则内容已修改，访问范围不变");
        }
        return result.toString();
    }

    private void review(Preview proposal) {
        boolean adding=proposal.file() || proposal.adding;
        if (proposal.changes.isEmpty() && !proposal.unsupported.isEmpty()) {
            alert(host).setTitle("需要新版应用").setMessage("此目录没有兼容的规则，已保留现有来源。")
                    .setPositiveButton("知道了",null).show();
            return;
        }
        if (!proposal.adding && !proposal.changes.isEmpty() && proposal.unsupported.isEmpty()
                && proposal.changes.stream().allMatch(c->c.same)) {
            toast(proposal.file()?"已导入相同内容，未重复添加":"已是当前版本");
            return;
        }
        Dialog dialog=floating(host,false);
        LinearLayout content=column(host);
        content.addView(text(host,proposal.file()?"预览漫画源":proposal.adding?"预览订阅":"检查漫画规则",21,TEXT,true));
        if (proposal.official()) note(content,"官方签名已验证",ACCENT);
        else {
            if (!proposal.host.isEmpty()) note(content,"订阅站点  "+proposal.host,MUTED);
            if (!proposal.signed()) {
                TextView warning=note(content,"此规则未签名，无法核实作者身份。\n请只使用可信规则。站点会收到你在该源的搜索词和访问的作品信息。",danger());
                warning.setBackground(shape(host,SOFT,12));
                pad(warning,12,10,12,10);
            } else note(content,"自定义签名 · 请核对作者提供的公钥指纹\n"+proposal.publisher,MUTED);
        }
        if (!proposal.unsupported.isEmpty()) note(content,proposal.unsupported.size()+" 个来源需要新版应用，已跳过。",MUTED);
        if (adding) note(content,"新来源启用后可单独搜索。聚合搜索需要另行开启。",MUTED);
        if (proposal.file() && proposal.changes.stream().anyMatch(c -> c.old==null &&
                store.keys().stream().anyMatch(k -> {
                    ComicRule rule=store.current(k);
                    return rule!=null && (rule.id.equals(c.rule.id) || rule.name.equals(c.rule.name));
                }))) note(content,"同名或相同标识的规则将另存为新源。更新原有来源请从其详情页导入。",MUTED);
        Set<String> selected=new LinkedHashSet<>();
        for (Change row:proposal.changes) {
            LinearLayout block=group(content,"");
            AppCompatCheckBox select=new AppCompatCheckBox(host);
            select.setText(row.rule.name);
            select.setTextColor(TEXT);
            select.setTextSize(16);
            select.setMinHeight(dp(host,48));
            select.setEnabled(row.selectable);
            select.setOnCheckedChangeListener((v,b)->{if (b) selected.add(row.key);else selected.remove(row.key);});
            select.setChecked(row.selectable && (proposal.changes.size()==1 || row.automatic));
            block.addView(select);
            TextView sub=note(block,details(row),!row.selectable && !row.same?danger():MUTED);
            pad(sub,14,4,14,12);
            spaceBetween(content);
        }
        TextView submit=action(host,proposal.count()==0 && !proposal.adding ? "知道了"
                : proposal.adding?"确认订阅":proposal.file()?"确认导入":"应用更新",true,v->{
            if (proposal.count()==0 && !proposal.adding) { dialog.dismiss(); return; }
            if (selected.isEmpty() && proposal.count()>0) { toast("请勾选要应用的来源");return; }
            dialog.dismiss();
            apply(proposal,new LinkedHashSet<>(selected));
        });
        show(dialog,content,submit);
    }

    private void spaceBetween(LinearLayout box) {
        box.addView(new View(host),size(host,-1,8));
    }

    private void apply(Preview proposal,Set<String> selected) {
        run("正在应用…",()->{
            int count=store.apply(proposal,selected,false);
            for (Change c:proposal.changes) if (selected.contains(c.key) && c.old==null) sources.enable(c.key,true);
            if (!proposal.file()) record(host,proposal,count);
            return count;
        },count->toast(count==0?"已恢复订阅":"已应用 "+count+" 个来源"));
    }
}
