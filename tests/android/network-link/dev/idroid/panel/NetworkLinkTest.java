// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.RouteInfo;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Queue;

public final class NetworkLinkTest {
    // Network callbacks run after start() releases NetworkLink's class monitor.
    private static final class Service extends ConnectivityManager {
        final Queue<Runnable> pending = new ArrayDeque<>();
        Network active;
        LinkProperties properties;
        NetworkCallback callback;
        boolean dropDuringSnapshot, throwDuringSnapshot;
        int registrations;

        @Override public Network getActiveNetwork() { return active; }

        @Override public LinkProperties getLinkProperties(Network requested) {
            if (throwDuringSnapshot) throw new IllegalStateException("snapshot unavailable");
            LinkProperties result = active == requested ? properties : null;
            if (dropDuringSnapshot) {
                dropDuringSnapshot = false;
                change(null, null);
            }
            return result;
        }

        @Override public void registerDefaultNetworkCallback(NetworkCallback cb) {
            if (callback != null) throw new AssertionError("multiple default subscriptions");
            registrations++;
            callback = cb;
            if (active != null) enqueueProperties(cb, active, properties);
        }

        @Override public void unregisterNetworkCallback(NetworkCallback cb) {
            if (callback != cb) throw new AssertionError("unknown callback");
            callback = null;
        }

        void enqueueProperties(NetworkCallback cb, Network net, LinkProperties props) {
            pending.add(() -> cb.onLinkPropertiesChanged(net, props));
        }

        void change(Network net, LinkProperties props) {
            Network old = active;
            NetworkCallback cb = callback;
            active = net;
            properties = props;
            if (cb == null) return;
            if (net != null) enqueueProperties(cb, net, props);
            else if (old != null) pending.add(() -> cb.onLost(old));
        }

        void drain() {
            while (!pending.isEmpty()) pending.remove().run();
        }
    }

    private static InetAddress ip(int encoded) throws IOException {
        return InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(encoded).array());
    }

    private static LinkProperties properties(int ip, int prefix, int gateway, int dns) throws IOException {
        return new LinkProperties(new LinkAddress(ip(ip), prefix),
                new RouteInfo(new LinkAddress(ip(0), 0), gateway == 0 ? null : ip(gateway)), ip(dns));
    }

    private static void snapshot(Path home, String dns, int... fields) throws IOException {
        ByteBuffer expected = ByteBuffer.allocate(fields.length * 4);
        for (int x : fields) expected.putInt(x);
        if (!Arrays.equals(expected.array(), Files.readAllBytes(home.resolve("network-v4"))))
            throw new AssertionError("unexpected IPv4 snapshot for " + dns);
        String actual = new String(Files.readAllBytes(home.resolve("network-dns")), StandardCharsets.UTF_8);
        if (!dns.equals(actual)) throw new AssertionError("unexpected DNS snapshot: " + actual);
    }

    public static void main(String[] args) throws IOException {
        Path home = Files.createDirectory(Paths.get(args[0]).resolve("network-home"));
        Path otherHome = Files.createDirectory(Paths.get(args[0]).resolve("other-home"));
        Network wifi = new Network(), mobile = new Network();
        LinkProperties wifiProps = properties(0xc0000202, 24, 0xc0000201, 0xc0000235);
        LinkProperties mobileProps = properties(0xc6336402, 30, 0, 0xc6336435);
        Service service = new Service();
        Context context = new Context(service);
        service.change(wifi, wifiProps);

        // Wi-Fi falls away after the initial lookup gets its result but before
        // it is published. A callback registered too late never sees the loss.
        service.dropDuringSnapshot = true;
        NetworkLink.start(context, home.toFile());
        service.drain();
        snapshot(home, "");

        service.change(wifi, wifiProps);
        service.drain();
        snapshot(home, "192.0.2.53\n", 0xc0000202, 0xffffff00, 0xc0000201, 1);
        NetworkLink.start(context, home.toFile());
        if (service.registrations != 1) throw new AssertionError("resume resubscribed");

        service.change(mobile, mobileProps);
        service.drain();
        snapshot(home, "198.51.100.53\n", 0xc6336402, 0xfffffffc, 0, 1);
        service.callback.onLost(wifi);
        snapshot(home, "198.51.100.53\n", 0xc6336402, 0xfffffffc, 0, 1);

        service.throwDuringSnapshot = true;
        NetworkLink.start(context, otherHome.toFile());
        service.drain();
        if (service.callback != null) throw new AssertionError("failed startup leaked a callback");
        service.throwDuringSnapshot = false;
        NetworkLink.start(context, otherHome.toFile());
        service.drain();
        snapshot(otherHome, "198.51.100.53\n", 0xc6336402, 0xfffffffc, 0, 1);
        service.change(null, null);
        service.drain();
        snapshot(otherHome, "");

        System.out.println("NetworkLink: startup loss, transition, resume, failure cleanup passed");
    }
}
