package com.wjnocal.novelreader.online;
import org.junit.Test;
import okhttp3.HttpUrl;
import java.util.*;
import static org.junit.Assert.*;
public class KavitaSourceTest {
 @Test public void readsOnlySameOriginFeedsAndPageStreams() throws Exception {
    HttpUrl root=HttpUrl.get("https://books.example/opds/library");
    String xml="<feed xmlns:pse='http://vaemendis.net/opds-pse/ns'><entry><title>Vol.1</title>"
            +"<link rel='http://vaemendis.net/opds-pse/stream' href='/image?page={pageNumber}' pse:count='14'/></entry>"
            +"<entry><link type='application/atom+xml' href='https://elsewhere.example/path'/></entry></feed>";
    List<KavitaSource.Entry> parsed=KavitaSource.parse(root,root,xml);
    assertEquals(1,parsed.size()); assertEquals(14,parsed.get(0).count);
 }
}
