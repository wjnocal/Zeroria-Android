package com.wjnocal.novelreader;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public class FanqieChartsTest {
    @Test public void routesStaySeparate() {
        assertEquals("/rank/1_2_1140", FanqieCharts.path(0,false,"1140"));
        assertEquals("/rank/1_1_1140", FanqieCharts.path(0,true,"1140"));
        assertEquals("/rank/0_2_749", FanqieCharts.path(1,false,"749"));
        assertEquals("/rank/0_1_749", FanqieCharts.path(1,true,"749"));
        assertThrows(IllegalArgumentException.class,()->FanqieCharts.path(0,true,"1/x"));
        assertEquals("",FanqieCharts.imageUrl("https://fqnovelpic.com.example.org/book"));
        assertEquals("",FanqieCharts.imageUrl("http://x.byteimg.com/book"));
        assertFalse(FanqieCharts.imageUrl("https://p3-reading-sign.fqnovelpic.com/cover").isEmpty());
    }

    @Test public void separatePicksAndKeepLongIds() throws Exception {
        String html="<script>window.__INITIAL_STATE__={\"home\":{\"boyList\":[{\"bookId\":\"7069948840148732967\","+
                "\"bookName\":\"书名\"}],\"girlList\":[{\"bookId\":\"7100000000000000001\",\"bookName\":\"女频\"}]}};</script>";
        JSONObject home=FanqieCharts.state(html,"home");
        assertEquals("7069948840148732967", FanqieCharts.parseBooks(home,0,"").getJSONObject(0).getString("id"));
        assertEquals("女频", FanqieCharts.parseBooks(home,1,"").getJSONObject(0).getString("title"));
    }

    @Test public void noWrongCategoryOrReorderedRanks() throws Exception {
        JSONObject item=new JSONObject().put("bookId","7069948840148732967").put("pos_category_id",1140)
                .put("currentPos",1).put("read_count",30000).put("bookName","重\uE181").put("wordNumber","556666");
        JSONArray items=new JSONArray().put(item);
        JSONObject section=new JSONObject().put("book_list",items);
        JSONObject b=FanqieCharts.parseBooks(section,0,"1140").getJSONObject(0);
        assertEquals("",b.getString("title"));
        assertEquals("3.0万 在读",b.getString("votes"));
        assertEquals("55.7万字",b.getString("words"));
        assertThrows(JSONException.class,()->FanqieCharts.parseBooks(section,0,"749"));
        item.put("currentPos",2);
        assertThrows(JSONException.class,()->FanqieCharts.parseBooks(section,0,"1140"));
        item.put("currentPos",1);
        items.put(item);
        assertThrows(JSONException.class,()->FanqieCharts.parseBooks(section,0,"1140"));
        assertEquals(0,FanqieCharts.parseBooks(new JSONObject().put("book_list",new JSONArray())
                .put("total_num",0),1,"1139").length());
    }

    @Test public void missingPositionUsesSiteCategoryButNeverConcealsAMismatch() throws Exception {
        JSONObject entry = new JSONObject().put("bookId", "7069948840148732967")
                .put("currentPos", 1).put("curent_category_id", 1140);
        JSONObject section = new JSONObject().put("book_list", new JSONArray().put(entry));
        for (Object missing : new Object[]{JSONObject.NULL, "undefined", "", "null"}) {
            entry.put("pos_category_id", missing);
            assertEquals(1, FanqieCharts.parseBooks(section, 0, "1140").length());
            assertThrows(JSONException.class, () -> FanqieCharts.parseBooks(section, 1, "749"));
        }
        for (String other : new String[]{"749", "bad", "undefined1"}) {
            entry.put("pos_category_id", other);
            assertThrows(JSONException.class, () -> FanqieCharts.parseBooks(section, 0, "1140"));
        }
        entry.put("pos_category_id", "undefined").remove("curent_category_id");
        assertThrows(JSONException.class, () -> FanqieCharts.parseBooks(section, 0, "1140"));
    }

    @Test public void publicDetailTitleAndAuthor() throws Exception {
        JSONObject meta=FanqieCharts.metadata("<h1>西游记</h1><span class='author-name-text'>吴承恩</span>"+
                "<div class='page-abstract-content'><p>经典</p></div>");
        assertEquals("西游记",meta.getString("title"));
        assertEquals("吴承恩",meta.getString("author"));
        assertEquals("经典",meta.getString("intro"));
        assertThrows(JSONException.class,()->FanqieCharts.metadata("<h1>名\uE045</h1>"));
    }

    @Test public void livePublicPlaza() throws Exception {
        assumeTrue("1".equals(System.getenv("NR_FANQIE_LIVE")));
        JSONObject home=FanqieCharts.state(FanqieCharts.get("/"),"home");
        for(int sex=0;sex<2;sex++){
            JSONArray picks=FanqieCharts.parseBooks(home,sex,"");
            assertTrue(picks.length()>=3);
            String id=FanqieCharts.DEFAULTS[sex];
            for(boolean fresh:new boolean[]{false,true}){
                String path=FanqieCharts.path(sex,fresh,id);
                JSONObject rank=FanqieCharts.state(FanqieCharts.get(path),"rank");
                int categories=rank.getJSONObject("rankCategoryTypeList").getJSONArray(sex==0?"male":"female").length();
                JSONArray books=FanqieCharts.parseBooks(rank,sex,id);
                assertTrue(books.length()>0 && categories>0);
                JSONObject first=books.getJSONObject(0);
                assertFalse(first.getString("cover").isEmpty());
                JSONObject book=FanqieCharts.metadata(FanqieCharts.get("/page/"+first.getString("id")));
                assertFalse(book.getString("author").isEmpty());
                System.out.println(path+" picks="+picks.length()+" categories="+categories+" ranks="+books.length()+
                        " title="+book.getString("title")+" "+first.getString("votes"));
            }
        }
    }
}
