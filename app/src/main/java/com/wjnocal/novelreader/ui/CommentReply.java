package com.wjnocal.novelreader.ui;

/** Replies are stored in notes as a control-character header followed by the author's text. */
final class CommentReply {
    private static final String PREFIX = "\u0001reply:";
    private static final char SEPARATOR = '\u0001';

    private CommentReply() {}

    static long parentId(String raw) {
        if (raw == null || !raw.startsWith(PREFIX)) return -1;
        int end = raw.indexOf(SEPARATOR, PREFIX.length());
        if (end <= PREFIX.length()) return -1;
        try {
            long id = Long.parseLong(raw.substring(PREFIX.length(), end));
            return id > 0 ? id : -1;
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    static long rootId(long id, String raw) {
        long parent = parentId(raw);
        return parent > 0 ? parent : id;
    }

    static String encode(long root, String body) {
        return PREFIX + root + SEPARATOR + body;
    }

    static String body(String raw) {
        if (raw == null) return "";
        return parentId(raw) > 0 ? raw.substring(raw.indexOf(SEPARATOR, PREFIX.length()) + 1) : raw;
    }

    static String edited(String original, String input) {
        // trim() would remove the initial U+0001 from a complete encoded reply.
        long parent = parentId(original);
        return parent > 0 ? encode(parent, input.trim()) : input.trim();
    }

    static String display(String raw, String name) {
        return parentId(raw) > 0 ? "回复 " + name + "：" + body(raw) : body(raw);
    }
}
