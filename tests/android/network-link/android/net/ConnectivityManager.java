// SPDX-License-Identifier: GPL-3.0-or-later
package android.net;

// Only the Android method surface NetworkLink uses. A scripted service supplies callbacks.
public abstract class ConnectivityManager {
    public abstract Network getActiveNetwork();
    public abstract LinkProperties getLinkProperties(Network network);
    public abstract void registerDefaultNetworkCallback(NetworkCallback callback);
    public abstract void unregisterNetworkCallback(NetworkCallback callback);

    public static class NetworkCallback {
        public void onLinkPropertiesChanged(Network network, LinkProperties properties) { }
        public void onLost(Network network) { }
    }
}
