package com.wjnocal.novelreader.online;

import android.net.Uri;
import android.security.NetworkSecurityPolicy;

/** Only network documents can run in a reader. Keep cleartext exceptions in network_security_config. */
public final class WebPages {
    private WebPages() {}

    public static boolean permits(String url, boolean secureOnly) {
        if (url == null || url.indexOf('\\') >= 0) return false;
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        String authority = uri.getEncodedAuthority();
        if (host == null || host.isEmpty() || authority == null || uri.getUserInfo() != null
                || authority.indexOf('%') >= 0 || authority.indexOf('@') >= 0) return false;
        int port = uri.getPort();
        if (port > 65535 || port == 0 || !authority.equalsIgnoreCase(host + (port == -1 ? "" : ":" + port))) return false;
        for (int i = 0; i < authority.length(); i++) {
            if (authority.charAt(i) <= ' ') return false;
        }
        if ("https".equalsIgnoreCase(uri.getScheme())) return true;
        return !secureOnly && "http".equalsIgnoreCase(uri.getScheme())
                && NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host);
    }

    public static String chapterLink(String value) {
        return permits(value, false) ? value : "";
    }
}
