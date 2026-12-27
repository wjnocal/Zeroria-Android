package com.wjnocal.novelreader.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.ContextThemeWrapper;
import android.widget.FrameLayout;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.UserProfile;
import com.wjnocal.novelreader.data.NoteEntity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class ReplySummaryTest {
    @Test public void drawerShowsReaderNameAndEditedReplyWithoutHeader() {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context app = inst.getTargetContext();
        assumeTrue(app.getPackageName().endsWith(".preview"));
        // Redirect only the profile lookup to test preferences. Do not change the signed-in profile.
        String file = "qa_reply_profile";
        SharedPreferences fixture = app.getSharedPreferences(file, Context.MODE_PRIVATE);
        fixture.edit().putString(UserProfile.KEY_NAME, "阿澄").apply();
        try {
            inst.runOnMainSync(() -> {
                Context themed = new ContextThemeWrapper(app, R.style.Theme_NovelReader) {
                    @Override public SharedPreferences getSharedPreferences(String key, int mode) {
                        return UserProfile.PREFS_NAME.equals(key) ? fixture : super.getSharedPreferences(key, mode);
                    }
                };
                NoteEntity note = new NoteEntity();
                note.noteText = CommentReply.edited("\u0001reply:42\u0001初稿", "  改后  ");
                NotesAdapter adapter = new NotesAdapter(null);
                adapter.submitList(Collections.singletonList(note));
                NotesAdapter.NoteViewHolder holder = adapter.onCreateViewHolder(new FrameLayout(themed), 0);
                adapter.onBindViewHolder(holder, 0);
                assertEquals("回复 阿澄：改后", holder.summary.getText().toString());
                assertEquals("\u0001reply:42\u0001改后", note.noteText);
            });
        } finally {
            app.deleteSharedPreferences(file);
        }
    }
}
