// SPDX-License-Identifier: GPL-3.0-or-later
package android.net;

import java.net.InetAddress;

public final class RouteInfo {
    private final LinkAddress destination;
    private final InetAddress gateway;

    public RouteInfo(LinkAddress destination, InetAddress gateway) {
        this.destination = destination;
        this.gateway = gateway;
    }

    public LinkAddress getDestination() { return destination; }
    public boolean isDefaultRoute() { return destination.getPrefixLength() == 0; }
    public InetAddress getGateway() { return gateway; }
}
