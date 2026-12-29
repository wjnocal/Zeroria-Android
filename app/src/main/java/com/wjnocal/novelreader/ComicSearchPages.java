package com.wjnocal.novelreader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** UI-thread ownership. Each source advances only on a successful response. */
final class ComicSearchPages {
    static final class Request {
        final String source;
        final int page;
        final String cursor;

        Request(String source, int page, String cursor) {
            this.source = source;
            this.page = page;
            this.cursor = cursor;
        }
    }

    private static final class State {
        final Set<String> cursors = new HashSet<>();
        Request next;
        // Keep a failed directory check separate from normal pagination. A single
        // inaccessible book must not hide following pages from this source.
        final Map<Request,String> problems = new LinkedHashMap<>();

        State(String source) { next = new Request(source,0,""); }
    }

    private final Map<String,State> states = new LinkedHashMap<>();

    void clear() { states.clear(); }
    void add(String key) { states.put(key,new State(key)); }

    List<Request> requests(boolean retry) {
        List<Request> batch = new ArrayList<>();
        for (State state : states.values()) {
            if (retry) {
                // At most one request per source in a batch, oldest failed page first.
                if (!state.problems.isEmpty()) batch.add(state.problems.keySet().iterator().next());
            } else if (state.next != null && !state.problems.containsKey(state.next)) {
                batch.add(state.next);
            }
        }
        return batch;
    }

    boolean hasMore() {
        for (State state : states.values()) if (state.next != null && !state.problems.containsKey(state.next)) return true;
        return false;
    }

    Map<String,String> failures() {
        Map<String,String> result = new LinkedHashMap<>();
        for (Map.Entry<String,State> entry : states.entrySet()) {
            Map<Request,String> errors = entry.getValue().problems;
            if (!errors.isEmpty()) {
                Request failed=errors.keySet().iterator().next();
                result.put(entry.getKey(),"第 "+(failed.page+1)+" 页 · "+errors.get(failed));
            }
        }
        return result;
    }

    void finish(Request request,String next,String error) {
        complete(request,next,error,false);
    }

    void partial(Request request,String next,String error) {
        complete(request,next,error,true);
    }

    private void complete(Request request,String next,String error,boolean partial) {
        State state = states.get(request.source);
        if (state == null || (state.next != request && !state.problems.containsKey(request))) return;
        if (error.isEmpty()) state.problems.remove(request);
        else state.problems.put(request,error);
        if (state.next != request || (!error.isEmpty() && !partial)) return;
        if (next == null || next.isEmpty()) {
            state.next = null;
        } else if (next.length() > 4096 || !state.cursors.add(next)) {
            state.problems.put(request,"分页游标无效，请检查规则");
        } else {
            state.next = new Request(request.source, request.page + 1, next);
        }
    }
}
