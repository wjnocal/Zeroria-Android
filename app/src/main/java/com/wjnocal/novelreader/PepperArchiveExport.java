package com.wjnocal.novelreader;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.MangaRemoteChapter;
import com.wjnocal.novelreader.online.ComicOffline;
import com.wjnocal.novelreader.online.ComicSources;
import com.wjnocal.novelreader.online.PepperArchive;
import java.io.*;
import java.util.*;

/** The fragment owns the document result even when the system picker rotates the activity. */
public final class PepperArchiveExport extends Fragment {
    private static final String TAG="PepperArchiveExport";
    private boolean requested;
    private final ActivityResultLauncher<String> picker=registerForActivityResult(
            new ActivityResultContracts.CreateDocument("application/vnd.comicbook+zip"),this::chosen);

    static void create(Activity host,List<MangaRemoteChapter> selected) {
        if (!(host instanceof FragmentActivity) || selected.isEmpty()) return;
        ArrayList<String> ids=new ArrayList<>();
        for (MangaRemoteChapter chapter:selected) ids.add(chapter.remoteId);
        Context app=host.getApplicationContext();
        AppDatabase.getInstance(app).getQueryExecutor().execute(()->{
            for (String id:ids) if (!ComicOffline.complete(app,ComicSources.PEPPER,id)) {
                host.runOnUiThread(()->Toast.makeText(app,"请先完整下载选中的所有章节",Toast.LENGTH_LONG).show());
                return;
            }
            host.runOnUiThread(()->{
                if (host.isFinishing() || host.isDestroyed()) return;
                FragmentManager manager=((FragmentActivity)host).getSupportFragmentManager();
                if (manager.isStateSaved() || manager.findFragmentByTag(TAG)!=null) return;
                PepperArchiveExport fragment=new PepperArchiveExport();
                Bundle args=new Bundle();
                args.putStringArrayList("chapters",ids);
                fragment.setArguments(args);
                manager.beginTransaction().add(fragment,TAG).commit();
            });
        });
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        requested=state!=null && state.getBoolean("requested");
    }

    @Override public void onSaveInstanceState(android.os.Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("requested",requested);
    }

    @Override public void onStart() {
        super.onStart();
        if (requested) return;
        requested=true;
        try { picker.launch("Pepper-and-Carrot.cbz"); }
        catch (android.content.ActivityNotFoundException error) {
            Toast.makeText(requireContext(),"没有可用的文件选择器",Toast.LENGTH_SHORT).show();
            chosen(null);
        }
    }

    private void chosen(Uri uri) {
        Context app=requireContext().getApplicationContext();
        ArrayList<String> ids=requireArguments().getStringArrayList("chapters");
        getParentFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
        if (uri==null || ids==null) return;
        AppDatabase.getInstance(app).getQueryExecutor().execute(()->{
            boolean complete=false;
            try (OutputStream dest=app.getContentResolver().openOutputStream(uri,"wt")) {
                if (dest==null) throw new IOException("无法打开文件");
                PepperArchive.write(app,ids,dest);
                complete=true;
            } catch (IOException | RuntimeException error) { complete=false; }
            String result=complete?"已导出 CBZ，作品信息见 CREDITS.txt":"导出失败，请检查存储空间并校验离线章节";
            new android.os.Handler(app.getMainLooper()).post(()->Toast.makeText(app,result,Toast.LENGTH_LONG).show());
        });
    }
}
