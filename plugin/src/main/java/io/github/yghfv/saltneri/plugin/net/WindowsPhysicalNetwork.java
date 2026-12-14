package io.github.yghfv.saltneri.plugin.net;

import com.sun.jna.platform.win32.IPHlpAPI;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;

final class WindowsPhysicalNetwork {
    private static final int HARDWARE_INTERFACE = 1;
    private static final int ETHERNET = 6, WIFI = 71;

    private WindowsPhysicalNetwork() { }

    static InetAddress[] addresses() throws IOException {
        var addresses = new ArrayList<InetAddress>();
        for (var adapter : NetworkInterface.networkInterfaces().toList()) {
            if (!adapter.isUp() || adapter.isLoopback() || adapter.isPointToPoint() || adapter.isVirtual()) continue;
            var row = new IPHlpAPI.MIB_IF_ROW2();
            row.InterfaceIndex = adapter.getIndex();
            if (IPHlpAPI.INSTANCE.GetIfEntry2(row) != 0 || (row.InterfaceAndOperStatusFlags & HARDWARE_INTERFACE) == 0
                    || row.Type != ETHERNET && row.Type != WIFI || row.TunnelType != 0) continue;
            for (var address : adapter.inetAddresses().toList()) {
                if (address instanceof Inet4Address && !address.isLinkLocalAddress() && !address.isLoopbackAddress()
                        && !address.isAnyLocalAddress()) addresses.add(address);
            }
        }
        return addresses.toArray(InetAddress[]::new);
    }
}
