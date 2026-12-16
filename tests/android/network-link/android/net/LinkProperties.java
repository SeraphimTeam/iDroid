// SPDX-License-Identifier: GPL-3.0-or-later
package android.net;

import java.net.InetAddress;
import java.util.Collections;
import java.util.List;

public final class LinkProperties {
    private final LinkAddress address;
    private final RouteInfo route;
    private final InetAddress dns;

    public LinkProperties(LinkAddress address, RouteInfo route, InetAddress dns) {
        this.address = address;
        this.route = route;
        this.dns = dns;
    }

    public List<LinkAddress> getLinkAddresses() { return Collections.singletonList(address); }
    public List<RouteInfo> getRoutes() { return Collections.singletonList(route); }
    public List<InetAddress> getDnsServers() { return Collections.singletonList(dns); }
    public String getPrivateDnsServerName() { return null; }
    public boolean isPrivateDnsActive() { return false; }
}
