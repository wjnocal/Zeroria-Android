package com.wjnocal.novelreader.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CommentReplyTest {
    @Test public void replyToReplyIsVisibleUnderSameCommentAfterEditing() {
        String first = CommentReply.encode(CommentReply.rootId(42, "原评论"), "回复一");
        String second = CommentReply.encode(CommentReply.rootId(83, first), "回复二");
        assertEquals("\u0001reply:42\u0001回复二", second);
        String edited = CommentReply.edited(second, "  改后\n第二行  ");
        assertEquals(42L, CommentReply.parentId(edited));
        assertEquals("改后\n第二行", CommentReply.body(edited));
        assertEquals("回复 阿澄：改后\n第二行", CommentReply.display(edited, "阿澄"));
    }

    @Test public void plainNotesAndMalformedHeadersAreNotReplies() {
        assertEquals(-1L, CommentReply.parentId(null));
        assertEquals("", CommentReply.body(null));
        assertEquals("普通笔记", CommentReply.edited("原文", "  普通笔记  "));
        String malformed = "\u0001reply:abc\u0001文字";
        assertEquals(-1L, CommentReply.parentId(malformed));
        assertEquals(malformed, CommentReply.body(malformed));
    }
}
