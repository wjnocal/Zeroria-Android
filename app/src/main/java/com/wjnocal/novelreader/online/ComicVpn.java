package com.wjnocal.novelreader.online;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.os.Build;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import okhttp3.ConnectionPool;
import okhttp3.OkHttpClient;

/** Optional routing for a reviewed local rule. Never used to fetch rules or subscriptions. */
final class ComicVpn {
    private final ConnectivityManager manager;
    private final BooleanSupplier consent;

    ComicVpn(Context app, BooleanSupplier consent) {
        this.manager = app.getSystemService(ConnectivityManager.class);
        this.consent = consent;
    }

    static boolean synthetic(InetAddress address) {
        byte[] ip = address.getAddress();
        return ip.length == 4 && (ip[0] & 255) == 198 && ((ip[1] & 254) == 18);
    }

    static List<InetAddress> routes(List<InetAddress> addresses, Predicate<InetAddress> routed)
            throws UnknownHostException {
        try {
            return ComicPublicHttp.publicRoutes(addresses, "");
        } catch (ComicPublicHttp.RestrictedAddress denied) {
            // Never accept mixed private/synthetic replies or an uncovered destination.
            for (InetAddress address : addresses) {
                if (!synthetic(address) || !routed.test(address)) throw denied;
            }
            return addresses;
        }
    }

    private Network active() {
        if (manager == null || !consent.getAsBoolean()) return null;
        Network network = manager.getActiveNetwork();
        if (network == null) return null;
        NetworkCapabilities caps = manager.getNetworkCapabilities(network);
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ? network : null;
    }

    private boolean covers(Network network, InetAddress address) {
        if (!network.equals(active())) return false;
        LinkProperties properties = manager.getLinkProperties(network);
        if (properties == null) return false;
        RouteInfo best = null;
        for (RouteInfo route : properties.getRoutes()) {
            if (route.matches(address) && (best == null ||
                    route.getDestination().getPrefixLength() > best.getDestination().getPrefixLength())) {
                best = route;
            }
        }
        return best != null && (Build.VERSION.SDK_INT < 33 || best.getType() == RouteInfo.RTN_UNICAST);
    }

    OkHttpClient client(OkHttpClient strict) {
        try {
            Network network = active();
            if (network == null) return strict;
            // DNS and connect must use the same VPN. Re-check consent on resolution,
            // and never reuse a socket across a rule change, redirect or VPN switch.
            return strict.newBuilder()
                    .socketFactory(network.getSocketFactory())
                    .connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS))
                    .dns(host -> {
                        try {
                            return routes(Arrays.asList(network.getAllByName(host)), a -> covers(network,a));
                        } catch (SecurityException hidden) {
                            throw new ComicPublicHttp.RestrictedAddress();
                        }
                    }).build();
        } catch (SecurityException hidden) {
            return strict;
        }
    }
}
