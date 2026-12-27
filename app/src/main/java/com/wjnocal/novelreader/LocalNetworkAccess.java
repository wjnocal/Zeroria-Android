package com.wjnocal.novelreader;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.widget.Toast;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import java.io.IOException;
import okhttp3.HttpUrl;

/** Request LAN access on Android 17 only for a user-selected private server. */
public final class LocalNetworkAccess {
    private final ComponentActivity host;
    private final ActivityResultLauncher<String> permission;
    private Runnable resume;

    LocalNetworkAccess(ComponentActivity activity) {
        host = activity;
        permission = host.registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            Runnable action = resume;
            resume = null;
            if (host.isFinishing() || host.isDestroyed()) return;
            if (!granted) {
                Toast.makeText(host, "局域网访问未获授权，可在系统应用权限中开启", Toast.LENGTH_LONG).show();
            } else if (action != null) {
                action.run();
            }
        });
    }

    boolean needsPermission() {
        return needsPermission(host);
    }

    private static boolean needsPermission(Context context) {
        return Build.VERSION.SDK_INT >= 37 && context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)
                != PackageManager.PERMISSION_GRANTED;
    }

    public static final class PermissionRequired extends IOException {
        private PermissionRequired(String screen) {
            super("请在「" + screen + "」中点「使用局域网服务器」授权");
        }
    }

    /** Fail before connecting. Only the settings screen may launch a permission request. */
    public static void requireAccess(Context context, HttpUrl url, String screen) throws PermissionRequired {
        if (url != null && isLocalHost(url.host()) && needsPermission(context)) {
            throw new PermissionRequired(screen);
        }
    }

    void request(Runnable onGranted) {
        if (!needsPermission()) {
            onGranted.run();
        } else if (Build.VERSION.SDK_INT >= 37 && resume == null) {
            resume = onGranted;
            permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK);
        }
    }

    // No DNS lookup and no transmission of server URLs or credentials.
    static boolean isLocalHost(String name) {
        String host = name.toLowerCase(java.util.Locale.ROOT);
        if (host.endsWith(".")) host = host.substring(0, host.length()-1);
        if (host.isEmpty() || host.equals("localhost") || host.equals("::1")) return false;
        if (host.indexOf(':') >= 0) {
            return host.startsWith("fc") || host.startsWith("fd") || host.matches("fe[89ab].*");
        }
        if (!host.contains(".") || host.endsWith(".local") || host.endsWith(".lan")
                || host.endsWith(".home.arpa")) return true;
        String[] parts = host.split("\\.");
        if (parts.length != 4) return false;
        int[] numbers = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!parts[i].matches("[0-9]{1,3}")) return false;
            numbers[i] = Integer.parseInt(parts[i]);
            if (numbers[i] > 255) return false;
        }
        int a = numbers[0], b = numbers[1];
        return a == 10 || (a == 172 && b >= 16 && b <= 31) ||
                (a == 192 && b == 168) || (a == 169 && b == 254);
    }

    boolean defer(String address, Runnable onGranted) {
        if (!needsPermission()) return false;
        HttpUrl url = HttpUrl.parse(address);
        if (url == null || !isLocalHost(url.host())) return false;
        request(onGranted);
        return true;
    }
}
